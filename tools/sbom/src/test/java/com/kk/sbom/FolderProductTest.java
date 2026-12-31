package com.kk.sbom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import com.kk.sbom.json.Json;

/**
 * The full path with the real generator and a real product: all bundles of {@code folder-product} come from a
 * folder. Build that product first ({@code folder-product/pom.xml}), then give its folder to this test:
 * {@code -Dfolder.product=folder-product}. Without this property, the test does not run. The tests of the scan also
 * need the real scanner and the fault data: {@code -Dimport.kit=<folder>}.
 */
@EnabledIfSystemProperty(named = "folder.product", matches = ".+")
class FolderProductTest extends FinishFixture {

	private final Path project = Path.of(System.getProperty("folder.product", ""));
	private final Path target = project.resolve("product/target");

	@Test
	void eachBundleHasTheExpectedState() throws IOException {
		assertEquals(0, finishFolderProduct(project.resolve("sbom/project.json")), err::toString);

		String text = Files.readString(tmp.resolve("sbom/folder.product.cdx.json"));
		assertEquals(List.of("com.example.app own", "com.vendor.client not public", "com.vendor.driver not public",
				"com.vendor.sdk not public", "commons-fileupload 1.5", "commons-io 2.11.0 modified",
				"org.apache.felix.http.servlet-api 1.2.0", "org.eclipse.osgi 3.23.0", "encoder 1.2.3"),
				states(Json.parse(text)));
		assertFalse(text.contains("file:"), text);
	}

	@Test
	void withoutAnEntryEachUnidentifiedBundleIsNamed() throws IOException {
		Files.writeString(config, Files.readString(project.resolve("sbom/project.json")));

		assertEquals(3, finishFolderProduct(config));

		assertEquals(List.of("com.vendor.client 3.1.4 (plugins/com.vendor.client_3.1.4.jar)",
				"com.vendor.driver 7.0.0 (plugins/com.vendor.driver_7.0.0)",
				"com.vendor.sdk 4.2.0 (plugins/com.vendor.sdk_4.2.0.jar)",
				"org.eclipse.osgi 3.23.0.v20250228-0640 (plugins/org.eclipse.osgi_3.23.0.v20250228-0640.jar)",
				"org.owasp.encoder 1.2.3 (plugins/org.owasp.encoder_1.2.3.jar)"), unidentified());
	}

	@Test
	@EnabledIfSystemProperty(named = "import.kit", matches = ".+")
	void theScanFindsTheKnownFaultsAndTheBundlesThatItDoesNotCheck() {
		String projectConfig = project.resolve("sbom/project.json").toString();
		assertEquals(0, finishFolderProduct(Path.of(projectConfig)), err::toString);
		out.reset();

		assertEquals(4, run("scan", tmp.resolve("sbom").toString(), "--kit", System.getProperty("import.kit"), "--config",
				projectConfig, "-o", tmp.resolve("known-faults.xml").toString()), err::toString);

		assertEquals(List.of("  not checked: com.vendor.client 3.1.4: A vendor sells it. Its Maven details name a library that is not public.",
				"  not checked: com.vendor.driver 7.0.0: A vendor sells it.", "  not checked: com.vendor.sdk 4.2.0: A vendor sells it."),
				out.toString().lines().filter(line -> line.startsWith("  not checked: ")).sorted().toList());
		// One of the two bundles is a repacked jar. Do not compare the number of faults, because the fault data changes.
		assertTrue(out.toString().contains("  known fault: commons-fileupload:commons-fileupload 1.5: "), out::toString);
		assertTrue(out.toString().contains("  known fault: commons-io:commons-io 2.11.0: "), out::toString);
	}

	/** The scanner applies the accepted faults file and decides when an entry ends. The tool does not compare the date. */
	@Test
	@EnabledIfSystemProperty(named = "import.kit", matches = ".+")
	void theScannerAcceptsAFaultOnlyUntilItsReviewDate() throws IOException {
		assertEquals(0, finishFolderProduct(project.resolve("sbom/project.json")), err::toString);
		out.reset();
		Files.writeString(config, Files.readString(project.resolve("sbom/project.json")).replaceFirst("\\{",
				"{ \"acceptedFaults\": \"accepted-faults.toml\","));
		Files.writeString(tmp.resolve("accepted-faults.toml"), acceptedFault("CVE-2025-48976", LocalDate.now().plusDays(2))
				+ acceptedFault("CVE-2024-47554", LocalDate.now().minusDays(1)));

		assertEquals(4, run("scan", tmp.resolve("sbom").toString(), "--kit", System.getProperty("import.kit"), "--config",
				config.toString(), "-o", tmp.resolve("known-faults.xml").toString()), err::toString);

		assertTrue(out.toString().contains(", accepted faults: 1, "), out::toString);
		assertEquals(List.of("CVE-2025-48976"), cves("  accepted fault: "), out::toString);
		assertTrue(cves("  known fault: ").contains("CVE-2024-47554"), out::toString);
		assertFalse(cves("  known fault: ").contains("CVE-2025-48976"), out::toString);
	}

	/** The CVE numbers in the lines of the report with this start. */
	private List<String> cves(String start) {
		return out.toString().lines().filter(line -> line.startsWith(start))
				.map(line -> line.replaceFirst(".*?\\((CVE-[-0-9]+)\\).*", "$1")).toList();
	}

	private static String acceptedFault(String id, LocalDate reviewDate) {
		return "[[IgnoredVulns]]\nid = \"" + id + "\"\neffectiveUntil = " + reviewDate + "\nreason = \"A test\"\n";
	}

	private int finishFolderProduct(Path projectConfig) {
		return run("finish", target.resolve("sbom-raw/folder-product-product.json").toString(),
				target.resolve("products/folder.product").toString(), "--config", projectConfig.toString(), "-o",
				tmp.resolve("sbom").toString());
	}
}
