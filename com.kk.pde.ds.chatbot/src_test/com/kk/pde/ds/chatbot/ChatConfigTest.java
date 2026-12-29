package com.kk.pde.ds.chatbot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.kk.pde.ds.openrouter.ModelEndpoint;
import com.kk.pde.ds.openrouter.SavedSettings;

/**
 * Tests for {@link ChatConfig}: which value wins, and what a save writes.
 *
 * <h2>What this class teaches</h2>
 * <p>
 * A setting with several sources (a file, a {@code -D} system property, an environment
 * variable, a code default) needs two different views. The <em>effective</em> value is
 * what the chatbot uses. The <em>saved</em> value is what the file holds. A UI that edits
 * the file must show the saved value, not the effective value. Otherwise Save copies a
 * fallback into the file, and the file then hides every later change to {@code -D}.
 * </p>
 * <p>
 * That was a real bug: the Settings dialog showed the effective values, so Save wrote a
 * key from {@code OPENROUTER_API_KEY} into the plaintext settings file, and a model from
 * {@code -Dopenrouter.model} became permanent.
 * {@link #savingTheSavedViewKeepsLaterSystemPropertyChangesLive()} guards against it.
 * </p>
 * <p>
 * A second bug had the same root: one field held the model that the user picked in the list and also the
 * model of the file. Thus Save in the dialog wrote the pick. Two values need two fields.
 * {@link #aPickInTheListAndThenSaveInTheDialogDoesNotWriteThePickedModel()} guards against it.
 * </p>
 * <p>
 * The tests need no window. The Swing classes only show what {@link ChatConfig} has.
 * </p>
 * <p>
 * Each test uses a {@link TempDir} file through the package-private constructor, and
 * restores the system properties it sets. Java cannot set an environment variable of its own
 * process, so the tests use the {@code -D} property, which has priority over it. The order of
 * all sources is a rule of {@link ModelEndpoint}, and its own tests examine it.
 * </p>
 */
class ChatConfigTest {

	private static final String[] PROPS = {
		"openrouter.api.key", "openrouter.model", "openrouter.base.url"
	};

	@TempDir
	File tempDir;

	private final Properties savedSystemProps = new Properties();

	@BeforeEach
	void rememberSystemProperties() {
		for (String p : PROPS) {
			String v = System.getProperty(p);
			if (v != null) {
				savedSystemProps.setProperty(p, v);
			}
			System.clearProperty(p);
		}
	}

	@AfterEach
	void restoreSystemProperties() {
		for (String p : PROPS) {
			System.clearProperty(p);
			String v = savedSystemProps.getProperty(p);
			if (v != null) {
				System.setProperty(p, v);
			}
		}
	}

	private File settingsFile() {
		return new File(tempDir, "settings/chatbot.properties");
	}

	private void writeFile(String... lines) throws IOException {
		Files.createDirectories(settingsFile().getParentFile().toPath());
		Files.write(settingsFile().toPath(), Arrays.asList(lines), StandardCharsets.ISO_8859_1);
	}

	private Properties readFile() throws IOException {
		Properties onDisk = new Properties();
		try (FileInputStream in = new FileInputStream(settingsFile())) {
			onDisk.load(in);
		}
		return onDisk;
	}

	@Test
	void firstStartCreatesTheFileWithEmptyValues() throws IOException {
		new ChatConfig(settingsFile());

		Properties onDisk = readFile();
		assertEquals("", onDisk.getProperty("api.key"));
		assertEquals("", onDisk.getProperty("model"));
		assertEquals("", onDisk.getProperty("base.url"));
	}

	@Test
	void emptySavedValueFallsBackToSystemPropertyThenDefault() {
		ChatConfig config = new ChatConfig(settingsFile());
		assertEquals(ModelEndpoint.DEFAULT_MODEL, config.getModel());

		System.setProperty("openrouter.model", "vendor/from-system-property");
		assertEquals("vendor/from-system-property", config.getModel());
	}

	@Test
	void savedValueWinsOverSystemProperty() throws IOException {
		System.setProperty("openrouter.model", "vendor/from-system-property");
		ChatConfig config = new ChatConfig(settingsFile());
		config.save(new SavedSettings("", "vendor/saved", ""));

		assertEquals("vendor/saved", config.getModel());
		assertEquals("vendor/from-system-property", config.getFallbackModel());
	}

	@Test
	void savedViewNeverContainsAFallbackKey() throws IOException {
		System.setProperty("openrouter.api.key", "sk-from-system-property");
		ChatConfig config = new ChatConfig(settingsFile());

		assertEquals("-Dopenrouter.api.key", config.getEndpoint().getApiKeySource(), "the chat uses this key");
		assertEquals("", config.readSaved().getApiKey(), "the dialog shows this: it must stay empty");
	}

	@Test
	void fallbackSourceNamesTheSourceButNotTheKey() {
		System.setProperty("openrouter.api.key", "sk-secret");
		ChatConfig config = new ChatConfig(settingsFile());

		String source = config.getFallbackApiKeySource();
		assertEquals("-Dopenrouter.api.key", source);
		assertFalse(source.contains("sk-secret"));
	}

	/**
	 * The regression test for the Settings dialog bug. It does what the dialog's Save
	 * button does: it writes the fields back to the file. The fields show the saved view,
	 * so nothing from {@code -D} reaches the file, and a later {@code -D} change still wins.
	 */
	@Test
	void savingTheSavedViewKeepsLaterSystemPropertyChangesLive() throws IOException {
		System.setProperty("openrouter.api.key", "sk-first");
		System.setProperty("openrouter.model", "vendor/first");
		ChatConfig config = new ChatConfig(settingsFile());

		// The dialog shows the saved view, and its Save writes the fields.
		config.save(config.readSaved());

		// Next start, with different -D values.
		System.setProperty("openrouter.api.key", "sk-second");
		System.setProperty("openrouter.model", "vendor/second");
		ChatConfig restarted = new ChatConfig(settingsFile());

		assertEquals("-Dopenrouter.api.key", restarted.getEndpoint().getApiKeySource());
		assertEquals("vendor/second", restarted.getModel());
		assertTrue(restarted.readSaved().getApiKey().isEmpty(), "no key was written to the file");
	}

	/** A turn goes to this endpoint, with the session model next to it. */
	@Test
	void theEndpointHasTheSavedSettingsAndNotTheSessionModel() throws IOException {
		System.setProperty("openrouter.base.url", "http://from-system-property/v1");
		ChatConfig config = new ChatConfig(settingsFile());
		config.save(new SavedSettings("sk-typed", "vendor/saved", ""));
		config.setSessionModel("vendor/picked");

		ModelEndpoint endpoint = config.getEndpoint();

		assertEquals("vendor/picked", config.getSessionModel());
		assertEquals("vendor/saved", endpoint.getModel());
		assertEquals("http://from-system-property/v1", endpoint.getBaseUrl());
		assertEquals("saved setting", endpoint.getApiKeySource());
	}

	/** A pick in the list, and then Save in the Settings dialog, for example to change the base URL. */
	@Test
	void aPickInTheListAndThenSaveInTheDialogDoesNotWriteThePickedModel() throws IOException {
		ChatConfig config = new ChatConfig(settingsFile());
		config.setSessionModel("vendor/picked"); // the list of the window
		assertEquals("", SavedSettings.read(settingsFile()).getModel(), "/llm/chat reads this");

		// The dialog: it shows the saved values, and Save writes the fields.
		SavedSettings shown = config.readSaved();
		config.save(new SavedSettings(shown.getApiKey(), shown.getModel(), "http://localhost:1234/v1"));

		assertEquals("", SavedSettings.read(settingsFile()).getModel());
	}

	/** Before the change, the window could show one model and use a different one. */
	@Test
	void aSavedModelReplacesTheSessionModelImmediately() throws IOException {
		ChatConfig config = new ChatConfig(settingsFile());
		config.setSessionModel("vendor/picked");

		config.save(new SavedSettings("", "vendor/saved", ""));

		assertEquals("vendor/saved", config.getModel());
		assertEquals("vendor/saved", SavedSettings.read(settingsFile()).getModel(), "/llm/chat reads this");
	}

	@Test
	void anEmptyModelFieldRemovesTheSavedModelAndTheSessionModel() throws IOException {
		System.setProperty("openrouter.model", "vendor/from-system-property");
		ChatConfig config = new ChatConfig(settingsFile());
		config.save(new SavedSettings("", "vendor/saved", ""));
		config.setSessionModel("vendor/picked");

		config.save(new SavedSettings("", "", ""));

		assertEquals("vendor/from-system-property", config.getModel());
		assertEquals("", SavedSettings.read(settingsFile()).getModel());
	}

	/** Before the change, only the log showed this failure, and the window used the values until its end. */
	@Test
	void afterAFailedWriteTheEarlierSettingsStayInUse() throws IOException {
		ChatConfig config = new ChatConfig(settingsFile());
		config.save(new SavedSettings("sk-saved", "vendor/saved", ""));
		config.setSessionModel("vendor/picked");
		assertTrue(settingsFile().setReadOnly());

		IOException failure = assertThrows(IOException.class,
			() -> config.save(new SavedSettings("sk-typed", "vendor/typed", "")));

		settingsFile().setWritable(true);
		assertEquals("vendor/picked", config.getModel());
		assertEquals("vendor/saved", config.readSaved().getModel());
		assertEquals("vendor/saved", SavedSettings.read(settingsFile()).getModel());
		assertTrue(failure.getMessage().startsWith("Not saved, and the earlier settings stay in use: "
			+ "Cannot write the settings file " + settingsFile().getAbsolutePath()), failure.getMessage());
		assertFalse(failure.getMessage().contains("sk-typed"), "the window and the log show this text");
	}

	/** Set Default changes one value. The user can edit the others in the file while the product runs. */
	@Test
	void setDefaultChangesOnlyTheModelInTheFile() throws IOException {
		ChatConfig config = new ChatConfig(settingsFile());
		config.setSessionModel("vendor/picked");
		writeFile("api.key=sk-1", "model=old", "base.url=http\\://localhost\\:1234/v1");

		config.saveModel("vendor/default");

		assertEquals("vendor/default", config.getModel());
		assertEquals("http://localhost:1234/v1", config.getBaseUrl());
		assertEquals("vendor/default", readFile().getProperty("model"));
		assertEquals("sk-1", readFile().getProperty("api.key"));
		assertEquals("http://localhost:1234/v1", readFile().getProperty("base.url"));
	}

	/** The dialog shows what is in the file, also if the user edited the file while the product runs. */
	@Test
	void theDialogShowsTheValuesThatAreInTheFileNow() throws IOException {
		ChatConfig config = new ChatConfig(settingsFile());
		writeFile("model=vendor/edited");

		assertEquals("vendor/edited", config.readSaved().getModel());
		assertEquals("vendor/edited", config.getModel(), "the window and the dialog agree");
	}

	/**
	 * The user edits the file by hand while the product runs, and then opens the Settings dialog. Before the
	 * change, the window then used no settings at all: the key, the model and the base URL were gone.
	 */
	@Test
	void theSettingsInUseStayWhenAHandEditMakesTheFileNotReadable() throws IOException {
		ChatConfig config = new ChatConfig(settingsFile());
		config.save(new SavedSettings("sk-saved", "vendor/saved", "http://localhost:1234/v1"));
		config.setSessionModel("vendor/picked");
		writeFile("model=vendor/edited", "note=C:\\users\\me");

		IOException failure = assertThrows(IOException.class, () -> config.readSaved());

		assertEquals("vendor/picked", config.getModel());
		assertEquals("vendor/saved", config.getEndpoint().getModel());
		assertEquals("http://localhost:1234/v1", config.getBaseUrl());
		assertEquals("saved setting", config.getEndpoint().getApiKeySource());
		assertEquals("The earlier settings stay in use: Cannot read the settings file " + settingsFile().getAbsolutePath()
			+ ": Malformed \\uxxxx encoding.", failure.getMessage(), "the dialog shows this");
	}

	/** A Windows path in the file is an incorrect Unicode escape. A save must not replace the key and the note. */
	@Test
	void aSaveNeverReplacesAFileThatIsNotReadable() throws IOException {
		writeFile("model=vendor/earlier");
		ChatConfig config = new ChatConfig(settingsFile());
		writeFile("api.key=sk-1", "note=C:\\users\\me");

		IOException failure = assertThrows(IOException.class, () -> config.saveModel("vendor/default"));

		assertEquals("vendor/earlier", config.getModel());
		assertEquals(Arrays.asList("api.key=sk-1", "note=C:\\users\\me"),
			Files.readAllLines(settingsFile().toPath(), StandardCharsets.ISO_8859_1));
		assertTrue(failure.getMessage().contains(settingsFile().getAbsolutePath()), failure.getMessage());
	}

	/** This is a file of the version before the session model, with an entry that the code does not know. */
	@Test
	void theFileKeepsItsNameItsFormatAndItsOtherEntries() throws IOException {
		assertEquals(new File("settings/chatbot.properties"), SavedSettings.FILE);
		writeFile("#OSGi Chatbot Settings", "#Mon Dec 29 10:00:00 CET 2026",
			"note=mine", "api.key=sk-1", "model=vendor/old", "base.url=http\\://localhost\\:1234/v1");
		ChatConfig config = new ChatConfig(settingsFile());
		assertEquals("vendor/old", config.getModel());

		config.saveModel("vendor/new");

		List<String> lines = Files.readAllLines(settingsFile().toPath(), StandardCharsets.ISO_8859_1);
		assertEquals("#OSGi Chatbot Settings", lines.get(0));
		assertEquals(new HashSet<String>(Arrays.asList(
			"note=mine", "api.key=sk-1", "model=vendor/new", "base.url=http\\://localhost\\:1234/v1")),
			new HashSet<String>(lines.subList(2, lines.size())), "after the text and the date");
	}

	/** Two saves can follow quickly, and a turn can start between them. */
	@Test
	void theFileAndTheChatAgreeAfterSavesOnTwoThreads() throws Exception {
		ChatConfig config = new ChatConfig(settingsFile());
		config.save(new SavedSettings("", "vendor/1", "http://host-1/v1"));
		List<Thread> savers = new ArrayList<Thread>();
		for (String n : Arrays.asList("1", "2")) {
			savers.add(new Thread(() -> {
				try {
					for (int i = 0; i < 200; i++) {
						config.save(new SavedSettings("", "vendor/" + n, "http://host-" + n + "/v1"));
					}
				} catch (IOException e) {
					throw new IllegalStateException(e);
				}
			}));
		}
		for (Thread saver : savers) {
			saver.start();
		}
		while (savers.get(0).isAlive() || savers.get(1).isAlive()) {
			ModelEndpoint endpoint = config.getEndpoint(); // a turn starts
			assertEquals(endpoint.getModel().replace("vendor/", "http://host-") + "/v1", endpoint.getBaseUrl());
		}
		assertEquals(readFile().getProperty("model"), config.getModel());
	}
}
