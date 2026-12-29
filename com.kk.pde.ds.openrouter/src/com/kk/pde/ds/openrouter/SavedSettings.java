package com.kk.pde.ds.openrouter;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Properties;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The settings that the user saved in the chat: API key, model and base URL. An empty value means "not
 * saved", so {@link ModelEndpoint} uses the next source. An instance does not change. A read waits for a
 * write that runs in a different thread, so it never sees a part of the file.
 *
 * <p>The fields of a settings dialog are also such an object: {@code new ModelEndpoint(new
 * SavedSettings(key, model, url))} is the endpoint that the user would get after a save.</p>
 */
public final class SavedSettings {

	/** The settings file, relative to the working folder. The run scripts start Java in the product folder. */
	public static final File FILE = new File("settings", "chatbot.properties");

	/** Nothing saved. */
	public static final SavedSettings NONE = new SavedSettings("", "", "");

	private static final Logger LOG = LoggerFactory.getLogger(SavedSettings.class);

	private static final String KEY_API_KEY = "api.key";
	private static final String KEY_MODEL = "model";
	private static final String KEY_BASE_URL = "base.url";

	private final String apiKey;
	private final String model;
	private final String baseUrl;

	/** A null value is an empty value. The space around a value goes away. */
	public SavedSettings(String apiKey, String model, String baseUrl) {
		this.apiKey = clean(apiKey);
		this.model = clean(model);
		this.baseUrl = clean(baseUrl);
	}

	private static String clean(String value) {
		return value == null ? "" : value.trim();
	}

	/** The settings in the file. {@link #NONE} if there is no file, or if it is not readable. */
	public static synchronized SavedSettings read(File file) {
		Properties properties;
		try {
			properties = load(file);
		} catch (IOException e) {
			LOG.warn("{}", e.getMessage());
			return NONE;
		}
		return new SavedSettings(properties.getProperty(KEY_API_KEY), properties.getProperty(KEY_MODEL),
			properties.getProperty(KEY_BASE_URL));
	}

	/**
	 * Write the settings to the file, as plain text. Other entries of the file stay. Thus a file that is not
	 * readable is a failure, and it does not change.
	 */
	public void write(File file) throws IOException {
		synchronized (SavedSettings.class) {
			store(file);
		}
	}

	private void store(File file) throws IOException {
		Properties properties = load(file);
		properties.setProperty(KEY_API_KEY, apiKey);
		properties.setProperty(KEY_MODEL, model);
		properties.setProperty(KEY_BASE_URL, baseUrl);
		File folder = file.getParentFile();
		if (folder != null) {
			folder.mkdirs();
		}
		try (OutputStream out = new FileOutputStream(file)) {
			properties.store(out, "OSGi Chatbot Settings");
		}
	}

	/** The entries of the file. None if there is no file. */
	private static Properties load(File file) throws IOException {
		Properties properties = new Properties();
		if (file.exists()) {
			try (InputStream in = new FileInputStream(file)) {
				properties.load(in);
			} catch (IOException | IllegalArgumentException e) {
				// IllegalArgumentException: an incorrect Unicode escape, for example in a Windows path.
				throw new IOException("Cannot read the settings file " + file.getAbsolutePath() + ": " + e.getMessage(), e);
			}
		}
		return properties;
	}

	public String getApiKey() {
		return apiKey;
	}

	public String getModel() {
		return model;
	}

	public String getBaseUrl() {
		return baseUrl;
	}
}
