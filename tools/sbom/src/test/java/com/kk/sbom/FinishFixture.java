package com.kk.sbom;

import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;

import com.kk.sbom.json.Json;

/**
 * The command {@code finish}, tested only through the command line: arguments and files go in, and the
 * exit code, the finished SBOM and the text come out. {@code raw-sbom.json} is an SBOM that the generator
 * made on macOS, cut down to 7 bundles. Its local paths were replaced with a Windows path by hand.
 */
abstract class FinishFixture {

	static final String PRODUCT = "com.kk.pde.ds.product";

	@TempDir
	Path tmp;

	final ByteArrayOutputStream out = new ByteArrayOutputStream();
	final ByteArrayOutputStream err = new ByteArrayOutputStream();

	Path raw;
	Path config;
	Path identities;

	@BeforeEach
	void project() throws IOException {
		raw = Files.writeString(tmp.resolve("distribution.json"), recorded("raw-sbom.json"));
		config = Files.writeString(tmp.resolve("project.json"),
				"{\"ownBundlePrefix\": \"com.kk.pde.ds.\", \"license\": {\"id\": \"MIT\"}, \"libraryIdentities\": \"library-identities.json\"}");
		identities = Files.writeString(tmp.resolve("library-identities.json"), "{\"bundles\": []}");
		theProductFolderContainsTheBundles();
	}

	/** Puts an empty bundle into the Windows folder of the product for each bundle of the raw SBOM. */
	void theProductFolderContainsTheBundles() throws IOException {
		for (Object component : Json.asList(Json.get(Json.parse(Files.readString(raw)), "components"))) {
			if ("library".equals(Json.getString(component, "type"))) {
				windows(Json.getString(component, "bom-ref"), Map.of());
			}
		}
	}

	/** Changes the recorded SBOM. */
	void raw(UnaryOperator<String> change) throws IOException {
		String text = Files.readString(raw);
		String changed = change.apply(text);
		assertNotEquals(text, changed);
		Files.writeString(raw, changed);
	}

	void identities(String json) throws IOException {
		Files.writeString(identities, json);
	}

	/** Puts a bundle into the Windows folder of the product. */
	void windows(String bundle, Map<String, String> files) throws IOException {
		jar(windows(bundle), files);
	}

	/** The place of a bundle in the Windows folder of the product. */
	Path windows(String bundle) {
		return tmp.resolve("products").resolve(PRODUCT).resolve("win32/win32/x86_64").resolve(bundle);
	}

	/** Puts a bundle into the macOS folder of the product. */
	void mac(String bundle, Map<String, String> files) throws IOException {
		jar(tmp.resolve("products").resolve(PRODUCT).resolve("macosx/cocoa/x86_64/Eclipse.app/Contents/Eclipse")
				.resolve(bundle), files);
	}

	static void jar(Path file, Map<String, String> files) throws IOException {
		Files.createDirectories(file.getParent());
		try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
			for (Map.Entry<String, String> entry : files.entrySet()) {
				zip.putNextEntry(new ZipEntry(entry.getKey()));
				zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
			}
		}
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

	/** The state of each bundle of a finished SBOM, with the name and the version for a scanner. */
	static List<String> states(Object sbom) {
		return Json.asList(Json.get(sbom, "components")).stream().map(bundle -> {
			String name = Json.getString(bundle, "name");
			if (property(bundle, "sbom:no-public-identity") != null) {
				return name + " not public";
			}
			return Json.getString(bundle, "purl").startsWith("pkg:p2/") ? name + " own"
					: name + " " + Json.getString(bundle, "version")
							+ (property(bundle, "sbom:modified") == null ? "" : " modified");
		}).toList();
	}

	/** The bundles that the message names. */
	List<String> unidentified() {
		return err.toString().lines().filter(line -> line.startsWith("  - ")).map(line -> line.substring(4)).toList();
	}

	static String recorded(String name) throws IOException {
		try (InputStream in = FinishFixture.class.getResourceAsStream("/" + name)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}
}
