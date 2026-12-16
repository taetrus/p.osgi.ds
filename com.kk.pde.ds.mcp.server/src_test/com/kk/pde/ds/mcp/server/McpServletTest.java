package com.kk.pde.ds.mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.kk.pde.ds.mcp.api.IMcpTool;
import com.kk.pde.ds.mcp.api.IMcpToolRegistry;
import com.kk.pde.ds.mcp.api.Json;

/**
 * Tier-1 tests of the JSON-RPC dispatch in {@link McpServlet}, with no HTTP server.
 *
 * <p>The seam: {@code handle(String)} takes the request body and returns the response body,
 * or {@code null} when the reply has no body (a notification). {@code doPost} only reads
 * the body, calls {@code handle} and writes the result. So the protocol rules are testable
 * as plain string in, string out.</p>
 */
class McpServletTest {

    private McpServlet servlet;

    @BeforeEach
    void setUp() {
        final IMcpTool echo = new IMcpTool() {
            @Override public String getName() { return "echo"; }
            @Override public String getDescription() { return "Echoes"; }
            @Override public String getInputSchema() { return "{\"type\":\"object\"}"; }
            @Override public String execute(Map<String, String> arguments) { return "Echo: " + arguments.get("message"); }
        };
        servlet = new McpServlet();
        servlet.setRegistry(new IMcpToolRegistry() {
            @Override public List<IMcpTool> getTools() { return Collections.singletonList(echo); }
            @Override public IMcpTool getTool(String name) { return "echo".equals(name) ? echo : null; }
        });
    }

    private Map<String, Object> call(String body) {
        String response = servlet.handle(body);
        return Json.asObject(Json.parse(response));
    }

    @Test
    void keepsTheTypeOfTheRequestId() {
        assertEquals("abc", call("{\"jsonrpc\":\"2.0\",\"id\":\"abc\",\"method\":\"tools/list\"}").get("id"));
        assertEquals(7L, call("{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/list\"}").get("id"));
    }

    @Test
    void callsATool() {
        Map<String, Object> r = call("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"echo\",\"arguments\":{\"message\":\"hi\"}}}");

        assertTrue(Json.stringify(r.get("result")).contains("Echo: hi"), Json.stringify(r));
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
}
