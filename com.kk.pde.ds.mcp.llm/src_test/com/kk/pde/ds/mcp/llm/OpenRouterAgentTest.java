package com.kk.pde.ds.mcp.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.kk.pde.ds.mcp.api.IMcpToolRegistry;
import com.kk.pde.ds.mcp.api.ToolInfo;
import com.kk.pde.ds.mcp.api.ToolResult;
import com.kk.pde.ds.mcp.api.UnknownToolException;

/**
 * Tier-1 tests of the agent loop in {@link OpenRouterAgent}, with no network.
 *
 * <p>The seam: {@code post(...)} is package-private, so this test subclasses the agent and
 * answers each request from a queue of canned chat-completions responses. A small fake
 * registry stands in for the OSGi service and gives a fixed tool result for each name. This is
 * the cheapest way to test a loop that normally talks to a remote model: script the remote
 * side, then assert on what the loop returned and on which tools it ran.</p>
 */
class OpenRouterAgentTest {

    /** Answers each request with the next canned response, and keeps the request bodies. */
    static class ScriptedAgent extends OpenRouterAgent {
        final Deque<String> responses = new ArrayDeque<>();
        final List<String> requests = new ArrayList<>();

        @Override
        String post(String apiKey, String baseUrl, String jsonBody) {
            requests.add(jsonBody);
            return responses.poll();
        }
    }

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

    private ScriptedAgent agent;
    private FakeRegistry registry;

    @BeforeEach
    void setUp() {
        agent = new ScriptedAgent();
        registry = new FakeRegistry();
        registry.results.put("echo", ToolResult.ok("echoed"));
        agent.setRegistry(registry);
    }

    private static String answer(String finishReason, String content) {
        return "{\"choices\":[{\"finish_reason\":\"" + finishReason + "\",\"message\":{\"role\":\"assistant\",\"content\":\"" + content + "\"}}]}";
    }

    private static String toolCall(String finishReason, String tool, String args) {
        return "{\"choices\":[{\"finish_reason\":\"" + finishReason + "\",\"message\":{\"role\":\"assistant\",\"content\":null,"
            + "\"tool_calls\":[{\"id\":\"c1\",\"type\":\"function\",\"function\":{\"name\":\"" + tool + "\",\"arguments\":\"" + args + "\"}}]}}]}";
    }

    private String chat(String message) {
        return agent.chat(message, "test-model", "test-key", "http://unused");
    }

    @Test
    void returnsTheAnswerWhenTheModelStops() {
        agent.responses.add(answer("stop", "Hello"));

        String result = chat("hi");

        assertTrue(result.startsWith("Hello"), result);
        assertTrue(result.contains("**References:** none"), result);
        assertEquals(1, agent.requests.size());
    }

    @Test
    void runsTheToolThenReturnsTheNextAnswer() {
        agent.responses.add(toolCall("tool_calls", "echo", "{\\\"message\\\":\\\"x\\\"}"));
        agent.responses.add(answer("stop", "done"));

        String result = chat("use echo");

        assertEquals(1, registry.calls.size());
        assertEquals("x", registry.calls.get(0).get("message"));
        assertTrue(result.startsWith("done"), result);
        assertTrue(agent.requests.get(1).contains("echoed"), "the tool result goes back to the model");
    }

    /** The model reads the cause, corrects the arguments and tries again in the same answer. */
    @Test
    void givesTheModelTheTextOfAFailedToolCall() {
        registry.results.put("calculator", ToolResult.failure("Error: division by zero"));
        agent.responses.add(toolCall("tool_calls", "calculator", "{}"));
        agent.responses.add(answer("stop", "You cannot divide by zero."));

        String result = chat("1 / 0?");

        assertTrue(agent.requests.get(1).contains("\"content\":\"Error: division by zero\""), agent.requests.get(1));
        assertTrue(result.startsWith("You cannot divide by zero."), result);
    }

    @Test
    void givesTheModelATextForAnUnknownTool() {
        agent.responses.add(toolCall("tool_calls", "nope", "{}"));
        agent.responses.add(answer("stop", "done"));

        String result = chat("use nope");

        assertTrue(agent.requests.get(1).contains("Error: unknown tool 'nope'"), agent.requests.get(1));
        assertTrue(result.startsWith("done"), result);
    }

    @Test
    void listsTheSourcesOfTheToolResult() {
        registry.results.put("document_search",
            ToolResult.ok("[1] report.pdf (chunk 2)  (score 0.812)\ntext", Collections.singletonList("report.pdf")));
        agent.responses.add(toolCall("tool_calls", "document_search", "{\\\"query\\\":\\\"q\\\"}"));
        agent.responses.add(answer("stop", "From the report."));

        String result = chat("what does the report say?");

        assertTrue(result.contains("**References:** \n- report.pdf"), result);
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
        agent.responses.add(toolCall("tool_calls", "document_search", "{\\\"query\\\":\\\"q\\\"}"));
        agent.responses.add(answer("stop", "From the report."));

        String result = chat("what does the report say?");

        assertTrue(result.endsWith("**References:** \n- report.pdf\n"), result);
    }

    /** Some providers send tool calls with finish_reason "stop". The calls must still run. */
    @Test
    void runsToolCallsEvenWhenTheFinishReasonIsStop() {
        agent.responses.add(toolCall("stop", "echo", "{}"));
        agent.responses.add(answer("stop", "done"));

        String result = chat("use echo");

        assertEquals(1, registry.calls.size());
        assertTrue(result.startsWith("done"), result);
    }

    /** finish_reason "length": the model ran out of tokens. Keep the partial text and say why. */
    @Test
    void returnsThePartialAnswerAndTheReasonWhenTheModelStopsEarly() {
        agent.responses.add(answer("length", "The first half"));

        String result = chat("write a long text");

        assertTrue(result.startsWith("The first half"), result);
        assertTrue(result.contains("length"), result);
        assertFalse(result.contains("maximum turns"), result);
        assertEquals(1, agent.requests.size(), "no second request after an early stop");
    }

    @Test
    void reportsAnEarlyStopWithNoText() {
        agent.responses.add("{\"choices\":[{\"finish_reason\":\"content_filter\",\"message\":{\"role\":\"assistant\",\"content\":null}}]}");

        String result = chat("hi");

        assertTrue(result.startsWith("Error:"), result);
        assertTrue(result.contains("content_filter"), result);
    }

    @Test
    void stopsAfterTheMaximumNumberOfTurns() {
        for (int i = 0; i < 10; i++) {
            agent.responses.add(toolCall("tool_calls", "echo", "{}"));
        }

        String result = chat("loop forever");

        assertEquals(10, registry.calls.size());
        assertTrue(result.contains("maximum turns (10)"), result);
    }

    /** OpenRouter puts the useful part of a provider error in error.metadata.raw. */
    @Test
    void showsTheProviderDetailOfAnError() {
        agent.responses.add("{\"error\":{\"message\":\"Provider returned error\",\"code\":429,"
            + "\"metadata\":{\"raw\":\"model is temporarily rate-limited upstream\"}}}");

        String result = chat("hi");

        assertTrue(result.startsWith("Error from OpenRouter: Provider returned error"), result);
        assertTrue(result.contains("temporarily rate-limited upstream"), result);
    }
}
