package com.kk.sbom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The result of {@code scan}, and how it fails. */
class ScanTest extends ScanFixture {

	@Test
	void noKnownFault() throws IOException {
		answer(PRODUCT, 0, recorded(CLEAN), "");

		assertEquals(0, scan(), err::toString);

		assertTrue(text().contains(PRODUCT + " 1.0.0.202612310308: known faults: 0, accepted faults: 0, examined libraries: 6, not checked: 0"), out::toString);
	}

	@Test
	void eachKnownFaultHasItsLibraryItsVersionAndItsIdentifier() throws IOException {
		answer(PRODUCT, 1, recorded(FAULTS), "");

		assertEquals(4, scan(), err::toString);

		assertTrue(text().contains(PRODUCT + " 1.0.0.202612310308: known faults: 3, accepted faults: 0, examined libraries: 6, not checked: 0"), out::toString);
		assertTrue(text().contains("  known fault: ch.qos.logback:logback-core 1.2.13: GHSA-25qh-j22f-pwp8 (CVE-2025-11226): "
				+ "QOS.CH logback-core is vulnerable to Arbitrary Code Execution through file processing"), out::toString);
		assertTrue(out.toString().contains("  known fault: ch.qos.logback:logback-core 1.2.13: GHSA-6v67-2wr5-gvf4 (CVE-2024-12801)"), out::toString);
		assertTrue(out.toString().contains("  known fault: jquery 3.3.1: GHSA-6c3j-c64m-qhgq (CVE-2019-11358)"), out::toString);
	}

	/** The list of our bundles must not go to a public server. */
	@Test
	void theScannerRunsOfflineWithTheFaultDataOfTheKit() throws IOException {
		answer(PRODUCT, 0, recorded(CLEAN), "");

		assertEquals(0, scan(), err::toString);

		List<String> call = Files.readAllLines(answers.resolve("calls.txt"));
		assertTrue(call.contains("--offline"), call::toString);
		assertTrue(call.contains("data=" + kit), call::toString);
		assertTrue(call.contains(":" + output()), call::toString);
	}

	/**
	 * osv-scanner 2.8.1 also reads a file osv-scanner.toml next to the SBOM. In a test, such a file hid all faults
	 * of Logback, and the exit code did not tell this. An option for the file replaces it.
	 */
	@Test
	void aFileNextToTheSbomCannotHideAFault() throws IOException {
		answer(PRODUCT, 0, recorded(CLEAN), "");

		assertEquals(0, scan(), err::toString);

		assertTrue(Files.readAllLines(answers.resolve("calls.txt")).contains("config=[]"),
				() -> "the scanner must get an empty configuration");
	}

	/** With no fault data, osv-scanner 2.8.1 gave the exit code 127 and a result that looks clean. */
	@ParameterizedTest
	@ValueSource(ints = { 2, 126, 127, 128, 129, 130 })
	void anUnexpectedExitCodeOfTheScannerIsAFailureAlthoughItsTextLooksClean(int exitCode) throws IOException {
		answer(PRODUCT, exitCode, recorded(CLEAN), "Total 0 packages affected by 0 known vulnerabilities\nthe last line\n");

		assertEquals(1, scan());

		assertTrue(err.toString().contains(output() + ": the scanner gave the exit code " + exitCode), err::toString);
		assertTrue(err.toString().contains("the last line"), err::toString);
		assertEquals("", out.toString());
	}

	/** The scanner has found a fault, but the tool cannot tell which one. */
	@ParameterizedTest
	@ValueSource(strings = { "", "{\"results\": [", "[]", "{}", "{\"results\": []}", "{\"results\": 5}",
			"{\"results\": [{\"packages\": [{\"package\": {\"name\": \"jquery\"}}]}]}" })
	void aFaultWithoutAUsableResultIsAFailure(String result) throws IOException {
		answer(PRODUCT, 1, result, "");

		assertEquals(1, scan());

		assertTrue(err.toString().contains(output() + ": the scanner found a known fault, but"), err::toString);
	}

	@Test
	void aMissingScannerIsAFailure() throws IOException {
		Files.delete(scanner());

		assertEquals(1, scan());

		assertTrue(err.toString().contains("no scanner at " + kit.resolve("osv-scanner")), err::toString);
	}

	/** For example, the kit contains the scanner for a different system. */
	@Test
	void aScannerThatDoesNotStartIsAFailure() throws IOException {
		Files.delete(scanner());
		Files.writeString(kit.resolve(WINDOWS ? "osv-scanner.exe" : "osv-scanner"), "not a program");

		assertEquals(1, scan());

		assertTrue(err.toString().contains(output() + ": Cannot run program"), err::toString);
	}

	@Test
	void aMissingKitIsAFailure() throws IOException {
		Files.move(kit, tmp.resolve("other"));

		assertEquals(1, scan());

		assertTrue(err.toString().contains("no import kit at " + kit), err::toString);
	}

	/** The option -o of finish needs a folder, so a person can give one here too. */
	@Test
	void aFolderForTheReportIsAFailure() throws IOException {
		Files.createDirectories(report);

		assertEquals(1, scan());

		assertTrue(err.toString().contains(report + " is a folder"), err::toString);
		assertTrue(Files.isDirectory(report));
	}

	@ParameterizedTest
	@ValueSource(strings = { "scan", "scan sboms", "scan sboms extra --kit k --config c -o r.xml", "scan sboms --config c -o r.xml",
			"scan sboms --kit k -o r.xml", "scan sboms --kit k --config c", "scan sboms --config c -o r.xml --kit",
			"scan sboms --kit k --config c -o r.xml --online" })
	void aWrongCommandLinePrintsTheUsage(String line) {
		assertEquals(2, run(line.split(" ")));

		assertTrue(err.toString().contains("sbom scan <sbom-or-folder>"), err::toString);
	}
}
