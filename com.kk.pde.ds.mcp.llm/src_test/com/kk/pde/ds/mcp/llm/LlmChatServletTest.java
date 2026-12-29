package com.kk.pde.ds.mcp.llm;

import static com.kk.pde.ds.mcp.llm.OpenRouterAgentTest.answer;
import static com.kk.pde.ds.mcp.llm.OpenRouterAgentTest.toolCall;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.kk.pde.ds.mcp.api.ToolResult;
import com.kk.pde.ds.openrouter.ModelEndpoint;
import com.kk.pde.ds.openrouter.SavedSettings;

/**
 * Tier-1 tests of the responses of {@link LlmChatServlet}. Mockito mocks the request and the response of the
 * servlet container. All other parts are real: the agent, and a {@link LocalModelEndpoint} as the model
 * endpoint. So the tests show what a client of {@code /llm/chat} gets.
 */
class LlmChatServletTest {

    private static final String HI = "{\"message\":\"hi\"}";

    @TempDir
    File folder;

    private File settings;
    private OpenRouterAgentTest.FakeRegistry registry;
    private LocalModelEndpoint server;
    private LlmChatServlet servlet;

    @BeforeEach
    void setUp() throws IOException {
        server = new LocalModelEndpoint();
        settings = new File(folder, "chatbot.properties");
        new SavedSettings("", "vendor/saved", server.url()).write(settings);
        registry = spy(new OpenRouterAgentTest.FakeRegistry());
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

    /**
     * Send this body and examine the whole reply. The mock does what the container does: the status is 200 if
     * the servlet sets none, and {@code getWriter()} fixes the charset. If it is not set before, it is ISO-8859-1.
     */
    private void assertReply(int status, String json, String body) throws Exception {
        HttpServletRequest request = request("POST");
        when(request.getReader()).thenReturn(new BufferedReader(new StringReader(body)));
        assertReply(status, json, request);
    }

    private static HttpServletRequest request(String method) {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn(method);
        when(request.getProtocol()).thenReturn("HTTP/1.1");
        return request;
    }

    private HttpServletResponse assertReply(int status, String json, HttpServletRequest request) throws Exception {
        int[] sentStatus = { 200 };
        String[] charset = { "ISO-8859-1" };
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        HttpServletResponse response = mock(HttpServletResponse.class);
        doAnswer(call -> sentStatus[0] = call.getArgument(0)).when(response).setStatus(anyInt());
        doAnswer(call -> charset[0] = call.getArgument(0)).when(response).setCharacterEncoding(anyString());
        when(response.getWriter()).thenAnswer(call -> new PrintWriter(new OutputStreamWriter(bytes, charset[0])));

        servlet.service(request, response);

        // The container writes its own HTML page after sendError.
        verify(response, never()).sendError(anyInt());
        verify(response, never()).sendError(anyInt(), anyString());
        assertEquals(status + " " + json, sentStatus[0] + " " + new String(bytes.toByteArray(), StandardCharsets.UTF_8));
        verify(response).setContentType("application/json");
        assertEquals("UTF-8", charset[0]);
        return response;
    }

    @Test
    void theAnswerIsInTheResponseField() throws Exception {
        server.answer(toolCall("tool_calls", "echo", "{}"));
        server.answer(answer("stop", "Hello 你好"));

        assertReply(200, "{\"response\":\"Hello 你好\\n\\n---\\n**References:** none\"}", HI);
    }

    @Test
    void anAnswerThatTheModelCutShortHasANote() throws Exception {
        server.answer(answer("length", "The first half"));

        assertReply(200, "{\"response\":\"The first half\\n\\n(The model stopped early: finish_reason=length)"
            + "\\n\\n---\\n**References:** none\"}", HI);
    }

    /** Before the change, a failure was HTTP 200 with {@code {"response":"Error: ..."}}. */
    @Test
    void aFailureOfTheModelEndpointIsABadGateway() throws Exception {
        server.answerRaw(LocalModelEndpoint.http(503, ""));

        assertReply(502, "{\"error\":\"the model endpoint gave HTTP 503 with no text\"}", HI);
    }

    @Test
    void anAnswerThatIsNotUsableIsABadGateway() throws Exception {
        server.answer("{\"status\":\"ok\"}");
        assertReply(502, "{\"error\":\"unexpected response format from the model endpoint\"}", HI);

        server.answer(answer("stop", ""));
        assertReply(502, "{\"error\":\"the model gave an answer with no text\"}", HI);

        server.answer("{\"choices\":[{\"finish_reason\":\"tool_calls\",\"message\":{\"role\":\"assistant\",\"tool_calls\":[]}}]}");
        assertReply(502, "{\"error\":\"tool_calls array is empty\"}", HI);

        // The text of the endpoint can contain each character.
        server.answer(answer("a \\\"b\\\"\\nc 你好", ""));
        assertReply(502, "{\"error\":\"the model stopped (finish_reason=a \\\"b\\\"\\nc 你好) with no answer\"}", HI);
    }

    @Test
    void theStepLimitIsABadGateway() throws Exception {
        for (int step = 1; step <= 10; step++) {
            server.answer(toolCall("tool_calls", "echo", "{}"));
        }

        assertReply(502, "{\"error\":\"maximum steps (10) reached without a final answer\"}", HI);
    }

    /** The status tells who must act: here the user of this application, for a 502 the model endpoint. */
    @Test
    void aMissingKeyIsServiceUnavailable() throws Exception {
        ModelEndpoint noKey = new ModelEndpoint(SavedSettings.NONE);
        // The build removes these settings of the shell. An IDE does not, and then a real request would go out.
        assumeTrue(noKey.getApiKeySource().isEmpty(), "a key is set");
        assumeTrue(noKey.getBaseUrl().startsWith("https://openrouter.ai/"), "a different endpoint is set");
        SavedSettings.NONE.write(settings);

        assertReply(503, "{\"error\":\"no API key. Set OPENROUTER_API_KEY or -Dopenrouter.api.key,"
            + " or save a key in the Settings dialog\"}", HI);
    }

    @Test
    void aRequestThatIsNotCorrectIsABadRequest() throws Exception {
        assertReply(400, "{\"error\":\"Request body must be valid JSON: unexpected character '你' at index 0\"}", "你好");
        assertReply(400, "{\"error\":\"Request body must be JSON with a 'message' field\"}", "{}");
        assertReply(400, "{\"error\":\"Request body must be JSON with a 'message' field\"}", "{\"message\":\" \"}");

        assertEquals(0, server.requests().size());
    }

    @Test
    void aBodyAboveOneMegabyteIsTooLarge() throws Exception {
        char[] text = new char[1024 * 1024];
        Arrays.fill(text, 'a');

        assertReply(413, "{\"error\":\"Request too large\"}", "{\"message\":\"" + new String(text) + "\"}");

        assertEquals(0, server.requests().size());
    }

    @Test
    void aMethodOtherThanPostIsNotAllowed() throws Exception {
        for (String method : new String[] { "GET", "PUT", "DELETE", "PATCH" }) {
            HttpServletResponse response = assertReply(405, "{\"error\":\"Use POST\"}", request(method));

            verify(response).setHeader("Allow", "POST, TRACE, OPTIONS");
        }
    }

    /** Before the change, the page of the container showed the stack trace. */
    @Test
    void anUnknownCharsetIsABadRequest() throws Exception {
        HttpServletRequest request = request("POST");
        when(request.getReader()).thenThrow(new UnsupportedEncodingException("nope"));

        assertReply(400, "{\"error\":\"Unknown charset in the Content-Type of the request\"}", request);
    }

    /** The caller gets no text of the exception, because it can contain internal details. The log has it. */
    @Test
    void aFaultInTheCodeIsAnInternalError() throws Exception {
        String reply = "{\"error\":\"Internal error. The log of the application shows the cause\"}";
        for (Throwable fault : new Throwable[] { new IllegalStateException("internal detail"), new StackOverflowError() }) {
            server.answer(toolCall("tool_calls", "echo", "{}"));
            doThrow(fault).when(registry).callTool(anyString(), anyMap());

            assertReply(500, reply, HI);
        }
    }

    @Test
    void eachRequestIsANewConversation() throws Exception {
        server.answer(answer("stop", "one"));
        server.answer(answer("stop", "two"));

        assertReply(200, "{\"response\":\"one\\n\\n---\\n**References:** none\"}", "{\"message\":\"first\"}");
        assertReply(200, "{\"response\":\"two\\n\\n---\\n**References:** none\"}",
            "{\"message\":\"second\",\"model\":\"vendor/of-the-request\"}");

        String request = server.requests().get(1).body;
        assertEquals("{\"model\":\"vendor/of-the-request\",\"messages\":[{\"role\":\"user\",\"content\":\"second\"}],",
            request.substring(0, request.indexOf("\"tools\"")));
    }
}
