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
import com.kk.pde.ds.mcp.llm.TurnResult.Cause;
import com.kk.pde.ds.openrouter.ModelEndpoint;
import com.kk.pde.ds.openrouter.ModelEndpointException;
import com.kk.pde.ds.openrouter.SavedSettings;

/**
 * Bridges the OSGi MCP tool registry to the {@link ModelEndpoint}.
 *
 * Lists and calls the tools through IMcpToolRegistry via OSGi @Reference —
 * no HTTP call to the MCP server needed; tool execution happens in-process.
 *
 * It runs the steps of a turn. Each step is one request to the model endpoint:
 *  1. Sends the messages + tools to the model endpoint (chat completions)
 *  2. If model responds with tool_calls: executes the tool via the registry,
 *     appends the result to the messages, and does the next step
 *  3. If model responds with stop: returns the final text answer
 *
 * A {@link Conversation} owns the messages, and it decides which messages stay after the turn.
 * ModelEndpoint owns the settings (API key, model, base URL), the HTTP exchange and the failures.
 */
@Component(service = OpenRouterAgent.class)
public class OpenRouterAgent {

	private static final Logger LOG = LoggerFactory.getLogger(OpenRouterAgent.class);
	private static final int MAX_STEPS = 10;

	/** The model wrote the arguments, so the start of them is sufficient to find the fault. */
	private static final int MAX_SHOWN_ARGUMENT_CHARS = 200;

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

	/** Make an empty conversation, for example for a chat window. */
	public Conversation newConversation() {
		return new Conversation(this);
	}

	/**
	 * Run a conversation of one turn, for {@code /llm/chat}. It reads the saved settings each
	 * time, so a setting that the user saves in the chat window applies to the next call.
	 *
	 * @param modelOverride model ID for this call, or null/blank for the model of the settings
	 */
	public TurnResult chat(String userMessage, String modelOverride) {
		return newConversation().send(userMessage, modelOverride, new ModelEndpoint(SavedSettings.read(settingsFile)));
	}

	/**
	 * Run the steps of one turn, for {@link Conversation}.
	 *
	 * @param messages the messages of the conversation, each as JSON. The last one is the new message of
	 *                 the user. This method appends the messages of the model and of the tools.
	 */
	TurnResult runTurn(List<String> messages, String modelOverride, ModelEndpoint endpoint) {
		String override = modelOverride == null ? "" : modelOverride.trim();
		String model = override.isEmpty() ? endpoint.getModel() : override;

		List<ToolInfo> tools = registry.listTools();
		String toolsJson = buildToolsJson(tools);
		LOG.info("Turn starts: model={}, messages={}, tools={}",
			model, messages.size(), tools.size());

		// The sources of all tool results of this turn (insertion-ordered, deduped).
		Set<String> sources = new LinkedHashSet<String>();

		for (int step = 1; step <= MAX_STEPS; step++) {
			String requestBody = buildRequest(model, messages, toolsJson);
			Object response;
			try {
				response = endpoint.post("/chat/completions", TITLE, requestBody);
			} catch (ModelEndpointException e) {
				return TurnResult.failure(e.getReason() == ModelEndpointException.Reason.NO_KEY
					? Cause.NO_KEY : Cause.ENDPOINT, e.getMessage());
			}
			if (LOG.isDebugEnabled()) {
				LOG.debug("Answer of the model endpoint (step {}): {}", step, Json.stringify(response));
			}

			List<Object> choices = Json.asList(Json.get(response, "choices"));
			if (choices == null || choices.isEmpty()) {
				return failure(Cause.NO_ANSWER, "unexpected response format from the model endpoint");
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
					messages.add(Json.stringify(toolMessage(callId, callTool(Json.get(call, "function"), sources))));
				}
				continue;
			}
			if ("tool_calls".equals(finishReason)) {
				return failure(Cause.NO_ANSWER, "tool_calls array is empty");
			}

			// The model can stop early, for example "length" (no tokens left) or "content_filter".
			boolean stoppedEarly = finishReason != null && !"stop".equals(finishReason);
			String content = Json.getString(message, "content");
			if (content == null || content.trim().isEmpty()) {
				return failure(Cause.NO_ANSWER, stoppedEarly
					? "the model stopped (finish_reason=" + finishReason + ") with no answer"
					: "the model gave an answer with no text");
			}
			// Only the words of the model go into the conversation, without the note and the footer. The
			// next request must not show the model a text of this application as its own.
			messages.add(Json.stringify(assistantMessage(content)));
			if (stoppedEarly) {
				// Keep the partial text and say why it ended.
				LOG.warn("Model stopped early: finish_reason={}", finishReason);
				content += "\n\n(The model stopped early: finish_reason=" + finishReason + ")";
			}
			return answerWithReferences(content, sources);
		}

		return failure(Cause.STEP_LIMIT, "maximum steps (" + MAX_STEPS + ") reached without a final answer");
	}

	/** Log the failure. ModelEndpoint logs its own failures. */
	private static TurnResult failure(Cause cause, String text) {
		LOG.warn("Turn failed: {}", text);
		return TurnResult.failure(cause, text);
	}

	/**
	 * Call the tool and add its sources to {@code sources}. Returns the text for the model. This
	 * is also the text of a failed call, of an unknown tool or of arguments that are not valid, so that
	 * the model can try again.
	 */
	private String callTool(Object function, Set<String> sources) {
		String toolName = Json.getString(function, "name");
		Map<String, Object> args = argumentsObject(function);
		if (args == null) {
			Object sent = Json.get(function, "arguments");
			String text = sent instanceof String ? (String) sent : Json.stringify(sent);
			LOG.warn("Tool {} did not run: its arguments are not a JSON object", Json.stringify(toolName));
			return "Error: the arguments are not a valid JSON object, so the tool '" + toolName + "' did not run. "
				+ "The arguments start with: " + text.substring(0, Math.min(text.length(), MAX_SHOWN_ARGUMENT_CHARS));
		}
		try {
			// Scalars become their text. A nested value becomes JSON, for a tool that wants structured input.
			ToolResult result = registry.callTool(toolName, Json.toStringMap(args));
			sources.addAll(result.getSources());
			return result.getText();
		} catch (UnknownToolException e) {
			return "Error: unknown tool '" + toolName + "'";
		}
	}

	/**
	 * The result with a References footer after the answer. The footer lists the sources of the tool
	 * results, or "none" when the answer used no documents. It never goes into the conversation.
	 */
	private static TurnResult answerWithReferences(String answer, Set<String> sources) {
		StringBuilder sb = new StringBuilder(answer);
		sb.append("\n\n---\n**References:** ");
		if (sources.isEmpty()) {
			sb.append("none");
		} else {
			sb.append("\n");
			for (String source : sources) {
				sb.append("- ").append(source).append("\n");
			}
		}
		return TurnResult.answer(sb.toString(), sources);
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
	 * The arguments of a tool call, or null if they are not a JSON object. Models send two forms:
	 * {@code "arguments":"{...}"} (a JSON string, the OpenAI standard) and {@code "arguments":{...}} (a JSON
	 * object, which several OpenRouter models produce). No text and {@code null} mean "no arguments".
	 */
	private static Map<String, Object> argumentsObject(Object function) {
		Object args = Json.get(function, "arguments");
		if (args instanceof String) {
			String text = ((String) args).trim();
			try {
				args = text.isEmpty() ? null : Json.parse(text);
			} catch (Json.JsonException e) {
				return null;
			}
		}
		return args == null ? new LinkedHashMap<String, Object>() : Json.asObject(args);
	}

	/**
	 * Build the assistant message that echoes every tool call the model requested.
	 * Arguments are re-serialized to a JSON string, the format the OpenAI/OpenRouter
	 * protocol expects on the assistant turn. Arguments that are not valid become "{}": an
	 * endpoint can parse them and refuse the request. The tool message has the start of the original.
	 */
	private String buildAssistantToolCallsMessage(List<Object> toolCalls) {
		List<Object> normalized = new ArrayList<Object>();
		for (Object call : toolCalls) {
			Map<String, Object> args = argumentsObject(Json.get(call, "function"));
			Map<String, Object> function = new LinkedHashMap<String, Object>();
			function.put("name", Json.getString(call, "name") != null
				? Json.getString(call, "name")
				: Json.getString(Json.get(call, "function"), "name"));
			function.put("arguments", args == null ? "{}" : Json.stringify(args));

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
