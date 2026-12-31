package com.kk.sbom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.kk.sbom.json.Json;

/**
 * The command {@code finish}, tested only through the command line: arguments and files go in, and the
 * exit code, the finished SBOM and the text come out. {@code raw-sbom.json} is an SBOM that the generator
 * made on macOS, cut down to 5 bundles. Its local paths were replaced with a Windows path by hand.
 */
class FinishTest {

	static final String PRODUCT = "com.kk.pde.ds.product";

	@TempDir
	Path tmp;

	final ByteArrayOutputStream out = new ByteArrayOutputStream();
	final ByteArrayOutputStream err = new ByteArrayOutputStream();

	Path raw;
	Path config;

	@BeforeEach
	void project() throws IOException {
		raw = Files.writeString(tmp.resolve("distribution.json"), recorded("raw-sbom.json"));
		config = Files.writeString(tmp.resolve("project.json"),
				"{\"ownBundlePrefix\": \"com.kk.pde.ds.\", \"license\": {\"id\": \"MIT\"}}");
		Files.createDirectories(tmp.resolve("products").resolve(PRODUCT));
	}

	@Test
	void theSubjectIsTheProductWithItsNameAndVersion() throws IOException {
		assertEquals(0, finish(), err::toString);

		Object subject = Json.get(Json.get(finished(), "metadata"), "component");
		assertEquals("application", Json.getString(subject, "type"));
		assertEquals("com.kk.pde.ds.product", Json.getString(subject, "name"));
		assertEquals("1.0.0.202612310308", Json.getString(subject, "version"));
		assertEquals(null, Json.get(subject, "group"));
	}

	/** In many RCP projects, the product and one of its bundles have the same name. */
	@Test
	void theVersionOfTheProductIsNotTheVersionOfABundleWithTheSameName() throws IOException {
		Map<String, Object> sbom = Json.asObject(Json.parse(Files.readString(raw)));
		List<Object> components = Json.asList(sbom.get("components"));
		for (Object component : components) {
			if (PRODUCT.equals(Json.getString(component, "name"))) {
				Json.asObject(component).put("name", "com.kk.pde.ds.api");
				Json.asObject(component).put("version", "2.0.0");
			}
		}
		Collections.reverse(components); // the bundle is now before the product
		Files.writeString(raw, Json.stringify(sbom));
		Path product = Files.createDirectories(tmp.resolve("products/com.kk.pde.ds.api"));

		assertEquals(0, run("finish", raw.toString(), product.toString(), "--config", config.toString(), "-o",
				tmp.resolve("sbom").toString()), err::toString);

		Object finished = Json.parse(Files.readString(tmp.resolve("sbom/com.kk.pde.ds.api.cdx.json")));
		assertEquals("2.0.0", Json.getString(Json.get(Json.get(finished, "metadata"), "component"), "version"));
	}

	@Test
	void theDataOfP2AndTheLocalAddressesAreGone() throws IOException {
		assertEquals(0, finish(), err::toString);

		String text = Files.readString(output());
		assertFalse(text.contains("\"data\""), text);
		assertFalse(text.contains("metadata/"), "a dependency refers to a removed entry: " + text);
		assertFalse(text.contains("file:"), text);
		assertFalse(text.contains("D:/work"), text);
		assertEquals("pkg:p2/com.kk.pde.ds.api@1.0.0.202612310308?classifier=osgi.bundle",
				Json.getString(library("com.kk.pde.ds.api"), "purl"));
	}

	/** The generator wrote this form for a project in the folder "R&D a=b". */
	@Test
	void aLocalAddressWithSpecialCharactersIsGone() throws IOException {
		raw(text -> text.replace("file:/D:/work/project/", "file:/D:/R%26D%2520a%3Db/project/"));

		assertEquals(0, finish(), err::toString);

		assertEquals("pkg:p2/com.kk.pde.ds.api@1.0.0.202612310308?classifier=osgi.bundle",
				Json.getString(library("com.kk.pde.ds.api"), "purl"));
	}

	/**
	 * A scanner compares the name field with the fault data. With the bundle name ch.qos.logback.core,
	 * osv-scanner 2.8.1 found 0 of the 6 known faults of Logback and reported success.
	 */
	@Test
	void aLibraryHasItsMavenNameAndVersionAndKeepsTheBundleName() throws IOException {
		assertEquals(0, finish(), err::toString);

		Object logback = library("logback-core");
		assertEquals("ch.qos.logback", Json.getString(logback, "group"));
		assertEquals("1.2.13", Json.getString(logback, "version"));
		assertEquals("ch.qos.logback.core", property(logback, "osgi:bundle-symbolic-name"));

		Object console = library("org.eclipse.equinox.console");
		assertEquals("org.eclipse.platform", Json.getString(console, "group"));
		assertEquals("1.4.800", Json.getString(console, "version"), "the bundle has 1.4.800.v20240513-1104");
	}

	@Test
	void aHiddenLibraryKeepsItsMavenNameAndHasNoBundleName() throws IOException {
		assertEquals(0, finish(), err::toString);

		Object commonmark = library("commonmark");
		assertEquals("org.commonmark", Json.getString(commonmark, "group"));
		assertEquals("0.21.0", Json.getString(commonmark, "version"));
		assertEquals(null, property(commonmark, "osgi:bundle-symbolic-name"));
	}

	@Test
	void ourOwnBundlesAndTheProductHaveTheLicenseOfTheProject() throws IOException {
		assertEquals(0, finish(), err::toString);

		String mit = "[{\"license\":{\"id\":\"MIT\"}}]";
		assertEquals(mit, Json.stringify(Json.get(library("com.kk.pde.ds.api"), "licenses")));
		assertEquals(mit, Json.stringify(Json.get(Json.get(Json.get(finished(), "metadata"), "component"), "licenses")));
		assertTrue(Json.stringify(Json.get(library("logback-core"), "licenses")).contains("EPL-1.0"));
	}

	@Test
	void eachBundleWithoutALibraryIdentityIsNamedAndStopsTheCommand() throws IOException {
		assertEquals(0, finish(), err::toString);
		raw(text -> text.replace("pkg:maven/org.owasp.encoder/encoder@1.2.3", "pkg:p2/org.owasp.encoder@1.2.3?classifier=osgi.bundle")
				.replace("pkg:maven/org.eclipse.platform/org.eclipse.equinox.console@1.4.800",
						"pkg:p2/org.eclipse.equinox.console@1.4.800.v20240513-1104?classifier=osgi.bundle"));

		assertEquals(3, finish());

		assertTrue(err.toString().contains("org.owasp.encoder 1.2.3"), err::toString);
		assertTrue(err.toString().contains("org.eclipse.equinox.console 1.4.800.v20240513-1104"), err::toString);
		assertFalse(err.toString().contains("com.kk.pde.ds.api"), err::toString);
		assertFalse(err.toString().contains("com.kk.pde.ds.chatbot"), err::toString);
		assertFalse(err.toString().contains("logback"), err::toString);
		assertFalse(Files.exists(output()), "an SBOM of an earlier run must not look like a result");
	}

	@Test
	void aHiddenLibraryWithoutALibraryIdentityStopsTheCommand() throws IOException {
		raw(text -> text.replace("\"purl\": \"pkg:maven/org.commonmark/commonmark@0.21.0\"", "\"scope\": \"required\""));

		assertEquals(3, finish());

		assertTrue(err.toString().contains("com.kk.pde.ds.chatbot_1.0.0.202612310308.jar^lib/commonmark-0.21.0.jar"),
				err::toString);
	}

	@Test
	void aMissingSbomIsAFailure() throws IOException {
		assertEquals(0, finish(), err::toString);
		Files.delete(raw);

		assertEquals(1, finish());

		assertTrue(err.toString().contains("no SBOM at " + raw), err::toString);
		assertFalse(Files.exists(output()), "an SBOM of an earlier run must not look like a result");
	}

	/** The generator reported success for a folder in which it found no bundle. */
	@Test
	void anSbomWithoutALibraryIsAFailure() throws IOException {
		Files.writeString(raw, recorded("raw-sbom-empty.json"));

		assertEquals(1, finish());

		assertTrue(err.toString().contains("contains no library"), err::toString);
		assertFalse(Files.exists(output()));
	}

	@Test
	void theSbomOfADifferentProductIsAFailure() throws IOException {
		Path other = Files.createDirectories(tmp.resolve("products/other.product"));

		assertEquals(1, run("finish", raw.toString(), other.toString(), "--config", config.toString(), "-o",
				tmp.resolve("sbom").toString()));

		assertTrue(err.toString().contains("does not describe the product other.product"), err::toString);
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "{\"bomFormat\": ", "[]", "{}", "{\"components\": 5}" })
	void aFileThatIsNotAnSbomIsAFailureWithTheNameOfTheFile(String text) throws IOException {
		Files.writeString(raw, text);

		assertEquals(1, finish());

		assertTrue(err.toString().contains(raw.toString()), err::toString);
	}

	@Test
	void anSbomWithoutMetadataIsAFailureWithTheNameOfTheFile() throws IOException {
		Map<String, Object> sbom = Json.asObject(Json.parse(Files.readString(raw)));
		sbom.remove("metadata");
		Files.writeString(raw, Json.stringify(sbom));

		assertEquals(1, finish());

		assertTrue(err.toString().contains(raw + " contains no metadata"), err::toString);
	}

	@Test
	void aMissingProductFolderIsAFailure() throws IOException {
		assertEquals(0, finish(), err::toString);
		Path product = tmp.resolve("products").resolve(PRODUCT);
		Files.delete(product);

		assertEquals(1, finish());

		assertTrue(err.toString().contains("no product folder at " + product), err::toString);
		assertFalse(Files.exists(output()), "an SBOM of an earlier run must not look like a result");
	}

	/** An empty prefix would make each bundle a bundle of the project, and nothing would be unidentified. */
	@ParameterizedTest
	@ValueSource(strings = { "{\"license\": {\"id\": \"MIT\"}}", "{\"ownBundlePrefix\": \" \", \"license\": {\"id\": \"MIT\"}}",
			"{\"ownBundlePrefix\": \"com.kk.\"}", "{\"ownBundlePrefix\": \"com.kk.\", \"license\": \"MIT\"}",
			"{\"ownBundlePrefix\": \"com.kk.\", \"license\": {}}", "not JSON" })
	void aProjectConfigurationWithoutPrefixOrLicenseIsAFailure(String text) throws IOException {
		Files.writeString(config, text);

		assertEquals(1, finish());

		assertTrue(err.toString().contains(config.toString()), err::toString);
	}

	@Test
	void aMissingProjectConfigurationIsAFailure() throws IOException {
		Files.delete(config);

		assertEquals(1, finish());

		assertTrue(err.toString().contains("no project configuration at " + config), err::toString);
	}

	@Test
	void aProjectCanHaveALicenseThatIsNotInTheSpdxList() throws IOException {
		Files.writeString(config, "{\"ownBundlePrefix\": \"com.kk.pde.ds.\", \"license\": {\"name\": \"Internal use\"}}");

		assertEquals(0, finish(), err::toString);

		assertEquals("[{\"license\":{\"name\":\"Internal use\"}}]",
				Json.stringify(Json.get(library("com.kk.pde.ds.api"), "licenses")));
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "bogus", "finish", "finish raw.json", "finish raw.json product extra --config c -o out",
			"finish raw.json product -o out", "finish raw.json product --config c", "finish raw.json product --config",
			"finish raw.json product --config c -o", "finish raw.json product --config c -o out --bogus" })
	void aWrongCommandLinePrintsTheUsage(String line) {
		assertEquals(2, run(line.isEmpty() ? new String[0] : line.split(" ")));

		assertTrue(err.toString().contains("sbom finish <raw-sbom> <product-folder>"), err::toString);
	}

	@Test
	void theTextTellsWhereTheSbomIsAndHowManyLibrariesItHas() {
		assertEquals(0, finish(), err::toString);

		assertTrue(out.toString().contains(output().toString()), out::toString);
		assertTrue(out.toString().contains("7 libraries, 2 of them our own bundles"), out::toString);
	}

	/** Changes the recorded SBOM. */
	void raw(UnaryOperator<String> change) throws IOException {
		String text = Files.readString(raw);
		String changed = change.apply(text);
		assertNotEquals(text, changed);
		Files.writeString(raw, changed);
	}

	Path output() {
		return tmp.resolve("sbom").resolve(PRODUCT + ".cdx.json");
	}

	int finish() {
		return run("finish", raw.toString(), tmp.resolve("products").resolve(PRODUCT).toString(), "--config",
				config.toString(), "-o", tmp.resolve("sbom").toString());
	}

	int run(String... args) {
		return Main.run(args, new PrintStream(out, true), new PrintStream(err, true));
	}

	Object finished() throws IOException {
		return Json.parse(Files.readString(output()));
	}

	/** The library of the finished SBOM with this name, at the top level or inside a bundle. */
	Object library(String name) throws IOException {
		return library(Json.asList(Json.get(finished(), "components")), name);
	}

	private static Object library(List<Object> components, String name) {
		for (Object component : components) {
			if (name.equals(Json.getString(component, "name"))) {
				return component;
			}
			List<Object> inside = Json.asList(Json.get(component, "components"));
			Object found = inside == null ? null : library(inside, name);
			if (found != null) {
				return found;
			}
		}
		return null;
	}

	static String property(Object library, String name) {
		List<Object> properties = Json.asList(Json.get(library, "properties"));
		return properties == null ? null
				: properties.stream().filter(property -> name.equals(Json.getString(property, "name")))
						.map(property -> Json.getString(property, "value")).findFirst().orElse(null);
	}

	static String recorded(String name) throws IOException {
		try (InputStream in = FinishTest.class.getResourceAsStream("/" + name)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}
}
