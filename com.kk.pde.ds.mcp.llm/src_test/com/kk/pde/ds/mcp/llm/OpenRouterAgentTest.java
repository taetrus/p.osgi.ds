package com.kk.pde.ds.mcp.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.kk.pde.ds.mcp.api.IMcpTool;
import com.kk.pde.ds.mcp.api.IMcpToolRegistry;

/**
 * Tier-1 tests of the agent loop in {@link OpenRouterAgent}, with no network.
 *
 * <p>The seam: {@code post(...)} is package-private, so this test subclasses the agent and
 * answers each request from a queue of canned chat-completions responses. A small fake
 * registry stands in for the OSGi service. This is the cheapest way to test a loop that
 * normally talks to a remote model: script the remote side, then assert on what the loop
 * returned and on which tools it ran.</p>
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

    /** A tool that records each call and answers with a fixed text. */
    static class RecordingTool implements IMcpTool {
        final String name;
        final String answer;
        final List<Map<String, String>> calls = new ArrayList<>();

        RecordingTool(String name, String answer) {
            this.name = name;
            this.answer = answer;
        }

        @Override public String getName() { return name; }
        @Override public String getDescription() { return "test tool"; }
        @Override public String getInputSchema() { return "{\"type\":\"object\"}"; }
        @Override public String execute(Map<String, String> arguments) {
            calls.add(arguments);
            return answer;
        }
    }

    private ScriptedAgent agent;
    private RecordingTool echo;
    private RecordingTool search;

    @BeforeEach
    void setUp() {
        agent = new ScriptedAgent();
        echo = new RecordingTool("echo", "echoed");
        search = new RecordingTool("document_search", "Found 1 relevant passage(s):\n\n[1] report.pdf (chunk 2)  (score 0.812)\ntext");
        final List<IMcpTool> tools = Arrays.<IMcpTool>asList(echo, search);
        agent.setRegistry(new IMcpToolRegistry() {
            @Override public List<IMcpTool> getTools() { return tools; }
            @Override public IMcpTool getTool(String name) {
                for (IMcpTool t : tools) {
                    if (t.getName().equals(name)) return t;
                }
                return null;
            }
        });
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

        assertEquals(1, echo.calls.size());
        assertEquals("x", echo.calls.get(0).get("message"));
        assertTrue(result.startsWith("done"), result);
        assertTrue(agent.requests.get(1).contains("echoed"), "the tool result goes back to the model");
    }

    @Test
    void listsTheDocumentsThatDocumentSearchReturned() {
        agent.responses.add(toolCall("tool_calls", "document_search", "{\\\"query\\\":\\\"q\\\"}"));
        agent.responses.add(answer("stop", "From the report."));

        String result = chat("what does the report say?");

        assertTrue(result.contains("**References:** \n- report.pdf"), result);
    }

    /** Some providers send tool calls with finish_reason "stop". The calls must still run. */
    @Test
    void runsToolCallsEvenWhenTheFinishReasonIsStop() {
        agent.responses.add(toolCall("stop", "echo", "{}"));
        agent.responses.add(answer("stop", "done"));

        String result = chat("use echo");

        assertEquals(1, echo.calls.size());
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

        assertEquals(10, echo.calls.size());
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
