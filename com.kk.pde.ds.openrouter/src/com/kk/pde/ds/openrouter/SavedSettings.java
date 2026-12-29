package com.kk.pde.ds.openrouter;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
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
	public static SavedSettings read(File file) {
		try {
			return readOrFail(file);
		} catch (IOException e) {
			LOG.warn("{}", e.getMessage());
			return NONE;
		}
	}

	/**
	 * The settings in the file, for a caller that must know the difference between no settings and a file that
	 * is not readable. All values are empty if there is no file.
	 */
	public static synchronized SavedSettings readOrFail(File file) throws IOException {
		Properties properties = load(file);
		return new SavedSettings(properties.getProperty(KEY_API_KEY), properties.getProperty(KEY_MODEL),
			properties.getProperty(KEY_BASE_URL));
	}

	/**
	 * Write the settings to the file, as plain text. Other entries of the file stay. Thus a file that is not
	 * readable is a failure. After a failure, the file is the same as before.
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
		try {
			replace(file, properties);
		} catch (IOException e) {
			throw new IOException("Cannot write the settings file " + file.getAbsolutePath() + ": " + e, e);
		}
	}

	/** Write a new file next to the old one, and then put it in its place. So the old file is never incomplete. */
	private static void replace(File file, Properties properties) throws IOException {
		Path path = file.toPath();
		if (file.exists()) {
			if (!file.canWrite()) {
				throw new AccessDeniedException(path.toString(), null, "the file is read-only");
			}
			path = path.toRealPath(); // a symbolic link stays, and its target gets the settings
		} else if (path.getParent() != null) {
			Files.createDirectories(path.getParent());
		}
		Path newFile = path.resolveSibling(path.getFileName() + ".tmp");
		Files.deleteIfExists(newFile); // the product can stop during a write
		try {
			createWithPermissionsOf(path, newFile);
			try (OutputStream out = Files.newOutputStream(newFile)) {
				properties.store(out, "OSGi Chatbot Settings");
			}
			try {
				Files.move(newFile, path, StandardCopyOption.ATOMIC_MOVE);
			} catch (AtomicMoveNotSupportedException e) {
				Files.move(newFile, path, StandardCopyOption.REPLACE_EXISTING);
			}
		} finally {
			Files.deleteIfExists(newFile);
		}
	}

	/**
	 * Make the empty new file. It can get the API key, so it must not have more permissions than the old file.
	 * If there is no old file, it has the permissions of a temporary file: on macOS, only the owner can read it.
	 */
	private static void createWithPermissionsOf(Path oldFile, Path newFile) throws IOException {
		FileStore store = Files.getFileStore(newFile.toAbsolutePath().getParent());
		if (store.supportsFileAttributeView(PosixFileAttributeView.class)) {
			Files.createFile(newFile, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
			if (Files.exists(oldFile)) {
				Files.setPosixFilePermissions(newFile, Files.getPosixFilePermissions(oldFile));
			}
		} else {
			Files.createFile(newFile);
			if (Files.exists(oldFile) && store.supportsFileAttributeView(AclFileAttributeView.class)) {
				Files.getFileAttributeView(newFile, AclFileAttributeView.class)
					.setAcl(Files.getFileAttributeView(oldFile, AclFileAttributeView.class).getAcl());
			}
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
