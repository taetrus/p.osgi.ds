package com.kk.pde.ds.chatbot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

import javax.swing.SwingWorker;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.kk.pde.ds.mcp.api.Json;
import com.kk.pde.ds.openrouter.ModelEndpoint;
import com.kk.pde.ds.openrouter.ModelEndpointException;

/**
 * Gets the list of the models that support tools from the model endpoint. The connection test of the
 * chat is the same request.
 */
public final class ModelFetcher {

	private static final Logger LOG = LoggerFactory.getLogger(ModelFetcher.class);

	private static final String NO_MODELS = "Connected, but the model endpoint has no models that support tools.";

	private ModelFetcher() {
	}

	/** The models, or the reason why there are none. */
	public static final class Result {

		private final List<String> models;
		private final String failure;

		private Result(List<String> models, String failure) {
			this.models = Collections.unmodifiableList(models);
			this.failure = failure;
		}

		/** The model IDs in alphabetical sequence. Empty after a failure. */
		public List<String> getModels() {
			return models;
		}

		/** Why there are no models, as a text for the user. It is "" if there are models. */
		public String getFailure() {
			return failure;
		}
	}

	/**
	 * Do {@link #fetchModels} on a background thread, and then give the result to the window on the event
	 * dispatch thread.
	 */
	static void fetchModelsAsync(final ModelEndpoint endpoint, final Consumer<Result> window) {
		new SwingWorker<Result, Void>() {
			@Override
			protected Result doInBackground() {
				return fetchModels(endpoint);
			}

			@Override
			protected void done() {
				Result result;
				try {
					result = get();
				} catch (Exception e) { // a fault in the code: fetchModels() makes a result from each failed request
					LOG.error("Cannot fetch the models", e);
					result = new Result(Collections.<String>emptyList(), "Connection failed: " + e);
				}
				window.accept(result);
			}
		}.execute();
	}

	/**
	 * Get the models that support tools. A model with no {@code supported_parameters} field also goes into
	 * the list: LM Studio, for example, does not give the field. This call waits for the answer, so do not
	 * use it on the event dispatch thread.
	 */
	public static Result fetchModels(ModelEndpoint endpoint) {
		Object answer;
		try {
			answer = endpoint.getModelList();
		} catch (ModelEndpointException e) {
			return new Result(Collections.<String>emptyList(), "Connection failed: " + e.getMessage());
		}

		List<String> models = new ArrayList<String>();
		List<Object> data = Json.asList(Json.get(answer, "data"));
		if (data != null) {
			for (Object element : data) {
				String id = Json.getString(element, "id");
				List<Object> parameters = Json.asList(Json.get(element, "supported_parameters"));
				boolean supportsTools = parameters == null || parameters.contains("tools");
				if (id != null && !id.isEmpty() && supportsTools) {
					models.add(id);
				}
			}
		}
		Collections.sort(models);
		LOG.info("{} models of {} support tools", models.size(), endpoint.getBaseUrl());
		return new Result(models, models.isEmpty() ? NO_MODELS : "");
	}
}
