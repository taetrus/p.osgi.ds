package com.kk.sbom;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;

import com.kk.sbom.json.Json;

/**
 * The commands {@code scan} and {@code view}, tested only through the command line. {@code finish} makes the SBOM from the recorded
 * SBOM, and a small substitute program takes the place of the scanner. Its answers are recorded results of
 * osv-scanner 2.8.1.
 */
abstract class ScanFixture extends FinishFixture {

	static final String CLEAN = "osv-clean.json";
	static final String FAULTS = "osv-faults.json";

	static final boolean WINDOWS = File.separatorChar == '\\';

	Path kit;
	Path answers;
	Path report;
	Path accepted;

	@BeforeEach
	void kit() throws Exception {
		assertEquals(0, finish(), err::toString);
		out.reset();
		report = tmp.resolve("report/known-faults.xml");
		accepted = tmp.resolve("accepted-faults.toml");
		answers = Files.createDirectories(tmp.resolve("answers"));
		kit = Files.createDirectories(tmp.resolve("import kit"));
		date(LocalDate.now().toString());
		jar(faultData("Maven"), Map.of("GHSA-25qh-j22f-pwp8.json", "{}"));
		jar(faultData("npm"), Map.of("GHSA-6c3j-c64m-qhgq.json", "{}"));

		String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
		Path classes = Path.of(SubstituteScanner.class.getProtectionDomain().getCodeSource().getLocation().toURI());
		String start = "\"" + java + "\" -cp \"" + classes + "\" " + SubstituteScanner.class.getName() + " \"" + answers + "\" ";
		Files.writeString(scanner(), WINDOWS ? "@" + start + "%*\r\n" : "#!/bin/sh\nexec " + start + "\"$@\"\n");
		scanner().toFile().setExecutable(true);
	}

	Path scanner() {
		return kit.resolve(WINDOWS ? "osv-scanner.cmd" : "osv-scanner");
	}

	Path faultData(String ecosystem) {
		return kit.resolve("osv-scalibr").resolve(ecosystem).resolve("all.zip");
	}

	/** Writes the date of the fault data, as a command on Windows does it. */
	void date(String text) throws IOException {
		Files.writeString(kit.resolve("fault-data-date.txt"), text + "\r\n");
	}

	/** Prepares the answer of the scanner for the SBOM of a product, with an empty configuration. */
	void answer(String product, int exitCode, String result, String log) throws IOException {
		writeAnswer(product + ".cdx.json", exitCode, result, log);
	}

	/** Prepares the answer of the scanner if it gets the accepted faults file. */
	void answerWithAcceptedFaults(String product, int exitCode, String result) throws IOException {
		writeAnswer(product + ".cdx.json.accepted", exitCode, result, "");
	}

	private void writeAnswer(String name, int exitCode, String result, String log) throws IOException {
		Files.writeString(answers.resolve(name + ".exit"), String.valueOf(exitCode));
		Files.writeString(answers.resolve(name + ".result"), result);
		Files.writeString(answers.resolve(name + ".log"), log);
	}

	/** Writes the accepted faults file, and its location into the project configuration. */
	void acceptedFaults(String toml) throws IOException {
		Files.writeString(accepted, toml);
		String json = Files.readString(config);
		if (!json.contains("acceptedFaults")) {
			Files.writeString(config, json.replace("{\"ownBundlePrefix\"", "{\"acceptedFaults\": \"accepted-faults.toml\", \"ownBundlePrefix\""));
		}
	}

	/** The recorded faults without the one of jQuery. */
	static String withoutJquery(String result) {
		Object json = Json.parse(result);
		List<Object> packages = Json.asList(Json.get(Json.asList(Json.get(json, "results")).get(0), "packages"));
		packages.removeIf(entry -> "jquery".equals(Json.getString(Json.get(entry, "package"), "name")));
		return Json.stringify(json);
	}

	/** Scans the SBOM of the product. */
	int scan() {
		return scan(output());
	}

	int scan(Path sboms) {
		return run("scan", sboms.toString(), "--kit", kit.toString(), "--config", config.toString(), "-o", report.toString());
	}

	List<String> text() {
		return out.toString().lines().toList();
	}
}
