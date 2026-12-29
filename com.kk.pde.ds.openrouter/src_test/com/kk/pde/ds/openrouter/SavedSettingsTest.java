package com.kk.pde.ds.openrouter;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Properties;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests of {@link SavedSettings}: the settings file of the chat. The chat window writes it, and each chat
 * request reads it.
 *
 * <h2>What this class teaches</h2>
 * <p>
 * A test with files needs no fake file system. {@link TempDir} gives each test its own folder, and JUnit
 * deletes it after the test. The tests write the file as text and read it as text, because that is what a
 * user and a different program see.
 * </p>
 * <p>
 * Some rules are visible only through the operating system: the permissions of a file on macOS, and its
 * access control list on Windows. Such a test asks the file system first ({@code assumeTrue}). On the other
 * system, the report shows it as skipped, not as passed.
 * </p>
 */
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

	/**
	 * A write that stops in the middle, for example on a full disk, must not cost the user the key. Thus the
	 * write makes a new file and then replaces the old one. The second name of the old file (a hard link)
	 * shows that its contents never change.
	 */
	@Test
	void aWriteDoesNotChangeTheOldFileButReplacesIt() throws IOException {
		writeText("api.key=sk-1\nmodel=old\n");
		Path oldFile = Files.createLink(new File(folder, "old").toPath(), file.toPath());

		new SavedSettings("sk-1", "new", "").write(file);

		assertEquals("api.key=sk-1\nmodel=old\n",
			new String(Files.readAllBytes(oldFile), StandardCharsets.ISO_8859_1));
		assertEquals("new", properties().getProperty("model"));
	}

	/** If the product stops during a write, the new file stays. It can hold a key, so the next write removes it. */
	@Test
	void aWriteLeavesOnlyTheSettingsFileInTheFolder() throws IOException {
		writeText("model=old\n");
		Files.write(new File(file.getPath() + ".tmp").toPath(), "api.key=sk-ear".getBytes(StandardCharsets.ISO_8859_1));

		new SavedSettings("", "new", "").write(file);

		assertArrayEquals(new String[] { "chatbot.properties" }, file.getParentFile().list());
		assertEquals("new", properties().getProperty("model"));
	}

	/** A user can protect the file. A replacement would ignore that. */
	@Test
	void aWriteDoesNotReplaceAReadOnlyFile() throws IOException {
		writeText("model=old\n");
		assertTrue(file.setReadOnly());

		assertThrows(IOException.class, () -> new SavedSettings("", "new", "").write(file));

		file.setWritable(true);
		assertEquals("old", properties().getProperty("model"));
	}

	/** Some users keep their settings files in one folder, with links to them. */
	@Test
	void aWriteThroughASymbolicLinkKeepsTheLink() throws IOException {
		Path target = new File(folder, "target.properties").toPath();
		Files.write(target, "model=old\n".getBytes(StandardCharsets.ISO_8859_1));
		Files.createDirectories(file.getParentFile().toPath());
		try {
			Files.createSymbolicLink(file.toPath(), target);
		} catch (IOException e) {
			assumeTrue(false, "Windows gives this permission only to some users: " + e);
		}

		new SavedSettings("", "new", "").write(file);

		assertTrue(Files.isSymbolicLink(file.toPath()));
		assertEquals("new", SavedSettings.read(target.toFile()).getModel());
	}

	/** The file can hold the API key, so a write must not let more people read it. macOS has POSIX permissions. */
	@Test
	void onMacOsAWriteKeepsThePermissions() throws IOException {
		assumeTrue(Files.getFileStore(folder.toPath()).supportsFileAttributeView(PosixFileAttributeView.class));

		new SavedSettings("sk-1", "", "").write(file);
		assertEquals("rw-------", permissions(), "a new file");

		for (String permissions : new String[] { "rw-------", "rw-r-----", "rw-rw-rw-" }) {
			Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString(permissions));
			new SavedSettings("sk-2", "", "").write(file);
			assertEquals(permissions, permissions());
		}
	}

	private String permissions() throws IOException {
		return PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath()));
	}

	/** Windows has an access control list (ACL) for each file. A new file gets the ACL of its folder. */
	@Test
	void onWindowsAWriteKeepsTheAccessControlList() throws IOException {
		assumeTrue(Files.getFileStore(folder.toPath()).supportsFileAttributeView(AclFileAttributeView.class));
		writeText("api.key=sk-1\n");
		AclEntry onlyTheOwner = AclEntry.newBuilder().setType(AclEntryType.ALLOW)
			.setPrincipal(Files.getOwner(file.toPath())).setPermissions(EnumSet.allOf(AclEntryPermission.class)).build();
		Files.getFileAttributeView(file.toPath(), AclFileAttributeView.class).setAcl(Collections.singletonList(onlyTheOwner));

		new SavedSettings("sk-2", "", "").write(file);

		assertEquals(Collections.singletonList(onlyTheOwner),
			Files.getFileAttributeView(file.toPath(), AclFileAttributeView.class).getAcl());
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
