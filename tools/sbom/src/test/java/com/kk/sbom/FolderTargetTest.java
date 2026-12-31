package com.kk.sbom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.kk.sbom.json.Json;

/**
 * A product whose bundles come from a folder, with no Maven address. {@code raw-sbom-folder.json} is an SBOM
 * that the generator made on macOS for {@code folder-product} and for two more vendor bundles. The names of
 * the product and of these two bundles, the local paths and the long lists were changed by hand.
 */
class FolderTargetTest extends FinishFixture {

	/** Our own bundle. */
	static final String APP = "com.example.app";
	/** These two jars have no Maven details. */
	static final String ENCODER = "org.owasp.encoder";
	static final String OSGI = "org.eclipse.osgi";
	/** The generator identified this jar. */
	static final String FILEUPLOAD = "org.apache.commons.commons-fileupload";
	/** This jar is repacked. It has its own Maven details. */
	static final String COMMONS_IO = "org.apache.commons.commons-io";
	static final String COMMONS_IO_DETAILS = "META-INF/maven/commons-io/commons-io/pom.properties";
	/** This jar has the public library commonmark on its class path. */
	static final String SDK = "com.vendor.sdk";
	/** The generator found no public library for the Maven details of this jar. */
	static final String CLIENT = "com.vendor.client";
	static final String CLIENT_JAR = "plugins/com.vendor.client_3.1.4.jar";
	/** This jar has the Maven details of two public libraries. */
	static final String SUITE = "com.vendor.suite";
	/** This jar contains a repacked jar with its own Maven details, and a jar without them. */
	static final String NESTED = "com.vendor.nested";
	/** This bundle is a directory. */
	static final String DRIVER = "com.vendor.driver";

	@BeforeEach
	void productFromAFolder() throws IOException {
		Files.writeString(raw, recorded("raw-sbom-folder.json"));
		theProductFolderContainsTheBundles();
		Files.writeString(config, "{\"ownBundlePrefix\": \"com.example.\", \"license\": {\"id\": \"MIT\"},"
				+ " \"libraryIdentities\": \"library-identities.json\"}");
	}

	/** The repacked jar has no Maven details, so only a person can tell which library it is. */
	@Test
	void anEntryCanSayThatABundleIsAPublicLibrary() throws IOException {
		theProductContains(ENCODER);
		identities("""
				{"bundles": [{"bundle": "org.owasp.encoder", "version": "1.2.3",
				  "is": "pkg:maven/org.owasp.encoder/encoder@1.2.3", "license": {"id": "BSD-3-Clause"}}]}""");

		assertEquals(0, finish(), err::toString);

		Object encoder = library("encoder");
		assertEquals("org.owasp.encoder", Json.getString(encoder, "group"));
		assertEquals("1.2.3", Json.getString(encoder, "version"));
		assertEquals("pkg:maven/org.owasp.encoder/encoder@1.2.3", Json.getString(encoder, "purl"));
		assertEquals("[{\"license\":{\"id\":\"BSD-3-Clause\"}}]", Json.stringify(Json.get(encoder, "licenses")));
		assertEquals("org.owasp.encoder", property(encoder, "osgi:bundle-symbolic-name"));
	}

	/** No scanner can examine such a bundle. The property tells it, so that a scan can report it as "not checked". */
	@Test
	void anEntryCanSayThatABundleHasNoPublicIdentity() throws IOException {
		theProductContains(DRIVER);
		identities("""
				{"bundles": [{"bundle": "com.vendor.driver", "version": "7.0.0",
				  "noPublicIdentity": "A vendor sells it.", "license": {"name": "Vendor license"}}]}""");

		assertEquals(0, finish(), err::toString);

		Object driver = library(DRIVER);
		assertEquals("7.0.0", Json.getString(driver, "version"));
		assertEquals("A vendor sells it.", property(driver, "sbom:no-public-identity"));
		assertEquals("com.vendor.driver", property(driver, "osgi:bundle-symbolic-name"));
		assertEquals("[{\"license\":{\"name\":\"Vendor license\"}}]", Json.stringify(Json.get(driver, "licenses")));
	}

	/** The generator compared the repacked jar with the public library that its Maven details name. */
	@Test
	void aRepackedJarWithMavenDetailsGetsItsIdentityFromThemAndTheMarkModified() throws IOException {
		theProductContains(COMMONS_IO);
		windows("plugins/org.apache.commons.commons-io_2.11.0.jar", Map.of(COMMONS_IO_DETAILS, "version=2.11.0"));

		assertEquals(0, finish(), err::toString);

		Object commonsIo = library("commons-io");
		assertEquals("commons-io", Json.getString(commonsIo, "group"));
		assertEquals("2.11.0", Json.getString(commonsIo, "version"));
		assertEquals("pkg:maven/commons-io/commons-io@2.11.0", Json.getString(commonsIo, "purl"));
		assertTrue(property(commonsIo, "sbom:modified").contains("Maven details"), () -> Json.stringify(commonsIo));
		assertEquals("Added extra.txt", Json.getString(Json.get(commonsIo, "pedigree"), "notes"));
		assertEquals(COMMONS_IO, property(commonsIo, "osgi:bundle-symbolic-name"));
	}

	/** The generator then selects one of the two libraries, and the bundle is not this library. */
	@Test
	void aBundleWithTheMavenDetailsOfTwoLibrariesIsUnidentified() throws IOException {
		theProductContains(SUITE);
		String fileupload = "META-INF/maven/commons-fileupload/commons-fileupload/pom.properties";
		windows("plugins/com.vendor.suite_1.0.0.jar", Map.of(fileupload, "version=1.5"));
		mac("plugins/com.vendor.suite_1.0.0.jar", Map.of(fileupload, "version=1.5", COMMONS_IO_DETAILS, "version=2.16.1"));

		assertEquals(3, finish());

		assertTrue(err.toString().contains("- com.vendor.suite 1.0.0 (plugins/com.vendor.suite_1.0.0.jar)"), err::toString);
	}

	/** A vendor bundle with its own pom.xml, and with the details of the library that it contains. */
	@Test
	void aPomWithoutPropertiesIsAlsoAMavenDetail() throws IOException {
		theProductContains(COMMONS_IO);
		windows("plugins/org.apache.commons.commons-io_2.11.0.jar", Map.of(COMMONS_IO_DETAILS, "version=2.11.0",
				"META-INF/maven/commons-io/commons-io/pom.xml", "", "META-INF/maven/com.vendor.internal/io/pom.xml", ""));

		assertEquals(3, finish());

		assertEquals(List.of("org.apache.commons.commons-io 2.11.0 (plugins/org.apache.commons.commons-io_2.11.0.jar)"),
				unidentified());
	}

	/**
	 * The generator did not list the jars of a repacked bundle, because the manifest was not the first file in the
	 * bundle. It also did not list a jar if the class path has the form ./lib/a.jar or /lib/a.jar.
	 */
	@ParameterizedTest
	@ValueSource(strings = { ".,lib/secret.jar", "./lib/secret.jar", ". , /lib/secret.jar;x=y", "lib/not-there.jar,lib/secret.jar" })
	void aJarThatTheGeneratorDidNotListStopsTheCommand(String classPath) throws IOException {
		theProductContains(CLIENT);
		windows(CLIENT_JAR, Map.of("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\nBundle-ClassPath: " + classPath,
				"lib/secret.jar", "a jar"));
		String entry = """
				{"bundles": [{"bundle": "com.vendor.client", "version": "3.1.4", "noPublicIdentity": "A vendor sells it."}]}""";
		identities(entry);

		assertEquals(3, finish());

		assertEquals(List.of("lib/secret.jar (" + CLIENT_JAR + "^lib/secret.jar)"), unidentified());

		identities(entry.replace("it.\"", """
				it.", "contains": [{"name": "secret", "noPublicIdentity": "A vendor sells it.", "files": {
				  "lib/secret.jar": "fc8bd814a3051a9717431182d5af2a2d654481aac82a028c05c73afa4ca38823"}}]"""));

		assertEquals(0, finish(), err::toString);

		assertEquals(CLIENT_JAR + "^lib/secret.jar", Json.getString(library("secret"), "bom-ref"));
	}

	/** The name of the library does not tell who made the bundle. */
	@Test
	void aPublicLibraryCanHaveANameWithOurPrefix() throws IOException {
		theProductContains(ENCODER);
		identities("""
				{"bundles": [{"bundle": "org.owasp.encoder", "version": "1.2.3",
				  "is": "pkg:maven/com.example.fork/com.example.encoder@1.2.3"}]}""");

		assertEquals(0, finish(), err::toString);

		assertEquals("com.example.fork", Json.getString(library("com.example.encoder"), "group"));
		assertTrue(out.toString().contains("1 libraries, 0 of them our own bundles"), out::toString);
	}

	/** Zip tools can write such a name. Java can read the other files of the jar. */
	@Test
	void aJarWithAnUnusualFileNameIsReadable() throws IOException {
		theProductContains(COMMONS_IO);
		windows("plugins/org.apache.commons.commons-io_2.11.0.jar", Map.of(COMMONS_IO_DETAILS, "version=2.11.0", "./notes.txt", ""));

		assertEquals(0, finish(), err::toString);
	}

	/** The scanner finds nothing for a name that is not public, and nobody would see that it did not examine the jar. */
	@Test
	void mavenDetailsOfALibraryThatIsNotPublicAreNotALibraryIdentity() throws IOException {
		theProductContains(CLIENT);
		windows(CLIENT_JAR,
				Map.of("META-INF/maven/com.vendor.internal/vendor-client/pom.properties", "version=3.1.4"));

		assertEquals(3, finish());

		assertTrue(err.toString().contains("- com.vendor.client 3.1.4 (plugins/com.vendor.client_3.1.4.jar)"), err::toString);
	}

	/** A person examined the bundle, and the generator only guessed. Thus its guess is not in the SBOM. */
	@Test
	void anEntryIsStrongerThanTheMavenDetails() throws IOException {
		theProductContains(COMMONS_IO, SUITE);
		identities("""
				{"bundles": [
				  {"bundle": "org.apache.commons.commons-io", "version": "2.11.0", "is": "pkg:maven/com.example.fork/io@7"},
				  {"bundle": "com.vendor.suite", "version": "1.0.0", "noPublicIdentity": "A vendor sells it.", "contains": [
				    {"library": "pkg:maven/commons-io/commons-io@2.16.1"},
				    {"library": "pkg:maven/commons-fileupload/commons-fileupload@1.5"}]}]}""");

		assertEquals(0, finish(), err::toString);

		Object fork = library("io");
		assertEquals("pkg:maven/com.example.fork/io@7", Json.getString(fork, "purl"));
		assertNull(property(fork, "sbom:modified"));
		assertNull(Json.get(fork, "pedigree"));
		Object suite = library(SUITE);
		assertEquals("A vendor sells it.", property(suite, "sbom:no-public-identity"));
		assertNull(property(suite, "sbom:modified"));
		assertNull(Json.get(suite, "pedigree"));
		assertEquals("2.16.1", Json.getString(library("commons-io"), "version"));
		assertEquals("1.5", Json.getString(library("commons-fileupload"), "version"));
	}

	@Test
	void ourOwnBundleWithTheMavenDetailsOfALibraryStaysOurOwnBundle() throws IOException {
		theProductContains(COMMONS_IO);
		raw(text -> text.replace("\"name\":\"org.apache.commons.commons-io\"", "\"name\":\"com.example.io\""));

		assertEquals(0, finish(), err::toString);

		assertEquals("2.11.0", Json.getString(library("com.example.io"), "version"));
		assertNull(property(library("com.example.io"), "sbom:modified"));
	}

	/** The generator compared the content with the public library. Thus the entry is wrong, or the bundle changed. */
	@ParameterizedTest
	@CsvSource(delimiter = '|', quoteCharacter = '`', value = {
			"'is': 'pkg:maven/commons-fileupload/commons-fileupload@1.4' | is pkg:maven/commons-fileupload/commons-fileupload@1.4",
			"'noPublicIdentity': 'why' | has no public identity" })
	void anEntryThatContradictsTheGeneratorNeedsANewReview(String statement, String message) throws IOException {
		theProductContains(FILEUPLOAD);
		identities(("{'bundles': [{'bundle': 'org.apache.commons.commons-fileupload', 'version': '1.5.0', " + statement + "}]}")
				.replace('\'', '"'));

		assertEquals(3, finish());

		assertTrue(err.toString().contains("org.apache.commons.commons-fileupload: the entry says that the bundle " + message
				+ ", and the generator found pkg:maven/commons-fileupload/commons-fileupload@1.5"), err::toString);
	}

	@Test
	void anEntryThatAgreesWithTheGeneratorCanAddTheLicense() throws IOException {
		theProductContains(FILEUPLOAD);
		identities("""
				{"bundles": [{"bundle": "org.apache.commons.commons-fileupload", "version": "1.5.0",
				  "is": "pkg:maven/commons-fileupload/commons-fileupload@1.5", "license": {"name": "ASF"}}]}""");

		assertEquals(0, finish(), err::toString);

		assertEquals("[{\"license\":{\"name\":\"ASF\"}}]", Json.stringify(Json.get(library("commons-fileupload"), "licenses")));
	}

	@Test
	void aNewVersionOfABundleWithoutAPublicIdentityNeedsANewReview() throws IOException {
		theProductContains(DRIVER);
		identities("""
				{"bundles": [{"bundle": "com.vendor.driver", "version": "6.0.0", "noPublicIdentity": "A vendor sells it."}]}""");

		assertEquals(3, finish());

		assertTrue(err.toString().contains(
				"com.vendor.driver: the entry is for version 6.0.0, and the product contains version 7.0.0"), err::toString);
	}

	/** The generator gives an unidentified jar the name of its path, and no version. */
	@Test
	void aJarInsideABundleGetsTheSameTreatment() throws IOException {
		theProductContains(NESTED);
		vendorNested();

		assertEquals(3, finish());

		assertTrue(err.toString().contains("  - lib/secret-1.2.jar (plugins/com.vendor.nested_1.0.0.jar^lib/secret-1.2.jar)"),
				err::toString);
		assertFalse(err.toString().contains("cio.jar"), err::toString);
	}

	@Test
	void aRepackedJarInsideABundleGetsItsIdentityFromItsMavenDetails() throws IOException {
		theProductContains(NESTED);
		// Our own bundle contains the repacked jar and a jar of our project.
		raw(text -> text.replace("\"com.vendor.nested\"", "\"com.example.nested\"")
				.replace("lib/secret-1.2.jar", "lib/com.example.util.jar"));
		vendorNested();

		assertEquals(0, finish(), err::toString);

		Object commonsIo = library("commons-io");
		assertEquals("pkg:maven/commons-io/commons-io@2.16.1", Json.getString(commonsIo, "purl"));
		assertTrue(property(commonsIo, "sbom:modified") != null);
		assertEquals("[{\"license\":{\"id\":\"MIT\"}}]",
				Json.stringify(Json.get(library("lib/com.example.util.jar"), "licenses")), "the file name has our prefix");
	}

	@Test
	void aJarInABundleOfAVendorIsNotOursAlsoIfItsNameHasOurPrefix() throws IOException {
		theProductContains(NESTED);
		raw(text -> text.replace("lib/secret-1.2.jar", "lib/com.example.util.jar"));
		vendorNested();
		identities("""
				{"bundles": [{"bundle": "com.vendor.nested", "version": "1.0.0", "noPublicIdentity": "A vendor sells it."}]}""");

		assertEquals(3, finish());

		assertEquals(List.of("lib/com.example.util.jar (plugins/com.vendor.nested_1.0.0.jar^lib/com.example.util.jar)"),
				unidentified());
	}

	@Test
	void aBundleThatIsADirectoryGetsTheSameTreatmentAsAJar() throws IOException {
		theProductContains(COMMONS_IO, DRIVER);
		raw(text -> text.replace("commons-io_2.11.0.jar", "commons-io_2.11.0"));
		Path plugins = windows("plugins");
		Files.delete(plugins.resolve("com.vendor.driver_7.0.0"));
		Path details = plugins.resolve("org.apache.commons.commons-io_2.11.0").resolve(COMMONS_IO_DETAILS);
		Files.createDirectories(details.getParent());
		Files.writeString(details, "version=2.11.0");
		Files.createDirectories(plugins.resolve("com.vendor.driver_7.0.0/res"));
		Files.writeString(plugins.resolve("com.vendor.driver_7.0.0/res/xterm.js"), "xterm 6.0.0");
		String entry = """
				{"bundles": [{"bundle": "com.vendor.driver", "version": "7.0.0", "noPublicIdentity": "A vendor sells it.",
				  "contains": [{"library": "pkg:npm/%40xterm/xterm@6.0.0", "files": {
				    "res/xterm.js": "6977f214cd6249ea5a65f3481900e820fb7ebc00ee033d54a7bf0b5da17d853c"}}]}]}""";
		identities(entry);

		assertEquals(0, finish(), err::toString);

		assertEquals("2.11.0", Json.getString(library("commons-io"), "version"));
		assertEquals("6.0.0", Json.getString(library("xterm"), "version"));

		identities(entry.replace("6977", "0000").replace("\"}}]", "\", \"res\": \"00\", \"\\u0000\": \"00\"}}]"));

		assertEquals(3, finish());

		assertTrue(err.toString().contains("com.vendor.driver: the file res/xterm.js changed, its SHA-256 is now 6977f"),
				err::toString);
		assertTrue(err.toString().contains("com.vendor.driver: the file res is missing"), err::toString);
	}

	/** The state of each bundle: ours, identified by the generator, by an entry, or by its Maven details, or not public. */
	@Test
	void eachBundleHasOneOfTheStates() throws IOException {
		theProductContains(APP, FILEUPLOAD, ENCODER, OSGI, COMMONS_IO, SDK, CLIENT, DRIVER);
		windows("plugins/org.apache.commons.commons-io_2.11.0.jar", Map.of(COMMONS_IO_DETAILS, "version=2.11.0"));
		identities("""
				{"bundles": [
				  {"bundle": "org.owasp.encoder", "version": "1.2.3", "is": "pkg:maven/org.owasp.encoder/encoder@1.2.3"},
				  {"bundle": "org.eclipse.osgi", "version": "3.23.0.v20250228-0640",
				   "is": "pkg:maven/org.eclipse.platform/org.eclipse.osgi@3.23.0"},
				  {"bundle": "com.vendor.sdk", "version": "4.2.0", "noPublicIdentity": "A vendor sells it."},
				  {"bundle": "com.vendor.client", "version": "3.1.4", "noPublicIdentity": "A vendor sells it."},
				  {"bundle": "com.vendor.driver", "version": "7.0.0", "noPublicIdentity": "A vendor sells it."}]}""");

		assertEquals(0, finish(), err::toString);

		assertEquals(List.of("com.example.app own", "com.vendor.client not public", "com.vendor.driver not public",
				"com.vendor.sdk not public", "commons-fileupload 1.5", "commons-io 2.11.0 modified",
				"org.eclipse.osgi 3.23.0", "encoder 1.2.3"), states(finished()));
		assertEquals("0.21.0", Json.getString(library("commonmark"), "version"), "the generator found it in the SDK");
		assertTrue(out.toString().contains("9 libraries, 1 of them our own bundles"), out::toString);
	}

	@Test
	void withoutAnEntryEachUnidentifiedBundleIsNamed() throws IOException {
		theProductContains(APP, FILEUPLOAD, ENCODER, OSGI, COMMONS_IO, SDK, CLIENT, DRIVER);
		windows("plugins/org.apache.commons.commons-io_2.11.0.jar", Map.of(COMMONS_IO_DETAILS, "version=2.11.0"));

		assertEquals(3, finish());

		assertEquals(List.of("com.vendor.client 3.1.4 (plugins/com.vendor.client_3.1.4.jar)",
				"com.vendor.driver 7.0.0 (plugins/com.vendor.driver_7.0.0)",
				"com.vendor.sdk 4.2.0 (plugins/com.vendor.sdk_4.2.0.jar)",
				"org.eclipse.osgi 3.23.0.v20250228-0640 (plugins/org.eclipse.osgi_3.23.0.v20250228-0640.jar)",
				"org.owasp.encoder 1.2.3 (plugins/org.owasp.encoder_1.2.3.jar)"), unidentified());
		assertFalse(Files.exists(output()));
	}

	/** One statement of the entry would have no effect, and nobody would see it. */
	@ParameterizedTest
	@CsvSource(delimiter = '|', quoteCharacter = '`', value = {
			"{'bundle': 'vendor', 'version': '1'} | the entry for vendor needs is, noPublicIdentity or contains",
			"{'bundle': 'vendor', 'version': '1', 'license': {'id': 'MIT'}} | the entry for vendor needs is, noPublicIdentity or contains",
			"{'bundle': 'vendor', 'version': '1', 'license': {'id': 'MIT'}, 'contains': [{'library': 'pkg:npm/a@1'}]} | the entry for vendor has a license, but not is or noPublicIdentity",
			"{'bundle': 'vendor', 'version': '1', 'is': 'pkg:npm/a@1', 'contains': []} | the entry for vendor contains no library",
			"{'bundle': 'vendor', 'version': '1', 'is': 'pkg:npm/a@1', 'noPublicIdentity': 'why'} | the entry for vendor has is and noPublicIdentity",
			"{'bundle': 'vendor', 'version': '1', 'is': 'encoder 1.2.3'} | the entry for vendor has the library encoder 1.2.3. Write",
			"{'bundle': 'vendor', 'version': '1', 'is': true} | the entry for vendor has the library true. Write",
			"{'bundle': 'vendor', 'version': '1', 'noPublicIdentity': ' '} | the entry for vendor needs a reason in noPublicIdentity",
			"{'bundle': 'vendor', 'version': '1', 'noPublicIdentity': true} | the entry for vendor needs a reason in noPublicIdentity",
			"{'bundle': 'vendor', 'version': '1', 'noPublicIdentity': 'why', 'license': 'MIT'} | the license of vendor in vendor needs",
			"{'bundle': 'vendor', 'is': 'pkg:npm/a@1'} | the entry for vendor needs a version",
			"{'bundle': 'com.example.app', 'is': 'pkg:npm/a@1'} | the entry for com.example.app must have only contains",
			"{'bundle': 'com.example.app', 'noPublicIdentity': 'why'} | the entry for com.example.app must have only contains",
			"{'bundle': 'vendor', 'version': '1', 'is': 'pkg:npm/a@1'}, {'bundle': 'vendor', 'version': '1', 'is': 'pkg:npm/b@1'} | there are two entries for vendor 1" })
	void aMistakeInAnEntryIsAFailureThatNamesTheBundle(String entries, String message) throws IOException {
		identities("{\"bundles\": [" + entries.replace('\'', '"') + "]}");

		assertEquals(1, finish());

		assertTrue(err.toString().contains(identities + ": " + message), err::toString);
	}

	private void vendorNested() throws IOException {
		windows("plugins/com.vendor.nested_1.0.0.jar", Map.of());
		Path bundle = windows("plugins/com.vendor.nested_1.0.0.jar");
		Path jar = tmp.resolve("cio.jar");
		jar(jar, Map.of(COMMONS_IO_DETAILS, "version=2.16.1"));
		try (FileSystem zip = FileSystems.newFileSystem(bundle)) {
			Files.createDirectory(zip.getPath("/lib"));
			Files.copy(jar, zip.getPath("/lib/cio.jar"));
		}
	}

	/** Removes all other bundles from the recorded SBOM. */
	private void theProductContains(String... bundles) throws IOException {
		Map<String, Object> sbom = Json.asObject(Json.parse(Files.readString(raw)));
		Json.asList(sbom.get("components")).removeIf(component -> !"data".equals(Json.getString(component, "type"))
				&& !List.of(bundles).contains(Json.getString(component, "name")));
		Files.writeString(raw, Json.stringify(sbom));
	}
}
