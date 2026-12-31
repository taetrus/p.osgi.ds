package com.kk.sbom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.kk.sbom.json.Json;

/** The library identity file: the libraries inside a bundle that the generator cannot see. */
class HiddenLibrariesTest extends FinishFixture {

	static final String TERMINAL = "plugins/com.kk.pde.ds.webconsole.terminal_1.0.0.202612310308.jar";

	static final String CHATBOT = "plugins/com.kk.pde.ds.chatbot_1.0.0.202612310308.jar";
	static final String COMMONMARK = "lib/commonmark-0.21.0.jar";
	/** The SHA-256 of the text "a jar". */
	static final String A_JAR = "fc8bd814a3051a9717431182d5af2a2d654481aac82a028c05c73afa4ca38823";

	/** The SHA-256 of the texts "xterm 6.0.0" and "css 6.0.0". PowerShell writes the value in capital letters. */
	static final String XTERM = """
			{"bundles": [{"bundle": "com.kk.pde.ds.webconsole.terminal", "contains": [
			  {"library": "pkg:npm/%40xterm/xterm@6.0.0", "files": {
			    "res/xterm.js": "6977f214cd6249ea5a65f3481900e820fb7ebc00ee033d54a7bf0b5da17d853c",
			    "res/xterm.css": "35DED61B6708E00AB2A066586DA61C771A4AD2B45F629AB16E61926BF5BBDECE"}}]}]}""";

	/** The generator does not examine the browser files and the packages of a bundle, so it does not list them. */
	@Test
	void aHiddenLibraryIsInTheSbomInsideItsBundle() throws IOException {
		identities("""
				{"bundles": [{"bundle": "org.apache.felix.webconsole", "version": "4.3.16", "contains": [
				  {"library": "pkg:npm/jquery@3.3.1", "license": {"id": "MIT"}},
				  {"library": "pkg:maven/org.apache.felix/org.apache.felix.utils@1.9.0"}]}]}""");

		assertEquals(0, finish(), err::toString);

		List<Object> inside = Json.asList(Json.get(library("org.apache.felix.webconsole"), "components"));
		assertEquals(2, inside.size());
		assertEquals("{\"type\":\"library\",\"bom-ref\":\"plugins/org.apache.felix.webconsole_4.3.16.jar^pkg:npm/jquery@3.3.1\","
				+ "\"name\":\"jquery\",\"version\":\"3.3.1\",\"licenses\":[{\"license\":{\"id\":\"MIT\"}}],"
				+ "\"purl\":\"pkg:npm/jquery@3.3.1\"}", Json.stringify(inside.get(0)));
		assertEquals("org.apache.felix", Json.getString(inside.get(1), "group"));
		assertEquals("org.apache.felix.utils", Json.getString(inside.get(1), "name"));
		assertEquals("1.9.0", Json.getString(inside.get(1), "version"));
	}

	/** The five products share one file, so an entry can name a bundle that is only in a different product. */
	@Test
	void anEntryForABundleThatIsNotInTheProductIsNotAnError() throws IOException {
		identities("""
				{"bundles": [{"bundle": "org.apache.felix.http.jetty", "version": "4.2.32", "contains": [
				  {"library": "pkg:maven/org.eclipse.jetty/jetty-http@9.4.58.v20250814"}]}]}""");

		assertEquals(0, finish(), err::toString);

		assertNull(library("jetty-http"));
	}

	@Test
	void aNewVersionOfABundleNeedsANewReview() throws IOException {
		assertEquals(0, finish(), err::toString);
		identities("""
				{"bundles": [
				  {"bundle": "org.apache.felix.webconsole", "version": "4.3.15", "contains": [{"library": "pkg:npm/jquery@3.3.1"}]},
				  {"bundle": "ch.qos.logback.core", "version": "1.2.12", "contains": [{"library": "pkg:npm/jquery@3.3.1"}]},
				  {"bundle": "ch.qos.logback.core", "version": "1.2.13", "contains": [{"library": "pkg:npm/jquery@3.3.1"}]}]}""");

		assertEquals(3, finish());

		assertTrue(err.toString().contains(identities.toString()), err::toString);
		assertTrue(err.toString().contains(
				"org.apache.felix.webconsole: the entry is for version 4.3.15, and the product contains version 4.3.16"),
				err::toString);
		assertFalse(err.toString().contains("logback"), "one of the two entries is for the version in the product");
		assertFalse(Files.exists(output()), "an SBOM of an earlier run must not look like a result");
	}

	/** The version of our own bundle does not change with the file, so the entry has the SHA-256 of the file. */
	@Test
	void aHiddenLibraryInOurOwnBundleIsInTheSbomWhileItsFilesAreTheSame() throws IOException {
		windows(TERMINAL, Map.of("res/xterm.js", "xterm 6.0.0", "res/xterm.css", "css 6.0.0"));
		mac(TERMINAL, Map.of("res/xterm.js", "xterm 6.0.0", "res/xterm.css", "css 6.0.0"));
		identities(XTERM);

		assertEquals(0, finish(), err::toString);

		Object xterm = library("xterm");
		assertEquals("@xterm", Json.getString(xterm, "group"));
		assertEquals("6.0.0", Json.getString(xterm, "version"));
		assertEquals("pkg:npm/%40xterm/xterm@6.0.0", Json.getString(xterm, "purl"));
	}

	@Test
	void aChangedBrowserFileNeedsANewReview() throws IOException {
		windows(TERMINAL, Map.of("res/xterm.js", "xterm 6.0.1", "res/xterm.css", "css 6.0.0"));
		mac(TERMINAL, Map.of("res/xterm.js", "xterm 6.0.1", "res/xterm.css", "css 6.0.0"));
		identities(XTERM);

		assertEquals(3, finish());

		String message = "com.kk.pde.ds.webconsole.terminal: the file res/xterm.js changed, its SHA-256 is now "
				+ "0ac59b4a3238065acea592b99743f2be96e369e0ad629988ec93d0d2a0f06e8d";
		assertEquals(1, err.toString().split("res/xterm.js", -1).length - 1, "one message for the two platforms: " + err);
		assertTrue(err.toString().contains(message), err::toString);
		assertFalse(err.toString().contains("xterm.css"), err::toString);
		assertFalse(Files.exists(output()));
	}

	@Test
	void aFileThatChangedOnOnePlatformOnlyNeedsANewReview() throws IOException {
		windows(TERMINAL, Map.of("res/xterm.js", "xterm 6.0.0", "res/xterm.css", "css 6.0.0"));
		mac(TERMINAL, Map.of("res/xterm.js", "xterm 6.0.0", "res/xterm.css", "css 6.0.1"));
		identities(XTERM);

		assertEquals(3, finish());

		assertTrue(err.toString().contains("the file res/xterm.css changed"), err::toString);
	}

	@Test
	void aMissingBrowserFileNeedsANewReview() throws IOException {
		windows(TERMINAL, Map.of("res/xterm.css", "css 6.0.0"));
		identities(XTERM);

		assertEquals(3, finish());

		assertTrue(err.toString().contains("com.kk.pde.ds.webconsole.terminal: the file res/xterm.js is missing"),
				err::toString);
	}

	@Test
	void aProductFolderWithoutTheBundleIsAFailure() throws IOException {
		Files.delete(windows(TERMINAL));

		assertEquals(1, finish());

		assertTrue(err.toString().contains(TERMINAL + " is not in the product folder"), err::toString);
	}

	@Test
	void aBundleThatIsNotReadableIsAFailureWithTheNameOfTheBundle() throws IOException {
		windows(TERMINAL, Map.of());
		Path bundle = windows(TERMINAL);
		Files.writeString(bundle, "not a jar");
		identities(XTERM);

		assertEquals(1, finish());

		assertTrue(err.toString().contains("cannot read " + bundle), err::toString);
	}

	/** The generator finds the jars on the class path of the chatbot bundle. An entry can add only the license. */
	@Test
	void aJarThatTheGeneratorIdentifiedIsNotListedTwoTimes() throws IOException {
		windows(CHATBOT, Map.of(COMMONMARK, "a jar", "META-INF/MANIFEST.MF",
				"Manifest-Version: 1.0\nBundle-ClassPath: .," + COMMONMARK + "\n"));
		identities(entryForCommonmark());

		assertEquals(0, finish(), err::toString);

		assertEquals(2, Json.asList(Json.get(library("com.kk.pde.ds.chatbot"), "components")).size());
		assertEquals("org.commonmark", Json.getString(library("commonmark"), "group"));
		assertEquals("[{\"license\":{\"id\":\"BSD-2-Clause\"}}]", Json.stringify(Json.get(library("commonmark"), "licenses")));
	}

	@Test
	void onlyTheJarThatTheGeneratorDidNotListIsUnidentified() throws IOException {
		windows(CHATBOT, Map.of(COMMONMARK, "a jar", "lib/other.jar", "a jar", "META-INF/MANIFEST.MF",
				"Manifest-Version: 1.0\nBundle-ClassPath: .," + COMMONMARK + ",lib/other.jar\n"));

		assertEquals(3, finish());

		assertEquals(List.of("lib/other.jar (" + CHATBOT + "^lib/other.jar)"), unidentified());
	}

	/** Without the second jar, the command stops and no entry can change it. */
	@Test
	void anEntryIdentifiesEachJarThatItNames() throws IOException {
		theGeneratorDoesNotIdentifyCommonmark();
		raw(text -> text.replace("\"purl\": \"pkg:maven/org.commonmark/commonmark-ext-gfm-tables@0.21.0\"", "\"scope\": \"required\""));
		windows(CHATBOT, Map.of(COMMONMARK, "a jar", "lib/commonmark-ext-gfm-tables-0.21.0.jar", "a jar"));
		identities(entryForCommonmark().replace("\"files\": {",
				"\"files\": {\"lib/commonmark-ext-gfm-tables-0.21.0.jar\": \"" + A_JAR + "\", "));

		assertEquals(0, finish(), err::toString);

		List<Object> inside = Json.asList(Json.get(library("com.kk.pde.ds.chatbot"), "components"));
		assertEquals(List.of("commonmark", "commonmark"),
				inside.stream().map(component -> Json.getString(component, "name")).toList());
	}

	@Test
	void anEntryIdentifiesAJarOnTheClassPathOfABundle() throws IOException {
		theGeneratorDoesNotIdentifyCommonmark();
		windows(CHATBOT, Map.of(COMMONMARK, "a jar"));
		identities(entryForCommonmark());

		assertEquals(0, finish(), err::toString);

		assertEquals(2, Json.asList(Json.get(library("com.kk.pde.ds.chatbot"), "components")).size());
		Object commonmark = library("commonmark");
		assertEquals("org.commonmark", Json.getString(commonmark, "group"));
		assertEquals("0.21.0", Json.getString(commonmark, "version"));
		assertEquals("pkg:maven/org.commonmark/commonmark@0.21.0", Json.getString(commonmark, "purl"));
		assertEquals(CHATBOT + "^" + COMMONMARK, Json.getString(commonmark, "bom-ref"));
		assertEquals("[{\"license\":{\"id\":\"BSD-2-Clause\"}}]", Json.stringify(Json.get(commonmark, "licenses")));
	}

	@Test
	void aJarThatNoEntryNamesStopsTheCommandAlsoIfTheBundleHasAnEntry() throws IOException {
		theGeneratorDoesNotIdentifyCommonmark();
		windows(CHATBOT, Map.of("lib/other.jar", "a jar"));
		identities(entryForCommonmark().replace(COMMONMARK, "lib/other.jar"));

		assertEquals(3, finish());

		assertTrue(err.toString().contains(CHATBOT + "^" + COMMONMARK), err::toString);
	}

	@Test
	void aJarWithNewContentNeedsANewReview() throws IOException {
		theGeneratorDoesNotIdentifyCommonmark();
		windows(CHATBOT, Map.of(COMMONMARK, "a different jar"));
		identities(entryForCommonmark());

		assertEquals(3, finish());

		assertTrue(err.toString().contains("the file " + COMMONMARK + " changed"), err::toString);
	}

	/** One jar can contain more than one library. */
	@Test
	void anEntryCanNameTwoLibrariesInOneJar() throws IOException {
		theGeneratorDoesNotIdentifyCommonmark();
		windows(CHATBOT, Map.of(COMMONMARK, "a jar"));
		identities(entryForCommonmark().replace("\"contains\": [", "\"contains\": [{\"library\": \"pkg:npm/jquery@3.3.1\", "
				+ "\"files\": {\"" + COMMONMARK + "\": \"" + A_JAR + "\"}}, "));

		assertEquals(0, finish(), err::toString);

		assertEquals("3.3.1", Json.getString(library("jquery"), "version"));
		assertEquals(null, Json.getString(library("jquery"), "group"), "the generator read org.commonmark from the jar");
		assertEquals("0.21.0", Json.getString(library("commonmark"), "version"));
	}

	/** No scanner can examine such a library. The property tells it, so that nobody takes silence for a good result. */
	@Test
	void aHiddenLibraryWithoutAPublicIdentityIsInTheSbomWithTheReason() throws IOException {
		identities("""
				{"bundles": [{"bundle": "org.apache.felix.webconsole", "version": "4.3.16", "contains": [
				  {"name": "tablesorter", "version": "2.0.3", "license": {"id": "MIT"},
				   "noPublicIdentity": "The npm package with this name is a different project."}]}]}""");

		assertEquals(0, finish(), err::toString);

		List<Object> inside = Json.asList(Json.get(library("org.apache.felix.webconsole"), "components"));
		assertEquals("[{\"type\":\"library\",\"bom-ref\":\"plugins/org.apache.felix.webconsole_4.3.16.jar^tablesorter@2.0.3\","
				+ "\"name\":\"tablesorter\",\"version\":\"2.0.3\",\"licenses\":[{\"license\":{\"id\":\"MIT\"}}],"
				+ "\"properties\":[{\"name\":\"sbom:no-public-identity\","
				+ "\"value\":\"The npm package with this name is a different project.\"}]}]", Json.stringify(inside));
	}

	/** Equinox contains its own build of the Felix Resolver, and nothing in the bundle tells the version. */
	@Test
	void aLibraryWithoutAPublicIdentityCanHaveNoVersion() throws IOException {
		identities("""
				{"bundles": [{"bundle": "org.apache.felix.webconsole", "version": "4.3.16", "contains": [
				  {"name": "org.apache.felix.resolver", "noPublicIdentity": "The version is unknown."},
				  {"name": "org.apache.felix.resolver", "noPublicIdentity": "The version is unknown."}]}]}""");

		assertEquals(0, finish(), err::toString);

		assertEquals(1, Json.asList(Json.get(library("org.apache.felix.webconsole"), "components")).size());
		Object resolver = library("org.apache.felix.resolver");
		assertEquals("plugins/org.apache.felix.webconsole_4.3.16.jar^org.apache.felix.resolver",
				Json.getString(resolver, "bom-ref"));
		assertFalse(Json.asObject(resolver).containsKey("version"));
	}

	/** The person who wrote the entry examined the jar. A jar that no entry names still stops the command. */
	@Test
	void anEntryCanSayThatAJarHasNoPublicIdentity() throws IOException {
		theGeneratorDoesNotIdentifyCommonmark();
		windows(CHATBOT, Map.of(COMMONMARK, "a jar"));
		identities("""
				{"bundles": [{"bundle": "com.kk.pde.ds.chatbot", "contains": [
				  {"name": "vendor-parser", "version": "7", "noPublicIdentity": "A vendor sells it.",
				   "files": {"%s": "%s"}}]}]}""".formatted(COMMONMARK, A_JAR));

		assertEquals(0, finish(), err::toString);

		assertEquals(2, Json.asList(Json.get(library("com.kk.pde.ds.chatbot"), "components")).size());
		Object jar = library("vendor-parser");
		assertEquals("7", Json.getString(jar, "version"));
		assertEquals(null, Json.getString(jar, "group"), "the generator read org.commonmark from the jar");
		assertEquals(CHATBOT + "^" + COMMONMARK, Json.getString(jar, "bom-ref"));
		assertEquals("A vendor sells it.", property(jar, "sbom:no-public-identity"));
	}

	@Test
	void anEntryCanNameTwoLibrariesWithoutAPublicIdentityInOneJar() throws IOException {
		theGeneratorDoesNotIdentifyCommonmark();
		windows(CHATBOT, Map.of(COMMONMARK, "a jar"));
		identities("""
				{"bundles": [{"bundle": "com.kk.pde.ds.chatbot", "contains": [
				  {"name": "vendor-parser", "version": "7", "noPublicIdentity": "A vendor sells it.", "files": {"%1$s": "%2$s"}},
				  {"name": "vendor-tables", "version": "8", "noPublicIdentity": "A vendor sells it.", "files": {"%1$s": "%2$s"}}
				  ]}]}""".formatted(COMMONMARK, A_JAR));

		assertEquals(0, finish(), err::toString);

		assertEquals("7", Json.getString(library("vendor-parser"), "version"));
		assertEquals("8", Json.getString(library("vendor-tables"), "version"));
	}

	@Test
	void aLibraryCanHaveAChoiceOfLicenses() throws IOException {
		identities("""
				{"bundles": [{"bundle": "org.apache.felix.webconsole", "version": "4.3.16", "contains": [
				  {"library": "pkg:npm/jquery@3.3.1", "license": {"expression": "Apache-2.0 OR EPL-1.0"}}]}]}""");

		assertEquals(0, finish(), err::toString);

		assertEquals("[{\"expression\":\"Apache-2.0 OR EPL-1.0\"}]", Json.stringify(Json.get(library("jquery"), "licenses")));
	}

	/** People write this file by hand. A mistake must not have the effect that a check does not run. */
	@ParameterizedTest
	@CsvSource(delimiter = '|', quoteCharacter = '`', value = {
			"not JSON | is not valid JSON",
			"{} | needs a list with the name bundles",
			"{'bundles': [{'version': '1', 'contains': [{'library': 'pkg:npm/a@1'}]}]} | an entry without the name of its bundle",
			"{'bundles': [{'bundle': 'vendor', 'contains': [{'library': 'pkg:npm/a@1'}]}]} | the entry for vendor needs a version",
			"{'bundles': [{'bundle': 'vendor', 'version': '1'}]} | the entry for vendor needs is, noPublicIdentity or contains",
			"{'bundles': [{'bundle': 'vendor', 'version': '1', 'contains': []}]} | the entry for vendor contains no library",
			"{'bundles': [{'bundle': 'vendor', 'version': '1', 'contains': [{'library': 'jquery 3.3.1'}]}]} | the entry for vendor has the library jquery 3.3.1. Write",
			"{'bundles': [{'bundle': 'vendor', 'version': '1', 'contains': [{}]}]} | the entry for vendor has the library null. Write",
			"{'bundles': [{'bundle': 'vendor', 'version': '1', 'contains': [{'name': 'a', 'version': '1', 'noPublicIdentity': ' '}]}]} | the library a in vendor needs a reason",
			"{'bundles': [{'bundle': 'vendor', 'version': '1', 'contains': [{'name': 'a', 'version': '1', 'noPublicIdentity': true}]}]} | the library a in vendor needs a reason",
			"{'bundles': [{'bundle': 'vendor', 'version': '1', 'contains': {'library': 'pkg:npm/a@1'}}]} | the entry for vendor contains no library",
			"{'bundles': [{'bundle': 'vendor', 'version': '1', 'contains': [{'version': '1', 'noPublicIdentity': 'why'}]}]} | a library without a public identity in vendor needs a name",
			"{'bundles': [{'bundle': 'vendor', 'version': '1', 'contains': [{'library': 'pkg:npm/a@1', 'noPublicIdentity': 'why'}]}]} | unknown field library",
			"{'bundles': [{'bundle': 'vendor', 'version': '1', 'contains': [{'library': 'pkg:npm/a@1', 'license': 'MIT'}]}]} | the license of a in vendor needs",
			"{'bundles': [{'bundle': 'vendor', 'version': '1', 'contains': [{'library': 'pkg:npm/a@1', 'files': 'a.js'}]}]} | the files of a in vendor",
			"{'bundles': [{'bundle': 'vendor', 'version': '1', 'contains': [{'library': 'pkg:npm/xterm/xterm@6.0.0'}]}]} | the entry for vendor has the library pkg:npm/xterm/xterm@6.0.0. Write",
			"{'bundles': [{'bundle': 'vendor', 'version': '1', 'contains': [{'library': 'pkg:npm/a@1 '}]}]} | the entry for vendor has the library pkg:npm/a@1 . Write",
			"{'bundles': [{'bundle': 'vendor', 'version': '1', 'contains': [{'library': 'pkg:npm/a@1', 'license': {'id': 'MIT', 'name': 'MIT License'}}]}]} | the license of a in vendor needs",
			"{'bundles': [{'bundle': 'vendor', 'version': '1', 'contains': [{'library': 'pkg:npm/a@1', 'license': {'ID': 'MIT'}}]}]} | the license of a in vendor needs",
			"{'bundles': [{'bundle': 'com.kk.pde.ds.api', 'version': '1', 'contains': [{'library': 'pkg:npm/a@1', 'files': {'a.js': '00'}}]}]} | the entry for com.kk.pde.ds.api must not have a version",
			"{'bundles': [{'bundle': 'vendor', 'version': '1', 'contains': [{'library': 'pkg:npm/a@1', 'file': {'a.js': '00'}}]}]} | unknown field file",
			"{'bundles': [{'bundle': 'vendor', 'version': '1', 'contains': [{'library': 'pkg:npm/a@1', 'name': 'a'}]}]} | unknown field name",
			"{'bundles': [{'bundle': 'vendor', 'version': '1', 'contain': [], 'contains': [{'library': 'pkg:npm/a@1'}]}]} | unknown field contain",
			"{'bundles': [{'bundle': 'com.kk.pde.ds.api', 'contains': [{'library': 'pkg:npm/a@1'}]}]} | the files of a in com.kk.pde.ds.api",
			"{'bundles': [{'bundle': 'com.kk.pde.ds.api', 'contains': [{'library': 'pkg:npm/a@1', 'files': {}}]}]} | the files of a in com.kk.pde.ds.api" })
	void aMistakeInTheFileIsAFailureThatNamesTheFileAndTheEntry(String text, String message) throws IOException {
		identities(text.replace('\'', '"'));

		assertEquals(1, finish());

		assertTrue(err.toString().contains(identities.toString()), err::toString);
		assertTrue(err.toString().contains(message), err::toString);
	}

	@Test
	void aMissingFileIsAFailure() throws IOException {
		Files.delete(identities);

		assertEquals(1, finish());

		assertTrue(err.toString().contains("no library identity file at " + identities), err::toString);
	}

	private void theGeneratorDoesNotIdentifyCommonmark() throws IOException {
		raw(text -> text.replace("\"purl\": \"pkg:maven/org.commonmark/commonmark@0.21.0\"", "\"scope\": \"required\""));
	}

	private static String entryForCommonmark() {
		return """
				{"bundles": [{"bundle": "com.kk.pde.ds.chatbot", "contains": [
				  {"library": "pkg:maven/org.commonmark/commonmark@0.21.0", "license": {"id": "BSD-2-Clause"},
				   "files": {"%s": "%s"}}]}]}""".formatted(COMMONMARK, A_JAR);
	}
}
