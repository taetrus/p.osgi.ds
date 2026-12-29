package com.kk.pde.ds.mcp.llm;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.kk.pde.ds.mcp.api.Json;
import com.kk.pde.ds.openrouter.ModelEndpoint;

/**
 * The messages that the model gets, in sequence. {@link OpenRouterAgent#newConversation()} makes one.
 *
 * <p>Only a turn with an answer changes the conversation. After a failure, or after an exception or an
 * {@link Error}, it has the same messages as before the turn. This includes the messages of the tools.</p>
 *
 * <p>The conversation has only one turn at a time. During a turn, {@link #send} and {@link #clear} throw an
 * {@link IllegalStateException}. All threads can use one instance.</p>
 */
public final class Conversation {

	private final OpenRouterAgent agent;

	/** The messages of the turns with an answer, each as JSON. A turn works on a copy of this list. */
	private List<String> messages = new ArrayList<String>();
	private boolean turnRuns;

	Conversation(OpenRouterAgent agent) {
		this.agent = agent;
	}

	/**
	 * Run one turn: send the message, run the tools that the model calls, and wait for the answer or the
	 * failure. It can take minutes, so do not call it on the event dispatch thread.
	 *
	 * @param userMessage   the text of the user, not empty
	 * @param modelOverride the model for this turn, or null/empty for the model of the endpoint
	 * @param endpoint      where the requests go. All steps of the turn use it, also if the user saves
	 *                      other settings during the turn
	 */
	public TurnResult send(String userMessage, String modelOverride, ModelEndpoint endpoint) {
		if (userMessage == null || userMessage.trim().isEmpty()) {
			throw new IllegalArgumentException("The message is empty");
		}
		List<String> before = startTurn();
		List<String> after = before;
		try {
			List<String> copy = new ArrayList<String>(before);
			copy.add(userMessage(userMessage));
			TurnResult result = agent.runTurn(copy, modelOverride, endpoint);
			if (!result.isFailure()) {
				after = copy;
			}
			return result;
		} finally {
			endTurn(after);
		}
	}

	/** Remove all messages. */
	public synchronized void clear() {
		refuseDuringATurn();
		messages = new ArrayList<String>();
	}

	private synchronized List<String> startTurn() {
		refuseDuringATurn();
		turnRuns = true;
		return messages;
	}

	private synchronized void endTurn(List<String> newMessages) {
		messages = newMessages;
		turnRuns = false;
	}

	private void refuseDuringATurn() {
		if (turnRuns) {
			throw new IllegalStateException("A turn of this conversation runs. Wait for its result");
		}
	}

	private static String userMessage(String content) {
		Map<String, Object> message = new LinkedHashMap<String, Object>();
		message.put("role", "user");
		message.put("content", content);
		return Json.stringify(message);
	}
}
