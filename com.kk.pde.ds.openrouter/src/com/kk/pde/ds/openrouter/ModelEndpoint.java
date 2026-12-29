package com.kk.pde.ds.openrouter;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.kk.pde.ds.mcp.api.Json;
import com.kk.pde.ds.openrouter.ModelEndpointException.Reason;

/**
 * The server that answers the chat, embedding and model list requests: OpenRouter, or a local server
 * with the same HTTP interface, for example LM Studio. This class owns the settings, the HTTP exchange
 * and the failures. A caller knows only the JSON of its own request and answer.
 *
 * <p>Each setting comes from the first source that has it:</p>
 *
 * <table border="1">
 * <caption>Sources of the settings</caption>
 * <tr><th>Setting</th><th>Saved setting</th><th>System property</th><th>Environment variable</th><th>Default</th></tr>
 * <tr><td>API key</td><td>{@code api.key}</td><td>{@code openrouter.api.key}</td><td>{@code OPENROUTER_API_KEY}</td><td>none</td></tr>
 * <tr><td>Model of the chat</td><td>{@code model}</td><td>{@code openrouter.model}</td><td>{@code OPENROUTER_MODEL}</td><td>{@link #DEFAULT_MODEL}</td></tr>
 * <tr><td>Base URL</td><td>{@code base.url}</td><td>{@code openrouter.base.url}</td><td>{@code OPENROUTER_BASE_URL}</td><td>OpenRouter</td></tr>
 * </table>
 *
 * <p>An instance does not change: it has the settings of the moment when you made it. Make a new one for
 * each turn or request, with {@code new ModelEndpoint(SavedSettings.read(SavedSettings.FILE))}. Then a
 * setting that the user saves applies immediately. Two threads can use one instance.</p>
 *
 * <p>The API key does not leave this class, except in the {@code Authorization} header.</p>
 */
public final class ModelEndpoint {

	/** The model of the chat if no source has one. This is the only place in the code that names it. */
	public static final String DEFAULT_MODEL = "z-ai/glm-5.3:free";

	private static final Logger LOG = LoggerFactory.getLogger(ModelEndpoint.class);

	private static final String OPENROUTER_URL = "https://openrouter.ai/api/v1";
	private static final int CONNECT_TIMEOUT_MILLIS = 10000;
	private static final int GET_TIMEOUT_MILLIS = 30000;
	private static final int POST_TIMEOUT_MILLIS = 60000;

	/** A proxy can answer with a full HTML page. The start of it is sufficient as a cause. */
	private static final int MAX_ERROR_CHARS = 1000;
	private static final int MIN_KEY_CHARS = 8;

	private final String apiKey;
	private final String apiKeySource;
	private final String model;
	private final String baseUrl;

	/** OpenRouter needs an API key and has {@code /key}. All other endpoints are different. */
	private final boolean isOpenRouter;

	/**
	 * @param saved the settings of the file, or the values of the fields that the user can save. An empty
	 *              value uses the next source.
	 */
	public ModelEndpoint(SavedSettings saved) {
		this(saved, System.getenv());
	}

	/** For the tests: Java cannot set an environment variable of its own process. */
	ModelEndpoint(SavedSettings saved, Map<String, String> environment) {
		this(saved, environment, OPENROUTER_URL);
	}

	/** For the tests: with a local server at the address of OpenRouter, no request leaves the computer. */
	ModelEndpoint(SavedSettings saved, Map<String, String> environment, String openRouterUrl) {
		Setting key = firstValue(saved.getApiKey(), "openrouter.api.key", "OPENROUTER_API_KEY", environment, "");
		apiKey = key.value;
		apiKeySource = key.source;
		model = firstValue(saved.getModel(), "openrouter.model", "OPENROUTER_MODEL", environment, DEFAULT_MODEL).value;
		baseUrl = firstValue(saved.getBaseUrl(), "openrouter.base.url", "OPENROUTER_BASE_URL", environment,
			openRouterUrl).value.replaceAll("/+$", "");
		isOpenRouter = baseUrl.equals(openRouterUrl);
	}

	/** A value without the space around it, and the name of its source. */
	private static final class Setting {
		final String value;
		final String source;

		Setting(String value, String source) {
			this.value = value == null ? "" : value.trim();
			this.source = source;
		}
	}

	/** The first value that is not empty. The default has the source "". */
	private static Setting firstValue(String saved, String property, String variable,
			Map<String, String> environment, String defaultValue) {
		Setting[] settings = {
			new Setting(saved, "saved setting"),
			new Setting(System.getProperty(property), "-D" + property),
			new Setting(environment.get(variable), variable),
		};
		for (Setting setting : settings) {
			if (!setting.value.isEmpty()) {
				return setting;
			}
		}
		return new Setting(defaultValue, "");
	}

	/** The model of the chat. A model that the caller has for this request or session has priority over it. */
	public String getModel() {
		return model;
	}

	/** The base URL, without a slash at the end. */
	public String getBaseUrl() {
		return baseUrl;
	}

	/**
	 * Where the API key comes from, for display: "saved setting", "-Dopenrouter.api.key",
	 * "OPENROUTER_API_KEY", or "" if there is no key.
	 */
	public String getApiKeySource() {
		return apiKeySource;
	}

	/**
	 * Send a request with a JSON body.
	 *
	 * @param path  the path after the base URL, for example {@code /chat/completions}
	 * @param title the name of the application for the {@code X-Title} header. OpenRouter shows it.
	 * @return the JSON of the answer, as {@link Json#parse} gives it
	 */
	public Object post(String path, String title, String json) throws ModelEndpointException {
		return send("POST", path, title, json);
	}

	/**
	 * Get the JSON of the model list. The connection test of the chat is the same request, so an incorrect
	 * API key must be a failure. OpenRouter gives the list for each key, but it refuses an incorrect key at
	 * {@code /key}. The other endpoints do not have this path.
	 */
	public Object getModelList() throws ModelEndpointException {
		if (isOpenRouter) {
			send("GET", "/key", null, null);
		}
		return send("GET", "/models", null, null);
	}

	private Object send(String method, String path, String title, String json) throws ModelEndpointException {
		if (apiKey.isEmpty() && isOpenRouter) {
			throw failure(Reason.NO_KEY, 0,
				"no API key. Set OPENROUTER_API_KEY or -Dopenrouter.api.key, or save a key in the Settings dialog");
		}
		int status;
		String text;
		HttpURLConnection conn = null;
		try {
			conn = (HttpURLConnection) new URL(baseUrl + path).openConnection();
			conn.setRequestMethod(method);
			conn.setConnectTimeout(CONNECT_TIMEOUT_MILLIS);
			if (!apiKey.isEmpty()) {
				conn.setRequestProperty("Authorization", "Bearer " + apiKey);
			}
			if (json == null) {
				conn.setRequestProperty("Accept", "application/json");
				conn.setReadTimeout(GET_TIMEOUT_MILLIS);
			} else {
				conn.setRequestProperty("Content-Type", "application/json");
				conn.setRequestProperty("HTTP-Referer", "http://localhost:8080");
				conn.setRequestProperty("X-Title", title);
				conn.setReadTimeout(POST_TIMEOUT_MILLIS);
				conn.setDoOutput(true);
				try (OutputStream out = conn.getOutputStream()) {
					out.write(json.getBytes("UTF-8"));
				}
			}
			status = conn.getResponseCode();
			if (status < 0) { // the JDK gives no exception for an answer that is not HTTP
				throw failure(Reason.NO_CONNECTION, 0, "no answer from the model endpoint (the server does not use HTTP)");
			}
			text = isSuccess(status) ? read(conn.getInputStream()) : readError(conn.getErrorStream());
		} catch (IOException e) {
			throw failure(Reason.NO_CONNECTION, 0, "no answer from the model endpoint (" + e + ")");
		} catch (RuntimeException e) {
			// The JDK refused the key or the address. Do not show, log or keep its text: it can contain the key.
			throw failure(Reason.NO_CONNECTION, 0, "the request is not possible. Examine the API key and the base URL");
		} finally {
			if (conn != null) {
				conn.disconnect();
			}
		}
		return parse(status, text);
	}

	private static boolean isSuccess(int status) {
		return status >= 200 && status < 300;
	}

	/** The JSON of the answer. A failure if the status, the text or an {@code error} field shows an error. */
	private Object parse(int status, String text) throws ModelEndpointException {
		Object answer = null;
		boolean isJson = true;
		try {
			answer = Json.parse(text);
		} catch (Json.JsonException e) {
			isJson = false;
		}
		String error = errorText(answer);
		if (isSuccess(status) && isJson && error == null) {
			return answer;
		}
		String cause = "the model endpoint gave HTTP " + status;
		if (text.trim().isEmpty()) {
			cause += " with no text";
		} else {
			cause += (!isSuccess(status) ? "" : isJson ? " with an error" : " with no JSON")
				+ ": " + shorten(hideKey(error != null ? error : text));
		}
		throw failure(Reason.HTTP_STATUS, status, cause);
	}

	/**
	 * The text of the {@code error} field, or null if there is none. All endpoints with this HTTP interface use
	 * the field. "Provider returned error" alone does not say why, so the text of the provider follows it.
	 */
	private static String errorText(Object answer) {
		Object error = Json.get(answer, "error");
		if (error == null || error instanceof String) {
			return (String) error;
		}
		String message = Json.getString(error, "message");
		String detail = Json.getString(Json.get(error, "metadata"), "raw");
		return (message != null ? message : Json.stringify(error))
			+ (detail != null && !detail.isEmpty() ? " (" + detail + ")" : "");
	}

	/** Some servers repeat the key that they refuse. A shorter value is a false key for a local server. */
	private String hideKey(String text) {
		return apiKey.length() < MIN_KEY_CHARS ? text : text.replace(apiKey, "***");
	}

	/** The start of the text, on one line. */
	private static String shorten(String text) {
		String line = text.trim().replaceAll("\\s+", " ");
		return line.length() <= MAX_ERROR_CHARS ? line : line.substring(0, MAX_ERROR_CHARS) + " \u2026";
	}

	/** Each failure goes to the log here, so that a caller does not have to do it. */
	private static ModelEndpointException failure(Reason reason, int status, String message) {
		LOG.warn("Request failed: {}", message);
		return new ModelEndpointException(reason, status, message);
	}

	/** The body of an error status. If it is not readable, the status alone is the cause. */
	private static String readError(InputStream stream) {
		if (stream == null) {
			return ""; // that is how the JDK shows an error status with no body
		}
		try {
			return read(stream);
		} catch (IOException e) {
			return "";
		}
	}

	private static String read(InputStream stream) throws IOException {
		StringBuilder text = new StringBuilder();
		try (Reader reader = new InputStreamReader(stream, "UTF-8")) {
			char[] buffer = new char[4096];
			int n;
			while ((n = reader.read(buffer)) != -1) {
				text.append(buffer, 0, n);
			}
		}
		return text.toString();
	}
}
