package com.kk.pde.ds.mcp.llm;

import static com.kk.pde.ds.mcp.llm.OpenRouterAgentTest.answer;
import static com.kk.pde.ds.mcp.llm.OpenRouterAgentTest.toolCall;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.kk.pde.ds.mcp.api.ToolResult;
import com.kk.pde.ds.openrouter.SavedSettings;

/**
 * Tier-1 tests of the responses of {@link LlmChatServlet}. Mockito mocks the request and the response of the
 * servlet container. All other parts are real: the agent, and a {@link LocalModelEndpoint} as the model
 * endpoint. So the tests show what a client of {@code /llm/chat} gets.
 */
class LlmChatServletTest {

    @TempDir
    File folder;

    private LocalModelEndpoint server;
    private LlmChatServlet servlet;
    private HttpServletResponse response;

    @BeforeEach
    void setUp() throws IOException {
        server = new LocalModelEndpoint();
        File settings = new File(folder, "chatbot.properties");
        new SavedSettings("", "vendor/saved", server.url()).write(settings);
        OpenRouterAgentTest.FakeRegistry registry = new OpenRouterAgentTest.FakeRegistry();
        registry.results.put("echo", ToolResult.ok("echoed"));
        OpenRouterAgent agent = new OpenRouterAgent(settings);
        agent.setRegistry(registry);
        servlet = new LlmChatServlet();
        servlet.setAgent(agent);
    }

    @AfterEach
    void tearDown() throws IOException {
        server.close();
    }

    /** The body of the response. The servlet sets no status, so the container sends HTTP 200. */
    private String post(String body) throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getReader()).thenReturn(new BufferedReader(new StringReader(body)));
        StringWriter text = new StringWriter();
        response = mock(HttpServletResponse.class);
        when(response.getWriter()).thenReturn(new PrintWriter(text));

        servlet.doPost(request, response);

        verify(response).setContentType("application/json");
        verify(response, never()).setStatus(anyInt());
        verify(response, never()).sendError(anyInt(), anyString());
        return text.toString();
    }

    @Test
    void theAnswerIsInTheResponseField() throws Exception {
        server.answer(toolCall("tool_calls", "echo", "{}"));
        server.answer(answer("stop", "Hello"));

        assertEquals("{\"response\":\"Hello\\n\\n---\\n**References:** none\"}", post("{\"message\":\"hi\"}"));
    }

    @Test
    void anAnswerThatTheModelCutShortHasANote() throws Exception {
        server.answer(answer("length", "The first half"));

        assertEquals("{\"response\":\"The first half\\n\\n(The model stopped early: finish_reason=length)"
            + "\\n\\n---\\n**References:** none\"}", post("{\"message\":\"hi\"}"));
    }

    /** A client must examine the text to see a failure. */
    @Test
    void aFailureIsATextThatStartsWithError() throws Exception {
        server.answerRaw(LocalModelEndpoint.http(503, ""));
        assertEquals("{\"response\":\"Error: the model endpoint gave HTTP 503 with no text\"}",
            post("{\"message\":\"hi\"}"));

        server.answer("{\"status\":\"ok\"}");
        assertEquals("{\"response\":\"Error: unexpected response format from the model endpoint\"}",
            post("{\"message\":\"hi\"}"));

        server.answer(answer("content_filter", ""));
        assertEquals("{\"response\":\"Error: the model stopped (finish_reason=content_filter) with no answer\"}",
            post("{\"message\":\"hi\"}"));

        server.answer("{\"choices\":[{\"finish_reason\":\"tool_calls\",\"message\":{\"role\":\"assistant\",\"tool_calls\":[]}}]}");
        assertEquals("{\"response\":\"Error: tool_calls array is empty\"}", post("{\"message\":\"hi\"}"));
    }

    @Test
    void eachRequestIsANewConversation() throws Exception {
        server.answer(answer("stop", "one"));
        server.answer(answer("stop", "two"));

        post("{\"message\":\"first\"}");
        post("{\"message\":\"second\",\"model\":\"vendor/of-the-request\"}");

        String request = server.requests().get(1).body;
        assertEquals("{\"model\":\"vendor/of-the-request\",\"messages\":[{\"role\":\"user\",\"content\":\"second\"}],",
            request.substring(0, request.indexOf("\"tools\"")));
    }
}
