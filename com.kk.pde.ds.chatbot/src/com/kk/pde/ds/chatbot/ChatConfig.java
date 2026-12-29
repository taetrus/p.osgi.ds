package com.kk.pde.ds.chatbot;

import java.io.File;
import java.io.IOException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.kk.pde.ds.openrouter.ModelEndpoint;
import com.kk.pde.ds.openrouter.SavedSettings;

/**
 * The settings of the chat window: the values that the user can edit and save.
 *
 * <p>On first use, if no config file exists, one is created with empty values.
 * {@link SavedSettings} knows the file, {@code settings/chatbot.properties} relative to the
 * working directory (the product root). {@link ModelEndpoint} knows the source of a value that
 * the user did not save: {@code -D} property, environment variable, default.
 */
public final class ChatConfig {

	private static final Logger LOG = LoggerFactory.getLogger(ChatConfig.class);

	private final File configFile;

	/** The values of the window. They reach the file with {@link #save()}. */
	private volatile SavedSettings saved;

	public ChatConfig() {
		this(SavedSettings.FILE);
	}

	/** Use a specific settings file. Package-private so tests can use a temporary file. */
	ChatConfig(File configFile) {
		this.configFile = configFile;
		saved = SavedSettings.read(configFile);
		if (configFile.exists()) {
			LOG.info("Loaded config from {}", configFile.getAbsolutePath());
		} else {
			// Make the file so that the user can find and edit it. The values are empty and not the
			// defaults: a saved default would hide a later -D or environment value.
			LOG.info("No config file found at {}, creating with empty (fall-through) values",
				configFile.getAbsolutePath());
			save();
		}
	}

	/**
	 * Persist current settings to disk on a background thread.
	 * Safe to call from the EDT — file I/O is offloaded so the
	 * event dispatch thread is never blocked by disk writes.
	 */
	public void saveAsync() {
		new Thread(new Runnable() {
			@Override
			public void run() {
				save();
			}
		}, "ChatConfig-save").start();
	}

	/** Persist current settings to disk (blocks the calling thread). */
	public void save() {
		try {
			saved.write(configFile);
			LOG.info("Saved config to {}", configFile.getAbsolutePath());
		} catch (IOException e) {
			LOG.error("Failed to save config: {}", e.getMessage());
		}
	}

	/** The model endpoint with the values of the window. Make a new one for each message. */
	public ModelEndpoint getEndpoint() {
		return new ModelEndpoint(saved);
	}

	/** The model endpoint that the user gets if nothing is saved. */
	private static ModelEndpoint fallback() {
		return new ModelEndpoint(SavedSettings.NONE);
	}

	// Each setting has three views:
	//   saved    - the value of the window only ("" when not set). The Settings dialog
	//              shows and edits only this value.
	//   fallback - the value used when the saved value is empty (-D, env var, default).
	//   effective (getApiKey/getModel/getBaseUrl) - saved if set, else fallback.
	// The dialog must never copy a fallback into the file: a saved value has priority on
	// every later start, so it would hide a later -D change, and a key from the
	// environment would land in a plaintext file.

	/** The effective API key, or "" if there is none. Only {@link ModelFetcher} needs it: a chat uses {@link #getEndpoint()}. */
	public String getApiKey() {
		String saved = getSavedApiKey();
		return saved.isEmpty() ? getFallbackApiKey() : saved;
	}

	/** The saved API key, or "" when there is none. */
	public String getSavedApiKey() {
		return saved.getApiKey();
	}

	/** The API key from {@code -Dopenrouter.api.key}, else {@code OPENROUTER_API_KEY}, else "". */
	public String getFallbackApiKey() {
		String val = System.getProperty("openrouter.api.key", "");
		if (!val.isEmpty()) return val;

		String envKey = System.getenv("OPENROUTER_API_KEY");
		return envKey != null ? envKey : "";
	}

	/** Where the fallback API key comes from, for display. Never contains the key. */
	public String getFallbackApiKeySource() {
		return fallback().getApiKeySource();
	}

	public void setApiKey(String apiKey) {
		saved = new SavedSettings(apiKey, saved.getModel(), saved.getBaseUrl());
	}

	/** The effective model ID. */
	public String getModel() {
		return getEndpoint().getModel();
	}

	/** The saved model, or "" when there is none. */
	public String getSavedModel() {
		return saved.getModel();
	}

	/** The model that the chat uses when no model is saved. */
	public String getFallbackModel() {
		return fallback().getModel();
	}

	public void setModel(String model) {
		saved = new SavedSettings(saved.getApiKey(), model, saved.getBaseUrl());
	}

	/** The effective base URL. */
	public String getBaseUrl() {
		return getEndpoint().getBaseUrl();
	}

	/** The saved base URL, or "" when there is none. */
	public String getSavedBaseUrl() {
		return saved.getBaseUrl();
	}

	/** The base URL that the chat uses when no base URL is saved. */
	public String getFallbackBaseUrl() {
		return fallback().getBaseUrl();
	}

	public void setBaseUrl(String baseUrl) {
		saved = new SavedSettings(saved.getApiKey(), saved.getModel(), baseUrl);
	}
}
