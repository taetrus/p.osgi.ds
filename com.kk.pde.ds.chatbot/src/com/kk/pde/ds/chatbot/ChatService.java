package com.kk.pde.ds.chatbot;

import java.util.List;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.kk.pde.ds.mcp.llm.Conversation;
import com.kk.pde.ds.mcp.llm.OpenRouterAgent;
import com.kk.pde.ds.mcp.llm.TurnResult;

/**
 * DS component of the chat window. It has the one {@link Conversation} of the window and its settings.
 * {@link ChatConfig} has the settings.
 *
 * Registered as a service so other bundles (e.g. App) can inject it.
 */
@Component(service = ChatService.class)
public class ChatService {

	private static final Logger LOG = LoggerFactory.getLogger(ChatService.class);

	private OpenRouterAgent agent;
	private Conversation conversation;
	private ChatConfig config;

	@Activate
	public void activate() {
		config = new ChatConfig();
		conversation = agent.newConversation();
		LOG.info("ChatService activated (config loaded)");
	}

	@Reference
	public void setAgent(OpenRouterAgent agent) {
		this.agent = agent;
		LOG.info("ChatService: OpenRouterAgent injected");
	}

	/** Get the configuration object. */
	public ChatConfig getConfig() {
		return config;
	}

	/**
	 * Run one turn of the conversation, and wait for its result. Do not call it on the event dispatch thread.
	 *
	 * @param userMessage the text of the user, not empty
	 * @return the answer of the model, or a failure. After a failure, the message is not in the conversation
	 */
	public TurnResult send(String userMessage) {
		LOG.info("Sending chat message: {}", userMessage);

		// The endpoint has the session model. /llm/chat uses the same agent, but it reads the settings
		// file, so a session model does not change its requests.
		TurnResult result = conversation.send(userMessage, null, config.getEndpoint());

		LOG.info("Chat {}: {}", result.isFailure() ? "failure" : "answer", result.getText());
		return result;
	}

	/** Remove all messages of the conversation. Not possible during a turn. */
	public void clearConversation() {
		conversation.clear();
		LOG.info("Conversation cleared");
	}

	/** Get the API base URL. */
	public String getBaseUrl() {
		return config.getBaseUrl();
	}

	/**
	 * Fetch available models from the configured API endpoint.
	 * Runs synchronously — caller should invoke from a background thread.
	 */
	public ModelFetcher.Result fetchModels() {
		return ModelFetcher.fetchModels(config.getEndpoint());
	}
}
