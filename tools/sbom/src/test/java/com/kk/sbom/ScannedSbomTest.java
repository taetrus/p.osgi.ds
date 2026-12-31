package com.kk.sbom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.kk.sbom.json.Json;

/** The SBOMs that {@code scan} reads, and what it tells about the libraries that the scanner cannot examine. */
class ScannedSbomTest extends ScanFixture {

	/** The scanner skips these libraries, and its exit code does not change. */
	@Test
	void eachLibraryWithNoPublicIdentityIsInTheReportAsNotChecked() throws IOException {
		raw(text -> text.replace("pkg:maven/org.owasp.encoder/encoder@1.2.3", "pkg:p2/org.owasp.encoder@1.2.3?classifier=osgi.bundle"));
		identities("""
				{"bundles": [
				  {"bundle": "org.owasp.encoder", "version": "1.2.3", "noPublicIdentity": "A vendor changed it."},
				  {"bundle": "org.apache.felix.webconsole", "version": "4.3.16", "contains": [
				    {"name": "jquery.cookies", "version": "2.2.0", "noPublicIdentity": "It has no npm package."},
				    {"name": "osgi.core", "noPublicIdentity": "The version is unknown."}]}]}""");
		assertEquals(0, finish(), err::toString);
		out.reset();
		answer(PRODUCT, 0, recorded(CLEAN), "");

		assertEquals(0, scan(), err::toString);

		assertTrue(text().contains(PRODUCT + " 1.0.0.202612310308: known faults: 0, accepted faults: 0, examined libraries: 5, not checked: 3"), out::toString);
		assertEquals(List.of("  not checked: jquery.cookies 2.2.0: It has no npm package.",
				"  not checked: org.owasp.encoder 1.2.3: A vendor changed it.",
				"  not checked: osgi.core: The version is unknown."),
				text().stream().filter(line -> line.startsWith("  not checked: ")).sorted().toList());
	}

	/** This occurs if a person gives the wrong project configuration: our own bundles are then unknown. */
	@Test
	void eachUnidentifiedBundleIsNamedAndStopsTheCommand() throws IOException {
		Files.writeString(config, Files.readString(config).replace("com.kk.pde.ds.", "com.other."));

		assertEquals(3, scan());

		assertEquals(3, unidentified().size(), err::toString);
		assertTrue(unidentified().contains("com.kk.pde.ds.api 1.0.0.202612310308 (plugins/com.kk.pde.ds.api_1.0.0.202612310308.jar)"),
				err::toString);
		assertFalse(Files.exists(answers.resolve("calls.txt")), "the scanner must not start");
	}

	/** With a wrong prefix, a bundle of a vendor looks like our own bundle. The recorded reason is stronger. */
	@Test
	void aWrongPrefixCannotHideALibraryThatIsNotChecked() throws IOException {
		raw(text -> text.replace("pkg:maven/org.owasp.encoder/encoder@1.2.3", "pkg:p2/org.owasp.encoder@1.2.3?classifier=osgi.bundle"));
		identities("""
				{"bundles": [{"bundle": "org.owasp.encoder", "version": "1.2.3", "noPublicIdentity": "A vendor changed it."}]}""");
		assertEquals(0, finish(), err::toString);
		Files.writeString(config, Files.readString(config).replace("com.kk.pde.ds.", "o"));
		String own = Files.readString(output()).replace("\"com.kk.pde.ds.", "\"o.");
		Files.writeString(output(), own);
		answer(PRODUCT, 0, recorded(CLEAN), "");

		assertEquals(0, scan(), err::toString);

		assertTrue(text().contains("  not checked: org.owasp.encoder 1.2.3: A vendor changed it."), out::toString);
		assertTrue(out.toString().contains("examined libraries: 5, not checked: 1"), out::toString);
	}

	/** The scanner gives the exit code 128 for such an SBOM. The reports of the other products must stay. */
	@Test
	void aProductWithNothingToExamineIsNotAFailure() throws IOException {
		Map<String, Object> sbom = Json.asObject(finished());
		Json.asList(sbom.get("components")).removeIf(bundle -> !Json.getString(bundle, "name").startsWith("com.kk.pde.ds."));
		Json.asList(sbom.get("components")).forEach(bundle -> Json.asObject(bundle).remove("components"));
		Files.writeString(output(), Json.stringify(sbom));

		assertEquals(0, scan(), err::toString);

		assertTrue(out.toString().contains("known faults: 0, accepted faults: 0, examined libraries: 0, not checked: 0"), out::toString);
		assertFalse(Files.exists(answers.resolve("calls.txt")), "the scanner must not start");
	}

	@Test
	void anSbomWithoutAProductIsAFailure() throws IOException {
		Map<String, Object> sbom = Json.asObject(finished());
		sbom.remove("metadata");
		Files.writeString(output(), Json.stringify(sbom));

		assertEquals(1, scan());

		assertTrue(err.toString().contains(output() + " does not name its product"), err::toString);
		assertFalse(Files.exists(report));
	}

	/** Our own bundle can contain a jar of the project. */
	@Test
	void aJarOfTheProjectInOurOwnBundleIsNotUnidentified() throws IOException {
		String jar = "plugins/com.kk.pde.ds.chatbot_1.0.0.202612310308.jar^lib/com.kk.pde.ds.model.jar";
		raw(text -> text.replace("plugins/com.kk.pde.ds.chatbot_1.0.0.202612310308.jar^lib/commonmark-0.21.0.jar", jar)
				.replace("\"purl\": \"pkg:maven/org.commonmark/commonmark@0.21.0\"", "\"scope\": \"required\"")
				.replace("\"name\": \"commonmark\"", "\"name\": \"lib/com.kk.pde.ds.model.jar\""));
		assertEquals(0, finish(), err::toString);
		answer(PRODUCT, 0, recorded(CLEAN), "");

		assertEquals(0, scan(), err::toString);

		assertTrue(out.toString().contains("known faults: 0, accepted faults: 0, examined libraries: 5, not checked: 0"), out::toString);
	}

	/** With the bundle names of the raw SBOM, the scanner found no fault of Logback and gave the exit code 0. */
	@Test
	void theRawSbomOfTheGeneratorIsAFailure() {
		assertEquals(1, scan(raw));

		assertTrue(err.toString().contains(raw + " is not a finished SBOM"), err::toString);
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "[]", "{}", "{\"bomFormat\": \"CycloneDX\"}", "{\"bomFormat\": \"CycloneDX\", \"components\": []}" })
	void aFileThatIsNotAUsableSbomIsAFailureWithTheNameOfTheFile(String text) throws IOException {
		Files.writeString(output(), text);

		assertEquals(1, scan());

		assertTrue(err.toString().contains(output().toString()), err::toString);
	}

	@Test
	void aMissingSbomIsAFailure() throws IOException {
		Files.delete(output());

		assertEquals(1, scan());

		assertTrue(err.toString().contains("no SBOM at " + output()), err::toString);
	}

	@Test
	void aFolderCanContainTheSbomsOfProductsAndOfOldReleases() throws IOException {
		Path folder = Files.createDirectories(tmp.resolve("releases"));
		Files.copy(output(), folder.resolve("b.cdx.json"));
		Files.copy(output(), Files.createDirectories(folder.resolve("1.0")).resolve("a.cdx.json"));
		Files.writeString(folder.resolve("notes.json"), "{}");
		answer("a", 1, recorded(FAULTS), "");
		answer("b", 0, recorded(CLEAN), "");

		assertEquals(4, scan(folder), err::toString);

		assertEquals(List.of("known faults: 3, accepted faults: 0, examined libraries: 6, not checked: 0", "known faults: 0, accepted faults: 0, examined libraries: 6, not checked: 0"),
				text().stream().filter(line -> line.startsWith(PRODUCT)).map(line -> line.substring(line.indexOf(": ") + 2)).toList());
	}

	/** An error must be stronger than a fault, because CI can accept the exit code 4. */
	@Test
	void anErrorInOneSbomOfAFolderIsAFailureAlthoughADifferentOneHasAFault() throws IOException {
		Files.copy(output(), output().resolveSibling("z.cdx.json"));
		answer(PRODUCT, 1, recorded(FAULTS), "");
		answer("z", 127, recorded(CLEAN), "");

		assertEquals(1, scan(output().getParent()));

		assertTrue(err.toString().contains("z.cdx.json: the scanner gave the exit code 127"), err::toString);
	}

	@Test
	void aFolderWithoutAnSbomIsAFailure() throws IOException {
		Path folder = Files.createDirectories(tmp.resolve("empty"));

		assertEquals(1, scan(folder));

		assertTrue(err.toString().contains("no file *.cdx.json in " + folder), err::toString);
	}
}
