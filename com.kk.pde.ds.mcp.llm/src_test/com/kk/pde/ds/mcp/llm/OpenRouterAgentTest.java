package com.kk.pde.ds.mcp.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.kk.pde.ds.mcp.api.IMcpToolRegistry;
import com.kk.pde.ds.mcp.api.Json;
import com.kk.pde.ds.mcp.api.ToolInfo;
import com.kk.pde.ds.mcp.api.ToolResult;
import com.kk.pde.ds.mcp.api.UnknownToolException;
import com.kk.pde.ds.mcp.llm.TurnResult.Cause;
import com.kk.pde.ds.openrouter.ModelEndpoint;
import com.kk.pde.ds.openrouter.SavedSettings;

/**
 * Tier-1 tests of the steps of one turn in {@link OpenRouterAgent}. For the messages that stay after a
 * turn, see {@link ConversationTest}.
 *
 * <p>The seam is the address of the model endpoint: {@link LocalModelEndpoint} is a small server on this
 * computer, and the settings file in a temporary folder gives its address to the agent. So the real HTTP
 * code and the real settings run, but no request leaves this computer. Each test scripts the answers of the
 * model, then asserts on the result, on the requests and on the tools that ran. A small fake registry
 * stands in for the OSGi service and gives a fixed tool result for each name.</p>
 */
class OpenRouterAgentTest {

    /** A registry that answers each tool name with a fixed result, and records each call. */
    static class FakeRegistry implements IMcpToolRegistry {
        final Map<String, ToolResult> results = new LinkedHashMap<>();
        final List<Map<String, String>> calls = new ArrayList<>();

        @Override public List<ToolInfo> listTools() {
            List<ToolInfo> infos = new ArrayList<>();
            for (String name : results.keySet()) {
                infos.add(new ToolInfo(name, "test tool", "{\"type\":\"object\"}"));
            }
            return infos;
        }

        @Override public ToolResult callTool(String name, Map<String, String> arguments) throws UnknownToolException {
            calls.add(arguments);
            if (!results.containsKey(name)) {
                throw new UnknownToolException(name);
            }
            return results.get(name);
        }
    }

    @TempDir
    File folder;

    private File settings;
    private LocalModelEndpoint server;
    private OpenRouterAgent agent;
    private FakeRegistry registry;

    @BeforeEach
    void setUp() throws IOException {
        server = new LocalModelEndpoint();
        settings = new File(folder, "chatbot.properties");
        save("test-key", "");
        agent = new OpenRouterAgent(settings);
        registry = new FakeRegistry();
        registry.results.put("echo", ToolResult.ok("echoed"));
        agent.setRegistry(registry);
    }

    @AfterEach
    void tearDown() throws IOException {
        server.close();
    }

    /** What the Settings dialog does. */
    private void save(String apiKey, String model) throws IOException {
        new SavedSettings(apiKey, model, server.url()).write(settings);
    }

    private String request(int index) {
        return server.requests().get(index).body;
    }

    private String modelOfRequest(int index) {
        return Json.getString(Json.parse(request(index)), "model");
    }

    static String answer(String finishReason, String content) {
        return "{\"choices\":[{\"finish_reason\":\"" + finishReason + "\",\"message\":{\"role\":\"assistant\",\"content\":\"" + content + "\"}}]}";
    }

    static String toolCall(String finishReason, String tool, String args) {
        return "{\"choices\":[{\"finish_reason\":\"" + finishReason + "\",\"message\":{\"role\":\"assistant\",\"content\":null,"
            + "\"tool_calls\":[{\"id\":\"c1\",\"type\":\"function\",\"function\":{\"name\":\"" + tool + "\",\"arguments\":\"" + args + "\"}}]}}]}";
    }

    private TurnResult chat(String message) {
        return agent.chat(message, "test-model");
    }

    /** The text of the answer. The turn must not fail. */
    private String answerTo(String message) {
        TurnResult result = chat(message);
        assertFalse(result.isFailure(), result.getText());
        assertNull(result.getCause());
        return result.getText();
    }

    /** The text of the failure. The turn must fail with this cause. */
    private String failureOf(String message, Cause cause) {
        TurnResult result = chat(message);
        assertTrue(result.isFailure(), result.getText());
        assertEquals(cause, result.getCause());
        return result.getText();
    }

    @Test
    void returnsTheAnswerWhenTheModelStops() {
        server.answer(answer("stop", "Hello"));

        String result = answerTo("hi");

        assertTrue(result.startsWith("Hello"), result);
        assertTrue(result.contains("**References:** none"), result);
        assertEquals(1, server.requests().size());
    }

    @Test
    void runsTheToolThenReturnsTheNextAnswer() {
        server.answer(toolCall("tool_calls", "echo", "{\\\"message\\\":\\\"x\\\"}"));
        server.answer(answer("stop", "done"));

        String result = answerTo("use echo");

        assertEquals(1, registry.calls.size());
        assertEquals("x", registry.calls.get(0).get("message"));
        assertTrue(result.startsWith("done"), result);
        assertTrue(request(1).contains("echoed"), "the tool result goes back to the model");
    }

    /** The model reads the cause, corrects the arguments and tries again in the same turn. */
    @Test
    void givesTheModelTheTextOfAFailedToolCall() {
        registry.results.put("calculator", ToolResult.failure("Error: division by zero"));
        server.answer(toolCall("tool_calls", "calculator", "{}"));
        server.answer(answer("stop", "You cannot divide by zero."));

        String result = answerTo("1 / 0?");

        assertTrue(request(1).contains("\"content\":\"Error: division by zero\""), request(1));
        assertTrue(result.startsWith("You cannot divide by zero."), result);
    }

    @Test
    void givesTheModelATextForAnUnknownTool() {
        server.answer(toolCall("tool_calls", "nope", "{}"));
        server.answer(answer("stop", "done"));

        String result = answerTo("use nope");

        assertTrue(request(1).contains("Error: unknown tool 'nope'"), request(1));
        assertTrue(result.startsWith("done"), result);
    }

    /**
     * The model stopped in the middle of the arguments, or it sent JSON that has no names. Before the change,
     * the tool ran with no arguments, and the model did not know why its call failed.
     */
    @ParameterizedTest
    @ValueSource(strings = { "{\\\"message\\\":\\\"half", "[\\\"half\\\"]", "half" })
    void doesNotRunAToolWhenItsArgumentsAreNotAJsonObject(String arguments) {
        server.answer(toolCall("tool_calls", "echo", arguments));
        server.answer(answer("stop", "done"));

        String result = answerTo("use echo");

        assertEquals(0, registry.calls.size(), "the tool did not run");
        List<Object> messages = Json.asList(Json.get(Json.parse(request(1)), "messages"));
        assertEquals("Error: the arguments are not a valid JSON object, so the tool 'echo' did not run. "
            + "The arguments start with: " + arguments.replace("\\", ""), Json.getString(messages.get(2), "content"));
        assertTrue(result.startsWith("done"), result);
        // The endpoint reads the arguments of the message before it. An endpoint can refuse text that is not JSON.
        assertTrue(request(1).contains("\"arguments\":\"{}\""), request(1));
    }

    /** The model must not get a very long text a second time. */
    @Test
    void showsOnlyTheStartOfLongArgumentsThatAreNotValid() {
        String longText = String.join("", Collections.nCopies(5000, "x"));
        server.answer(toolCall("tool_calls", "echo", longText));
        server.answer(answer("stop", "done"));

        answerTo("use echo");

        assertTrue(request(1).contains("The arguments start with: xxx"), request(1));
        assertTrue(request(1).length() < 1000, "length " + request(1).length());
    }

    /** Some models send this for a tool that needs no arguments. */
    @ParameterizedTest
    @ValueSource(strings = { "", " ", "null", "{}" })
    void runsAToolWithNoArguments(String arguments) {
        server.answer(toolCall("tool_calls", "echo", arguments));
        server.answer(answer("stop", "done"));

        answerTo("use echo");

        assertEquals(Collections.singletonList(Collections.emptyMap()), registry.calls);
    }

    @Test
    void listsTheSourcesOfTheToolResult() {
        registry.results.put("document_search",
            ToolResult.ok("[1] report.pdf (chunk 2)  (score 0.812)\ntext", Collections.singletonList("report.pdf")));
        server.answer(toolCall("tool_calls", "document_search", "{\\\"query\\\":\\\"q\\\"}"));
        server.answer(answer("stop", "From the report."));

        TurnResult result = chat("what does the report say?");

        assertTrue(result.getText().contains("**References:** \n- report.pdf"), result.getText());
        assertEquals(Collections.singletonList("report.pdf"), result.getSources());
    }

    /**
     * A passage can contain its own bibliography. Before the change, the agent read the text of
     * the tool line by line, and "Smith, J. A study of caching." became a source of the answer.
     */
    @Test
    void aLineThatLooksLikeACitationIsNotASource() {
        registry.results.put("document_search",
            ToolResult.ok("Found 1 relevant passage(s):\n\n[1] report.pdf (chunk 2)  (score 0.812)\n"
                + "References\n[3] Smith, J. A study of caching.", Collections.singletonList("report.pdf")));
        server.answer(toolCall("tool_calls", "document_search", "{\\\"query\\\":\\\"q\\\"}"));
        server.answer(answer("stop", "From the report."));

        String result = answerTo("what does the report say?");

        assertTrue(result.endsWith("**References:** \n- report.pdf\n"), result);
    }

    /** Some providers send tool calls with finish_reason "stop". The calls must still run. */
    @Test
    void runsToolCallsEvenWhenTheFinishReasonIsStop() {
        server.answer(toolCall("stop", "echo", "{}"));
        server.answer(answer("stop", "done"));

        String result = answerTo("use echo");

        assertEquals(1, registry.calls.size());
        assertTrue(result.startsWith("done"), result);
    }

    /** finish_reason "length": the model ran out of tokens. Keep the partial text and say why. */
    @Test
    void returnsThePartialAnswerAndTheReasonWhenTheModelStopsEarly() {
        server.answer(answer("length", "The first half"));

        String result = answerTo("write a long text");

        assertTrue(result.startsWith("The first half"), result);
        assertTrue(result.contains("length"), result);
        assertEquals(1, server.requests().size(), "no second request after an early stop");
    }

    @Test
    void reportsAnEarlyStopWithNoText() {
        server.answer("{\"choices\":[{\"finish_reason\":\"content_filter\",\"message\":{\"role\":\"assistant\",\"content\":null}}]}");

        assertEquals("the model stopped (finish_reason=content_filter) with no answer",
            failureOf("hi", Cause.NO_ANSWER));
    }

    @Test
    void stopsAfterTheMaximumNumberOfSteps() {
        for (int i = 0; i < 10; i++) {
            server.answer(toolCall("tool_calls", "echo", "{}"));
        }

        assertEquals("maximum steps (10) reached without a final answer", failureOf("loop forever", Cause.STEP_LIMIT));
        assertEquals(10, registry.calls.size());
    }

    /** OpenRouter puts the useful part of a provider error in error.metadata.raw. */
    @Test
    void showsTheProviderDetailOfAnError() {
        server.answerRaw(LocalModelEndpoint.http(429, "{\"error\":{\"message\":\"Provider returned error\",\"code\":429,"
            + "\"metadata\":{\"raw\":\"model is temporarily rate-limited upstream\"}}}"));

        assertEquals("the model endpoint gave HTTP 429: Provider returned error "
            + "(model is temporarily rate-limited upstream)", failureOf("hi", Cause.ENDPOINT));
    }

    /** Before the change, both texts were "Error: failed to reach OpenRouter API". */
    @Test
    void showsTheCauseOfAFailedRequest() throws IOException {
        server.answerRaw(LocalModelEndpoint.http(503, ""));
        assertEquals("the model endpoint gave HTTP 503 with no text", failureOf("hi", Cause.ENDPOINT));

        server.stop();
        String result = failureOf("hi", Cause.ENDPOINT);
        assertTrue(result.startsWith("no answer from the model endpoint (java.net.ConnectException"), result);
    }

    /** JSON, but not the answer of a chat. For example, the base URL is the address of a different service. */
    @Test
    void reportsAnAnswerWithNoChoices() {
        server.answer("{\"status\":\"ok\"}");

        assertEquals("unexpected response format from the model endpoint", failureOf("hi", Cause.NO_ANSWER));
    }

    /** Before the change, a chat with a local server needed a false key. */
    @Test
    void aLocalServerNeedsNoKey() throws IOException {
        save("", "");
        server.answer(answer("stop", "Hello"));

        String result = answerTo("hi");

        assertTrue(result.startsWith("Hello"), result);
        assertNull(server.requests().get(0).header("Authorization"));
    }

    @Test
    void sendsTheRequestToTheChatPathWithTheNameOfTheBridge() {
        server.answer(answer("stop", "Hello"));

        chat("hi");

        LocalModelEndpoint.Request request = server.requests().get(0);
        assertTrue(request.head.startsWith("POST /v1/chat/completions "), request.head);
        assertEquals("Bearer test-key", request.header("Authorization"));
        assertEquals("OSGi MCP Bridge", request.header("X-Title"));
    }

    @Test
    void theModelOfTheRequestHasPriorityOverTheSavedModel() throws IOException {
        save("", "vendor/saved");
        server.answer(answer("stop", "one"));
        server.answer(answer("stop", "two"));

        agent.chat("hi", "vendor/of-the-request");
        agent.chat("hi", null);

        assertEquals("vendor/of-the-request", modelOfRequest(0));
        assertEquals("vendor/saved", modelOfRequest(1));
    }

    /** For example {@code "model":" "} in a request to {@code /llm/chat}. */
    @Test
    void aBlankModelOfTheRequestIsNoModel() throws IOException {
        save("", "vendor/saved");
        server.answer(answer("stop", "one"));
        server.answer(answer("stop", "two"));

        agent.chat("hi", " ");
        agent.chat("hi", " vendor/of-the-request ");

        assertEquals("vendor/saved", modelOfRequest(0));
        assertEquals("vendor/of-the-request", modelOfRequest(1));
    }

    /** The user can save a setting in the chat window while the product runs. */
    @Test
    void aSavedSettingAppliesToTheNextMessage() throws IOException {
        server.answer(answer("stop", "one"));
        server.answer(answer("stop", "two"));

        agent.chat("hi", null);
        save("new-key", "vendor/new");
        agent.chat("hi", null);

        assertEquals(ModelEndpoint.DEFAULT_MODEL, modelOfRequest(0));
        assertEquals("vendor/new", modelOfRequest(1));
        assertEquals("Bearer new-key", server.requests().get(1).header("Authorization"));
    }
}
