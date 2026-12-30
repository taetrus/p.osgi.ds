package com.kk.pde.ds.mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.UnsupportedEncodingException;
import java.util.Collections;
import java.util.Map;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.kk.pde.ds.mcp.api.Json;
import com.kk.pde.ds.mcp.server.tools.CalculatorTool;
import com.kk.pde.ds.mcp.server.tools.EchoTool;

/**
 * Tier-1 tests of the JSON-RPC dispatch in {@link McpServlet}, with no HTTP server.
 *
 * <p>The seam: {@code handle(String)} takes the request body and returns the response body,
 * or {@code null} when the reply has no body (a notification). {@code doPost} only reads
 * the body, calls {@code handle} and writes the result. So the protocol rules are testable
 * as plain string in, string out. Only the test of a request that is not readable needs
 * {@code doPost}, with a mock request and response.</p>
 */
class McpServletTest {

    private McpServlet servlet;

    @BeforeEach
    void setUp() {
        McpToolRegistry registry = new McpToolRegistry();
        registry.addTool(new EchoTool());
        registry.addTool(new CalculatorTool());
        servlet = new McpServlet();
        servlet.setRegistry(registry);
    }

    private Map<String, Object> call(String body) {
        String response = servlet.handle(body);
        return Json.asObject(Json.parse(response));
    }

    private Map<String, Object> callTool(String name, String arguments) {
        return call("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"" + name
            + "\",\"arguments\":" + arguments + "}}");
    }

    @Test
    void keepsTheTypeOfTheRequestId() {
        assertEquals("abc", call("{\"jsonrpc\":\"2.0\",\"id\":\"abc\",\"method\":\"tools/list\"}").get("id"));
        assertEquals(7L, call("{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/list\"}").get("id"));
    }

    @Test
    void callsATool() {
        Map<String, Object> r = callTool("echo", "{\"message\":\"hi\"}");

        assertEquals("{\"content\":[{\"type\":\"text\",\"text\":\"Echo: hi\"}],\"isError\":false}",
            Json.stringify(r.get("result")));
    }

    /**
     * MCP: a failed tool call is a result with {@code isError: true}, not a JSON-RPC error, so
     * that the client can read the text and try again. Before the change, {@code isError} was
     * {@code false}, because the tool returned the text "Error: ..." and threw no exception.
     */
    @Test
    void marksAFailedToolCall() {
        Map<String, Object> r = callTool("calculator", "{\"a\":1,\"b\":0,\"operation\":\"divide\"}");

        assertNull(r.get("error"));
        assertEquals("{\"content\":[{\"type\":\"text\",\"text\":\"Error: division by zero\"}],\"isError\":true}",
            Json.stringify(r.get("result")));
    }

    /** MCP: an unknown tool is a protocol error. No tool ran, so there is no result. */
    @Test
    void reportsAnUnknownToolAsAProtocolError() {
        Map<String, Object> r = callTool("nope", "{}");

        assertNull(r.get("result"));
        assertEquals(-32602L, Json.get(r.get("error"), "code"));
        assertEquals("Unknown tool: nope", Json.get(r.get("error"), "message"));
    }

    @Test
    void listsTheToolsWithTheirInputSchema() {
        Map<String, Object> r = call("{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/list\"}");

        Object echo = Json.asList(Json.get(r.get("result"), "tools")).get(0);
        assertEquals("echo", Json.get(echo, "name"));
        assertEquals("Echoes back the provided message", Json.get(echo, "description"));
        assertEquals("object", Json.get(Json.get(echo, "inputSchema"), "type"));
    }

    @Test
    void answersPingWithAnEmptyResult() {
        Map<String, Object> r = call("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"ping\"}");

        assertEquals(Collections.emptyMap(), r.get("result"));
        assertNull(r.get("error"));
    }

    /** JSON-RPC: a request without an id is a notification, and gets no response. */
    @Test
    void sendsNoBodyForANotification() {
        assertNull(servlet.handle("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}"));
        assertNull(servlet.handle("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/cancelled\",\"params\":{\"requestId\":1}}"));
    }

    @Test
    void reportsAnUnknownMethod() {
        Map<String, Object> r = call("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"nope\"}");

        assertEquals(-32601L, Json.get(r.get("error"), "code"));
    }

    @Test
    void reportsAParseError() {
        Map<String, Object> r = call("{not json");

        assertEquals(-32700L, Json.get(r.get("error"), "code"));
        assertTrue(r.containsKey("id") && r.get("id") == null, "a parse error has id null");
    }

    /** A deeply nested body must give a JSON-RPC error, not a StackOverflowError (HTTP 500). */
    @Test
    void reportsTooDeepNestingAsAParseError() {
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 100_000; i++) {
            deep.append('[');
        }

        Map<String, Object> r = call(deep.toString());

        assertEquals(-32700L, Json.get(r.get("error"), "code"));
    }

    /** Before the change, the page of the container showed the stack trace. */
    @Test
    void anUnknownCharsetIsABadRequest() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        StringWriter reply = new StringWriter();
        when(request.getReader()).thenThrow(new UnsupportedEncodingException("nope"));
        when(response.getWriter()).thenReturn(new PrintWriter(reply));

        servlet.doPost(request, response);

        verify(response).setStatus(400);
        verify(response).setContentType("application/json");
        assertEquals("{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":-32600,"
            + "\"message\":\"Unknown charset in the Content-Type of the request\"}}", reply.toString());
    }
}
