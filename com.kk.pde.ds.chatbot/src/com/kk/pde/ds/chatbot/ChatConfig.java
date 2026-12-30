package com.kk.pde.ds.chatbot;

import java.io.File;
import java.io.IOException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.kk.pde.ds.openrouter.ModelEndpoint;
import com.kk.pde.ds.openrouter.SavedSettings;

/**
 * The settings of the chat window: the session model and the saved settings.
 *
 * <p>The <em>session model</em> is the model that the user selected in the list, for this run only. It never
 * goes into the file. The <em>saved settings</em> are the values in the file,
 * {@code settings/chatbot.properties} relative to the working directory (the product root).
 * {@link SavedSettings} knows the file. {@link ModelEndpoint} knows the source of a value that the user did
 * not save: {@code -D} property, environment variable, default.</p>
 *
 * <p>{@link #save} applies and stores an edit in one operation. All threads can use one instance.</p>
 */
public final class ChatConfig {

	private static final Logger LOG = LoggerFactory.getLogger(ChatConfig.class);

	private final File configFile;

	/** The values of the file at the last read or write that had no failure. */
	private SavedSettings saved;

	/** The session model, or "" if the user selected none. */
	private String sessionModel = "";

	public ChatConfig() {
		this(SavedSettings.FILE);
	}

	/** Use a specific settings file. Package-private so tests can use a temporary file. */
	ChatConfig(File configFile) {
		this.configFile = configFile.getAbsoluteFile();
		saved = SavedSettings.read(this.configFile);
		if (this.configFile.exists()) {
			LOG.info("Loaded config from {}", this.configFile);
		} else {
			// Make the file so that the user can find and edit it. The values are empty and not the
			// defaults: a saved default would hide a later -D or environment value.
			LOG.info("No config file found at {}, creating with empty (fall-through) values", this.configFile);
			try {
				saved.write(this.configFile);
			} catch (IOException e) {
				LOG.warn("Cannot make the settings file: {}", e.getMessage());
			}
		}
	}

	/** Use this model until the window closes or until a save. It does not go into the file. */
	public synchronized void setSessionModel(String model) {
		sessionModel = model;
	}

	/**
	 * Read the file again, because the user can also edit it by hand. The values apply immediately. The Settings
	 * dialog shows only these values, and no fallback.
	 *
	 * @throws IOException if the file is not readable, for example after an incorrect edit. Then nothing changed.
	 *                     The message is a text for the user
	 */
	public synchronized SavedSettings readSaved() throws IOException {
		try {
			saved = SavedSettings.readOrFail(configFile);
		} catch (IOException e) {
			LOG.warn("Cannot read config: {}", e.getMessage());
			throw new IOException("The earlier settings stay in use: " + e.getMessage(), e);
		}
		return saved;
	}

	/** The saved settings in use, from the last read or write that had no failure. */
	public synchronized SavedSettings getSaved() {
		return saved;
	}

	/**
	 * Apply and store the settings. The saved model replaces the session model, also if it is empty: then the
	 * fallback applies.
	 *
	 * @throws IOException if the file cannot be written. Then nothing changed. The message is a text for the user
	 */
	public synchronized void save(SavedSettings edit) throws IOException {
		try {
			edit.write(configFile);
		} catch (IOException e) {
			LOG.warn("Cannot save config: {}", e.getMessage());
			throw new IOException("Not saved, and the earlier settings stay in use: " + e.getMessage(), e);
		}
		saved = edit;
		sessionModel = "";
		LOG.info("Saved config to {}", configFile);
	}

	/** Apply and store this model, and keep the other settings of the file. */
	public synchronized void saveModel(String model) throws IOException {
		SavedSettings now = SavedSettings.read(configFile);
		save(new SavedSettings(now.getApiKey(), model, now.getBaseUrl()));
	}

	/** The model that the user selected in the list, or "" if there is none. */
	public synchronized String getSessionModel() {
		return sessionModel;
	}

	/**
	 * The model endpoint with the saved settings of this moment. Make a new one for each turn. It does not have
	 * the session model, so give {@link #getSessionModel()} to the turn too.
	 */
	public synchronized ModelEndpoint getEndpoint() {
		return new ModelEndpoint(saved);
	}

	/** The model that the next turn uses. */
	public synchronized String getModel() {
		return sessionModel.isEmpty() ? getEndpoint().getModel() : sessionModel;
	}

	/** The base URL that the next turn uses. */
	public String getBaseUrl() {
		return getEndpoint().getBaseUrl();
	}

	// The fallback of a setting is the value that applies when nothing is saved. The dialog shows it next to
	// the field, and never in the field: Save would then copy it into the file. A saved value has priority on
	// each later start, so it would hide a later -D change, and a key from the environment would be in a
	// plaintext file.

	private static ModelEndpoint fallback() {
		return new ModelEndpoint(SavedSettings.NONE);
	}

	/** Where the fallback API key comes from, for display. Never contains the key. */
	public String getFallbackApiKeySource() {
		return fallback().getApiKeySource();
	}

	/** The model that the chat uses when no model is saved. */
	public String getFallbackModel() {
		return fallback().getModel();
	}

	/** The base URL that the chat uses when no base URL is saved. */
	public String getFallbackBaseUrl() {
		return fallback().getBaseUrl();
	}
}
