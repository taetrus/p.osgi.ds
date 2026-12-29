package com.kk.pde.ds.chatbot;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.kk.pde.ds.mcp.llm.Conversation;
import com.kk.pde.ds.mcp.llm.OpenRouterAgent;
import com.kk.pde.ds.mcp.llm.TurnResult;
import com.kk.pde.ds.openrouter.ModelEndpoint;

/**
 * DS component of the chat window. It has the one {@link Conversation} of the window and its settings
 * ({@link ChatConfig}).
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
		start(new ChatConfig());
	}

	/** Start with these settings. Package-private so that a test can use a temporary file. */
	void start(ChatConfig config) {
		this.config = config;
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

		String sessionModel;
		ModelEndpoint endpoint;
		synchronized (config) { // a save between the two calls would give a mix of two settings
			sessionModel = config.getSessionModel();
			endpoint = config.getEndpoint();
		}
		TurnResult result = conversation.send(userMessage, sessionModel, endpoint);

		LOG.info("Chat {}: {}", result.isFailure() ? "failure" : "answer", result.getText());
		return result;
	}

	/** Remove all messages of the conversation. Not possible during a turn. */
	public void clearConversation() {
		conversation.clear();
		LOG.info("Conversation cleared");
	}

	/**
	 * Fetch available models from the configured API endpoint.
	 * Runs synchronously — caller should invoke from a background thread.
	 */
	public ModelFetcher.Result fetchModels() {
		return ModelFetcher.fetchModels(config.getEndpoint());
	}
}
