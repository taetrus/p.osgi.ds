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

/**
 * The command {@code scan}, tested only through the command line. {@code finish} makes the SBOM from the recorded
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

	@BeforeEach
	void kit() throws Exception {
		assertEquals(0, finish(), err::toString);
		out.reset();
		report = tmp.resolve("report/known-faults.xml");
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

	/** Prepares the answer of the scanner for the SBOM of a product. */
	void answer(String product, int exitCode, String result, String log) throws IOException {
		String sbom = product + ".cdx.json";
		Files.writeString(answers.resolve(sbom + ".exit"), String.valueOf(exitCode));
		Files.writeString(answers.resolve(sbom + ".result"), result);
		Files.writeString(answers.resolve(sbom + ".log"), log);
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
