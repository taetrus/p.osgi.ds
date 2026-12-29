package com.kk.pde.ds.openrouter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Properties;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The settings file of the chat. The chat window writes it, and each chat request reads it. */
class SavedSettingsTest {

	@TempDir
	File folder;

	private File file;

	@BeforeEach
	void selectFile() {
		file = new File(folder, "settings/chatbot.properties");
	}

	private void writeText(String text) throws IOException {
		Files.createDirectories(file.getParentFile().toPath());
		Files.write(file.toPath(), text.getBytes(StandardCharsets.ISO_8859_1));
	}

	private Properties properties() throws IOException {
		Properties properties = new Properties();
		try (InputStream in = Files.newInputStream(file.toPath())) {
			properties.load(in);
		}
		return properties;
	}

	private static void assertSettings(String apiKey, String model, String baseUrl, SavedSettings settings) {
		assertEquals(apiKey, settings.getApiKey());
		assertEquals(model, settings.getModel());
		assertEquals(baseUrl, settings.getBaseUrl());
	}

	@Test
	void readsTheValuesOfTheFile() throws IOException {
		writeText("api.key=sk-1 \nmodel=vendor/model\nbase.url=http\\://localhost\\:1234/v1\n");

		assertSettings("sk-1", "vendor/model", "http://localhost:1234/v1", SavedSettings.read(file));
	}

	/** {@code /llm/chat} also works in a product with no chat window. A read must not make a file. */
	@Test
	void aMissingFileHasNoValues() {
		assertSettings("", "", "", SavedSettings.read(file));
		assertFalse(file.exists());
	}

	/** A Windows path in the file is an incorrect Unicode escape for {@link Properties}. */
	@Test
	void aFileThatIsNotReadableHasNoValues() throws IOException {
		writeText("api.key=sk-1\nnote=C:\\users\\me\n");

		assertSettings("", "", "", SavedSettings.read(file));
	}

	/** A write keeps the other lines, so it must read the file first. If that fails, the user must not lose the lines. */
	@Test
	void aWriteDoesNotReplaceAFileThatIsNotReadable() throws IOException {
		writeText("api.key=sk-1\nnote=C:\\users\\me\n");

		assertThrows(IOException.class, () -> new SavedSettings("", "new", "").write(file));

		assertEquals("api.key=sk-1\nnote=C:\\users\\me\n",
			new String(Files.readAllBytes(file.toPath()), StandardCharsets.ISO_8859_1));
	}

	@Test
	void writesTheValuesAndMakesTheFolder() throws IOException {
		new SavedSettings("sk-1", null, " http://localhost:1234/v1 ").write(file);

		assertEquals("sk-1", properties().getProperty("api.key"));
		assertEquals("", properties().getProperty("model"));
		assertEquals("http://localhost:1234/v1", properties().getProperty("base.url"));
	}

	@Test
	void aWriteKeepsTheOtherLinesOfTheUser() throws IOException {
		writeText("model=old\nnote=mine\n");

		new SavedSettings("", "new", "").write(file);

		assertEquals("new", properties().getProperty("model"));
		assertEquals("mine", properties().getProperty("note"));
	}

	/** The window saves on its own thread. A chat request at that moment must not see an empty file. */
	@Test
	void aReadDuringAWriteSeesACompleteFile() throws Exception {
		SavedSettings settings = new SavedSettings("sk-1", "vendor/model", "");
		settings.write(file);
		Thread writer = new Thread(() -> {
			try {
				for (int i = 0; i < 300; i++) {
					settings.write(file);
				}
			} catch (IOException e) {
				throw new IllegalStateException(e);
			}
		});
		writer.start();
		int reads = 0;
		while (writer.isAlive()) {
			assertSettings("sk-1", "vendor/model", "", SavedSettings.read(file));
			reads++;
		}
		assertTrue(reads > 0);
	}
}
