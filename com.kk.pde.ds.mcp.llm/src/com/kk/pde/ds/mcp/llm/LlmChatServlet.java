package com.kk.pde.ds.mcp.llm;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.UnsupportedEncodingException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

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

import com.kk.pde.ds.mcp.api.Json;

/**
 * HTTP endpoint at POST /llm/chat that runs a conversation of one turn.
 *
 * Request body (JSON):
 *   {"message": "your prompt", "model": "optional-model-override"}
 *
 * Response (JSON), HTTP 200:
 *   {"response": "LLM answer after tool calls"}
 *
 * Each error is {"error": "the cause"} with one of these statuses:
 *   400, 405, 413  the request is not correct
 *   503            the API key is missing
 *   502            the model endpoint failed or gave no usable answer, or the turn reached the step limit
 *   500            a fault in the code. The log shows it
 *
 * The agent automatically uses all tools registered in the OSGi MCP tool registry.
 */
@Component(
	service = Servlet.class,
	property = {
		HttpWhiteboardConstants.HTTP_WHITEBOARD_SERVLET_PATTERN + "=/llm/chat",
		HttpWhiteboardConstants.HTTP_WHITEBOARD_SERVLET_NAME + "=LlmChatServlet"
	}
)
public class LlmChatServlet extends HttpServlet {

	private static final long serialVersionUID = 1L;
	private static final Logger LOG = LoggerFactory.getLogger(LlmChatServlet.class);

	/** Cap the request body so a huge POST cannot exhaust heap on the shared Jetty. */
	private static final int MAX_BODY_BYTES = 1024 * 1024;

	/** HttpServlet handles TRACE and OPTIONS. */
	private static final List<String> METHODS = Arrays.asList("POST", "TRACE", "OPTIONS");

	private OpenRouterAgent agent;

	@Activate
	public void activate() {
		LOG.info("LlmChatServlet activated at /llm/chat");
	}

	@Reference
	public void setAgent(OpenRouterAgent agent) {
		this.agent = agent;
	}

	/** For a method that this class does not have, HttpServlet sends the HTML page of the container. */
	@Override
	protected void service(HttpServletRequest req, HttpServletResponse resp)
			throws ServletException, IOException {
		if (METHODS.contains(req.getMethod())) {
			super.service(req, resp);
			return;
		}
		resp.setHeader("Allow", String.join(", ", METHODS));
		sendError(resp, HttpServletResponse.SC_METHOD_NOT_ALLOWED, "Use POST");
	}

	@Override
	protected void doPost(HttpServletRequest req, HttpServletResponse resp)
			throws ServletException, IOException {

		String body;
		try {
			body = readBody(req);
		} catch (UnsupportedEncodingException e) {
			sendError(resp, HttpServletResponse.SC_BAD_REQUEST,
				"Unknown charset in the Content-Type of the request");
			return;
		}
		if (body == null) {
			sendError(resp, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, "Request too large");
			return;
		}

		String message;
		String model;
		try {
			Object parsed = Json.parse(body);
			message = Json.getString(parsed, "message");
			model = Json.getString(parsed, "model");
		} catch (Json.JsonException e) {
			sendError(resp, HttpServletResponse.SC_BAD_REQUEST,
				"Request body must be valid JSON: " + e.getMessage());
			return;
		}

		if (message == null || message.trim().isEmpty()) {
			sendError(resp, HttpServletResponse.SC_BAD_REQUEST,
				"Request body must be JSON with a 'message' field");
			return;
		}

		LOG.info("LLM chat request: {}", message);
		TurnResult result;
		try {
			result = agent.chat(message, model);
		} catch (RuntimeException | Error e) {
			// A fault in the code, not a failed turn. The error page of the container would show the stack trace.
			LOG.error("LLM chat request failed", e);
			sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
				"Internal error. The log of the application shows the cause");
			return;
		}
		if (result.isFailure()) {
			sendError(resp, result.getCause() == TurnResult.Cause.NO_KEY
				? HttpServletResponse.SC_SERVICE_UNAVAILABLE : HttpServletResponse.SC_BAD_GATEWAY, result.getText());
			return;
		}
		sendJson(resp, HttpServletResponse.SC_OK, "response", result.getText());
	}

	/** Do not use {@link HttpServletResponse#sendError}: the container then writes its own HTML page. */
	private static void sendError(HttpServletResponse resp, int status, String text) throws IOException {
		sendJson(resp, status, "error", text);
	}

	/** Send a JSON object with one field. */
	private static void sendJson(HttpServletResponse resp, int status, String field, String text) throws IOException {
		resp.setStatus(status);
		resp.setContentType("application/json");
		resp.setCharacterEncoding("UTF-8");
		PrintWriter writer = resp.getWriter();
		writer.print(Json.stringify(Collections.singletonMap(field, text)));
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
