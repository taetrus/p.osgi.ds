package com.kk.pde.ds.mcp.server;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.UnsupportedEncodingException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.servlet.Servlet;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.http.whiteboard.HttpWhiteboardConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.kk.pde.ds.mcp.api.IMcpToolRegistry;
import com.kk.pde.ds.mcp.api.Json;
import com.kk.pde.ds.mcp.api.ToolInfo;
import com.kk.pde.ds.mcp.api.ToolResult;
import com.kk.pde.ds.mcp.api.UnknownToolException;

/**
 * MCP (Model Context Protocol) server servlet.
 * Handles JSON-RPC 2.0 requests over HTTP at /mcp.
 *
 * Supported methods:
 * - initialize: Protocol handshake
 * - notifications/initialized: Acknowledgement (no response)
 * - tools/list: List available tools with JSON Schema
 * - tools/call: Execute a tool by name
 */
@Component(
	service = Servlet.class,
	property = {
		HttpWhiteboardConstants.HTTP_WHITEBOARD_SERVLET_PATTERN + "=/mcp",
		HttpWhiteboardConstants.HTTP_WHITEBOARD_SERVLET_NAME + "=McpServlet"
	}
)
public class McpServlet extends HttpServlet {

	private static final long serialVersionUID = 1L;
	private static final Logger LOG = LoggerFactory.getLogger(McpServlet.class);

	private static final String PROTOCOL_VERSION = "2024-11-05";
	private static final String SERVER_NAME = "osgi-mcp-server";
	private static final String SERVER_VERSION = "1.0.0";

	/** Cap the request body so a huge POST cannot exhaust heap on the shared Jetty. */
	private static final int MAX_BODY_BYTES = 1024 * 1024;

	private IMcpToolRegistry registry;

	@Activate
	public void activate() {
		LOG.info("McpServlet activated at /mcp");
	}

	@Reference
	public void setRegistry(IMcpToolRegistry registry) {
		this.registry = registry;
	}

	@Override
	protected void doPost(HttpServletRequest req, HttpServletResponse resp)
			throws ServletException, IOException {

		String body;
		try {
			body = readBody(req);
		} catch (UnsupportedEncodingException e) {
			refuse(resp, HttpServletResponse.SC_BAD_REQUEST, "Unknown charset in the Content-Type of the request");
			return;
		}
		if (body == null) {
			refuse(resp, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, "Request too large");
			return;
		}
		LOG.debug("MCP request: {}", body);

		String json = handle(body);
		if (json == null) {
			resp.setStatus(HttpServletResponse.SC_NO_CONTENT);
			return;
		}
		LOG.debug("MCP response: {}", json);
		sendJson(resp, json);
	}

	/**
	 * Dispatch one JSON-RPC request. Returns the response body, or {@code null} when the
	 * reply has no body. Package-private so that a test can call it without HTTP.
	 */
	String handle(String body) {
		Map<String, Object> request;
		try {
			Object parsed = Json.parse(body);
			request = Json.asObject(parsed);
			if (request == null) {
				return Json.stringify(errorResponse(null, -32600, "Invalid request: not a JSON object"));
			}
		} catch (Json.JsonException e) {
			return Json.stringify(errorResponse(null, -32700, "Parse error: " + e.getMessage()));
		}

		// Preserve the id's original JSON type (string vs number vs null) for the reply.
		Object id = request.get("id");
		String method = Json.getString(request, "method");

		if (method == null) {
			return Json.stringify(errorResponse(id, -32600, "Invalid request: missing method"));
		}

		// JSON-RPC 2.0: a request without an "id" member is a notification. The server
		// must not answer it, whatever the method (notifications/initialized, .../cancelled).
		if (!request.containsKey("id")) {
			LOG.debug("MCP notification: {}", method);
			return null;
		}

		Object result;
		if ("initialize".equals(method)) {
			result = successResponse(id, initializeResult());
		} else if ("ping".equals(method)) {
			result = successResponse(id, new LinkedHashMap<String, Object>());
		} else if ("tools/list".equals(method)) {
			result = successResponse(id, toolsListResult());
		} else if ("tools/call".equals(method)) {
			result = handleToolsCall(id, request);
		} else {
			result = errorResponse(id, -32601, "Method not found: " + method);
		}
		return Json.stringify(result);
	}

	private Map<String, Object> initializeResult() {
		LOG.info("MCP initialize request received");
		Map<String, Object> serverInfo = new LinkedHashMap<String, Object>();
		serverInfo.put("name", SERVER_NAME);
		serverInfo.put("version", SERVER_VERSION);

		Map<String, Object> result = new LinkedHashMap<String, Object>();
		result.put("protocolVersion", PROTOCOL_VERSION);
		result.put("capabilities", singletonMap("tools", new LinkedHashMap<String, Object>()));
		result.put("serverInfo", serverInfo);
		return result;
	}

	private Map<String, Object> toolsListResult() {
		List<ToolInfo> tools = registry.listTools();
		LOG.info("MCP tools/list: {} tools available", tools.size());

		List<Object> toolsJson = new ArrayList<Object>();
		for (ToolInfo tool : tools) {
			Map<String, Object> t = new LinkedHashMap<String, Object>();
			t.put("name", tool.getName());
			t.put("description", tool.getDescription());
			// inputSchema is already a JSON string — splice it in verbatim.
			t.put("inputSchema", new Json.Raw(tool.getInputSchema()));
			toolsJson.add(t);
		}
		return singletonMap("tools", toolsJson);
	}

	private Map<String, Object> handleToolsCall(Object id, Map<String, Object> request) {
		Map<String, Object> params = Json.asObject(request.get("params"));
		String toolName = params == null ? null : Json.getString(params, "name");

		if (toolName == null) {
			return errorResponse(id, -32602, "Missing tool name in params");
		}

		Map<String, String> arguments = Json.toStringMap(Json.asObject(params.get("arguments")));
		try {
			return successResponse(id, toolContent(registry.callTool(toolName, arguments)));
		} catch (UnknownToolException e) {
			// MCP: an unknown tool is a protocol error. A failed tool call is a result.
			return errorResponse(id, -32602, e.getMessage());
		}
	}

	private Map<String, Object> toolContent(ToolResult toolResult) {
		Map<String, Object> textItem = new LinkedHashMap<String, Object>();
		textItem.put("type", "text");
		textItem.put("text", toolResult.getText());

		List<Object> content = new ArrayList<Object>();
		content.add(textItem);

		Map<String, Object> result = new LinkedHashMap<String, Object>();
		result.put("content", content);
		result.put("isError", toolResult.isFailure());
		return result;
	}

	private Map<String, Object> successResponse(Object id, Object result) {
		Map<String, Object> resp = new LinkedHashMap<String, Object>();
		resp.put("jsonrpc", "2.0");
		resp.put("id", id);
		resp.put("result", result);
		return resp;
	}

	private Map<String, Object> errorResponse(Object id, int code, String message) {
		Map<String, Object> error = new LinkedHashMap<String, Object>();
		error.put("code", (long) code);
		error.put("message", message);

		Map<String, Object> resp = new LinkedHashMap<String, Object>();
		resp.put("jsonrpc", "2.0");
		resp.put("id", id);
		resp.put("error", error);
		return resp;
	}

	private static Map<String, Object> singletonMap(String key, Object value) {
		Map<String, Object> m = new LinkedHashMap<String, Object>();
		m.put(key, value);
		return m;
	}

	/** Answer a request whose body the servlet did not read, so its id is not known. */
	private void refuse(HttpServletResponse resp, int status, String message) throws IOException {
		resp.setStatus(status);
		sendJson(resp, Json.stringify(errorResponse(null, -32600, message)));
	}

	private void sendJson(HttpServletResponse resp, String json) throws IOException {
		resp.setContentType("application/json");
		resp.setCharacterEncoding("UTF-8");
		PrintWriter writer = resp.getWriter();
		writer.print(json);
		writer.flush();
	}

	/** Read the request body, or null if it exceeds {@link #MAX_BODY_BYTES}. */
	private String readBody(HttpServletRequest req) throws IOException {
		// JSON is UTF-8. Without a charset in the request (curl -d sends a form type),
		// the servlet container would decode the body as ISO-8859-1.
		if (req.getCharacterEncoding() == null) {
			req.setCharacterEncoding("UTF-8");
		}
		StringBuilder sb = new StringBuilder();
		char[] buf = new char[4096];
		int total = 0;
		int n;
		while ((n = req.getReader().read(buf)) != -1) {
			total += n;
			if (total > MAX_BODY_BYTES) {
				return null;
			}
			sb.append(buf, 0, n);
		}
		return sb.toString();
	}
}
