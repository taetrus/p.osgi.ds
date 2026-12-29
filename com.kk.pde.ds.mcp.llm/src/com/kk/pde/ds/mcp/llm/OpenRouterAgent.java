package com.kk.pde.ds.mcp.llm;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.kk.pde.ds.mcp.api.IMcpToolRegistry;
import com.kk.pde.ds.mcp.api.Json;
import com.kk.pde.ds.mcp.api.ToolInfo;
import com.kk.pde.ds.mcp.api.ToolResult;
import com.kk.pde.ds.mcp.api.UnknownToolException;
import com.kk.pde.ds.openrouter.ModelEndpoint;
import com.kk.pde.ds.openrouter.ModelEndpointException;
import com.kk.pde.ds.openrouter.SavedSettings;

/**
 * Bridges the OSGi MCP tool registry to the {@link ModelEndpoint}.
 *
 * Lists and calls the tools through IMcpToolRegistry via OSGi @Reference —
 * no HTTP call to the MCP server needed; tool execution happens in-process.
 *
 * Agent loop:
 *  1. Sends user message + tools to the model endpoint (chat completions)
 *  2. If model responds with tool_calls: executes the tool via the registry,
 *     appends the result to the conversation, and repeats
 *  3. If model responds with stop: returns the final text answer
 *
 * ModelEndpoint owns the settings (API key, model, base URL), the HTTP exchange and the failures.
 */
@Component(service = OpenRouterAgent.class)
public class OpenRouterAgent {

	private static final Logger LOG = LoggerFactory.getLogger(OpenRouterAgent.class);
	private static final int MAX_TURNS = 10;

	/** The name of this application for the model endpoint. */
	private static final String TITLE = "OSGi MCP Bridge";

	private final File settingsFile;
	private IMcpToolRegistry registry;

	public OpenRouterAgent() {
		this(SavedSettings.FILE);
	}

	/** Use a specific settings file. Package-private so that a test can use a temporary file. */
	OpenRouterAgent(File settingsFile) {
		this.settingsFile = settingsFile;
	}

	@Activate
	public void activate() {
		LOG.info("OpenRouterAgent activated");
	}

	@Reference
	public void setRegistry(IMcpToolRegistry registry) {
		this.registry = registry;
	}

	/**
	 * Run an agent conversation with one user message, for {@code /llm/chat}. It reads the saved settings each
	 * time, so a setting that the user saves in the chat window applies to the next call.
	 *
	 * @param modelOverride model ID for this call, or null/empty for the model of the settings
	 */
	public String chat(String userMessage, String modelOverride) {
		List<String> messages = new ArrayList<String>();
		messages.add(Json.stringify(userMessageJson(userMessage)));

		return chatWithHistory(messages, modelOverride, new ModelEndpoint(SavedSettings.read(settingsFile)));
	}

	/**
	 * Run an agent conversation with externally-managed message history. The caller provides the full
	 * message list (including prior user/assistant messages); new messages from tool-call loops are
	 * appended to it.
	 *
	 * @param messages     mutable list of JSON message strings (caller retains reference)
	 * @param modelOverride model ID to use, or null/empty for the model of the endpoint
	 * @param endpoint     where the requests go. All requests of one call use it, also if the user saves
	 *                     other settings during the call
	 * @return final text answer from the LLM, or error string
	 */
	public String chatWithHistory(List<String> messages, String modelOverride, ModelEndpoint endpoint) {
		String model = (modelOverride != null && !modelOverride.isEmpty()) ? modelOverride : endpoint.getModel();

		List<ToolInfo> tools = registry.listTools();
		String toolsJson = buildToolsJson(tools);
		LOG.info("Chat with history: model={}, messages={}, tools={}",
			model, messages.size(), tools.size());

		// The sources of all tool results of this answer (insertion-ordered, deduped).
		Set<String> sources = new LinkedHashSet<String>();

		for (int turn = 0; turn < MAX_TURNS; turn++) {
			String requestBody = buildRequest(model, messages, toolsJson);
			Object response;
			try {
				response = endpoint.post("/chat/completions", TITLE, requestBody);
			} catch (ModelEndpointException e) {
				return "Error: " + e.getMessage();
			}
			if (LOG.isDebugEnabled()) {
				LOG.debug("Answer of the model endpoint (turn {}): {}", turn, Json.stringify(response));
			}

			List<Object> choices = Json.asList(Json.get(response, "choices"));
			if (choices == null || choices.isEmpty()) {
				return "Error: unexpected response format from the model endpoint";
			}

			Object firstChoice = choices.get(0);
			String finishReason = Json.getString(firstChoice, "finish_reason");
			Object message = Json.get(firstChoice, "message");

			// Tool calls decide the next step, not finish_reason: some providers send tool
			// calls with finish_reason "stop".
			List<Object> toolCalls = Json.asList(Json.get(message, "tool_calls"));
			if (toolCalls != null && !toolCalls.isEmpty()) {
				// One assistant message must echo ALL tool calls, followed by one tool
				// result per call — appending only the first breaks strict providers.
				messages.add(buildAssistantToolCallsMessage(toolCalls));

				for (Object call : toolCalls) {
					String callId = Json.getString(call, "id");
					Object function = Json.get(call, "function");
					String toolName = Json.getString(function, "name");
					Map<String, String> args = parseArguments(function);

					messages.add(Json.stringify(toolMessage(callId, callTool(toolName, args, sources))));
				}
				continue;
			}
			if ("tool_calls".equals(finishReason)) {
				return "Error: tool_calls array is empty";
			}

			String content = Json.getString(message, "content");
			if (content != null) {
				messages.add(Json.stringify(assistantMessage(content)));
			}
			if ("stop".equals(finishReason) || finishReason == null) {
				String answer = content != null ? content : "(no content in response)";
				return appendReferences(answer, sources);
			}

			// The model stopped early, for example "length" (no tokens left) or
			// "content_filter". Keep the partial text and say why it ended.
			LOG.warn("Model stopped early: finish_reason={}", finishReason);
			if (content == null || content.trim().isEmpty()) {
				return "Error: the model stopped (finish_reason=" + finishReason + ") with no answer";
			}
			return appendReferences(content + "\n\n(The model stopped early: finish_reason=" + finishReason + ")",
				sources);
		}

		return "Error: maximum turns (" + MAX_TURNS + ") reached without a final answer";
	}

	/**
	 * Call the tool and add its sources to {@code sources}. Returns the text for the model. This
	 * is also the text of a failed call or of an unknown tool, so that the model can try again.
	 */
	private String callTool(String toolName, Map<String, String> args, Set<String> sources) {
		try {
			ToolResult result = registry.callTool(toolName, args);
			sources.addAll(result.getSources());
			return result.getText();
		} catch (UnknownToolException e) {
			return "Error: unknown tool '" + toolName + "'";
		}
	}

	/**
	 * Append a References footer to the answer. Lists the sources of the tool results, or
	 * "none" when the answer used no documents. Added to the returned text only —
	 * never to the conversation history.
	 */
	private String appendReferences(String answer, Set<String> sources) {
		StringBuilder sb = new StringBuilder(answer == null ? "" : answer);
		sb.append("\n\n---\n**References:** ");
		if (sources.isEmpty()) {
			sb.append("none");
		} else {
			sb.append("\n");
			for (String source : sources) {
				sb.append("- ").append(source).append("\n");
			}
		}
		return sb.toString();
	}

	private String buildToolsJson(List<ToolInfo> tools) {
		StringBuilder sb = new StringBuilder("[");
		for (int i = 0; i < tools.size(); i++) {
			if (i > 0) sb.append(",");
			ToolInfo tool = tools.get(i);
			sb.append("{\"type\":\"function\",\"function\":{");
			sb.append("\"name\":\"").append(Json.escape(tool.getName())).append("\",");
			sb.append("\"description\":\"").append(Json.escape(tool.getDescription())).append("\",");
			sb.append("\"parameters\":").append(tool.getInputSchema());
			sb.append("}}");
		}
		sb.append("]");
		return sb.toString();
	}

	private String buildRequest(String model, List<String> messages, String toolsJson) {
		StringBuilder sb = new StringBuilder("{");
		sb.append("\"model\":\"").append(Json.escape(model)).append("\",");
		sb.append("\"messages\":[");
		for (int i = 0; i < messages.size(); i++) {
			if (i > 0) sb.append(",");
			sb.append(messages.get(i));
		}
		sb.append("],");
		sb.append("\"tools\":").append(toolsJson).append(",");
		sb.append("\"tool_choice\":\"auto\"");
		sb.append("}");
		return sb.toString();
	}

	/**
	 * Extract tool-call arguments into a flat string map for {@link IMcpToolRegistry#callTool},
	 * handling both formats models emit: {@code "arguments":"{...}"} (a JSON string, the
	 * OpenAI standard) and {@code "arguments":{...}} (a JSON object, which several
	 * OpenRouter models produce). Scalars become their textual form; nested values are
	 * re-serialized to JSON so a tool that opts into structured input still gets it.
	 */
	private Map<String, String> parseArguments(Object function) {
		return Json.toStringMap(argumentsObject(function));
	}

	/** Normalize a function's {@code arguments} (string- or object-form) to a map. */
	private Map<String, Object> argumentsObject(Object function) {
		Object args = Json.get(function, "arguments");
		if (args instanceof Map) {
			return Json.asObject(args);
		}
		if (args instanceof String) {
			String s = ((String) args).trim();
			if (!s.isEmpty()) {
				try {
					Map<String, Object> parsed = Json.asObject(Json.parse(s));
					if (parsed != null) {
						return parsed;
					}
				} catch (Json.JsonException ignored) {
					// malformed arguments — fall through to empty
				}
			}
		}
		return new LinkedHashMap<String, Object>();
	}

	/**
	 * Build the assistant message that echoes every tool call the model requested.
	 * Arguments are re-serialized to a JSON string, the format the OpenAI/OpenRouter
	 * protocol expects on the assistant turn.
	 */
	private String buildAssistantToolCallsMessage(List<Object> toolCalls) {
		List<Object> normalized = new ArrayList<Object>();
		for (Object call : toolCalls) {
			Map<String, Object> function = new LinkedHashMap<String, Object>();
			function.put("name", Json.getString(call, "name") != null
				? Json.getString(call, "name")
				: Json.getString(Json.get(call, "function"), "name"));
			function.put("arguments", Json.stringify(argumentsObject(Json.get(call, "function"))));

			Map<String, Object> entry = new LinkedHashMap<String, Object>();
			entry.put("id", Json.getString(call, "id"));
			entry.put("type", "function");
			entry.put("function", function);
			normalized.add(entry);
		}
		Map<String, Object> msg = new LinkedHashMap<String, Object>();
		msg.put("role", "assistant");
		msg.put("content", null);
		msg.put("tool_calls", normalized);
		return Json.stringify(msg);
	}

	private Map<String, Object> userMessageJson(String content) {
		Map<String, Object> msg = new LinkedHashMap<String, Object>();
		msg.put("role", "user");
		msg.put("content", content);
		return msg;
	}

	private Map<String, Object> assistantMessage(String content) {
		Map<String, Object> msg = new LinkedHashMap<String, Object>();
		msg.put("role", "assistant");
		msg.put("content", content);
		return msg;
	}

	private Map<String, Object> toolMessage(String callId, String content) {
		Map<String, Object> msg = new LinkedHashMap<String, Object>();
		msg.put("role", "tool");
		msg.put("tool_call_id", callId);
		msg.put("content", content);
		return msg;
	}
}
