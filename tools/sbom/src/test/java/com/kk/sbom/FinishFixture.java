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
		Files.createDirectories(tmp.resolve("products").resolve(PRODUCT));
	}

	/** Changes the recorded SBOM. */
	void raw(UnaryOperator<String> change) throws IOException {
		String text = Files.readString(raw);
		String changed = change.apply(text);
		assertNotEquals(text, changed);
		Files.writeString(raw, changed);
	}

	/** Puts a bundle into the Windows folder of the product. */
	void windows(String bundle, Map<String, String> files) throws IOException {
		jar(tmp.resolve("products").resolve(PRODUCT).resolve("win32/win32/x86_64").resolve(bundle), files);
	}

	/** Puts a bundle into the macOS folder of the product. */
	void mac(String bundle, Map<String, String> files) throws IOException {
		jar(tmp.resolve("products").resolve(PRODUCT).resolve("macosx/cocoa/x86_64/Eclipse.app/Contents/Eclipse")
				.resolve(bundle), files);
	}

	private static void jar(Path file, Map<String, String> files) throws IOException {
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

	static String recorded(String name) throws IOException {
		try (InputStream in = FinishFixture.class.getResourceAsStream("/" + name)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}
}
