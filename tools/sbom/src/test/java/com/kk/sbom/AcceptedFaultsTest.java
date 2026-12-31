package com.kk.sbom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.kk.sbom.json.Json;

/** The accepted faults file of {@code scan}. The scanner applies the file, and the tool examines each entry. */
class AcceptedFaultsTest extends ScanFixture {

	private static final String ENTRY = """
			# The faults that we examined.

			[[IgnoredVulns]]
			id = "GHSA-6c3j-c64m-qhgq"
			effectiveUntil = 2027-06-30
			reason = "The page does not call jQuery.extend with data from a user."
			""";

	@Test
	void anAcceptedFaultDoesNotChangeTheExitCodeAndTheReportNamesIt() throws IOException {
		acceptedFaults(ENTRY);
		answer(PRODUCT, 1, recorded(FAULTS), "");
		answerWithAcceptedFaults(PRODUCT, 0, recorded(CLEAN));

		assertEquals(0, scan(), err::toString);

		assertTrue(text().contains(PRODUCT + " 1.0.0.202612310308: known faults: 0, accepted faults: 3, examined libraries: 6, "
				+ "not checked: 0"), out::toString);
		assertEquals(3, lines("  accepted fault: ").size(), out::toString);
		assertTrue(text().contains("  accepted fault: jquery 3.3.1: GHSA-6c3j-c64m-qhgq (CVE-2019-11358): "
				+ "XSS in jQuery as used in Drupal, Backdrop CMS, and other products"), out::toString);
	}

	@Test
	void theReportShowsWhichFaultsAreAcceptedAndWhichAreNot() throws IOException {
		acceptedFaults(ENTRY);
		answer(PRODUCT, 1, recorded(FAULTS), "");
		answerWithAcceptedFaults(PRODUCT, 1, withoutJquery(recorded(FAULTS)));

		assertEquals(4, scan(), err::toString);

		assertTrue(out.toString().contains("known faults: 2, accepted faults: 1, "), out::toString);
		assertEquals(1, lines("  accepted fault: jquery 3.3.1: GHSA-6c3j-c64m-qhgq").size(), out::toString);
		assertEquals(2, lines("  known fault: ch.qos.logback:logback-core 1.2.13: ").size(), out::toString);
		assertEquals(3, lines("  accepted fault: ").size() + lines("  known fault: ").size(), out::toString);
	}

	/** osv-scanner 2.8.1 accepts such an entry. Only its log tells that there is no reason. */
	@ParameterizedTest
	@ValueSource(strings = { "", "reason = \"\"", "reason = \"  \"" })
	void anEntryWithoutAReasonNeedsAReview(String reason) throws IOException {
		acceptedFaults("""
				[[IgnoredVulns]]
				id = "GHSA-6c3j-c64m-qhgq"
				effectiveUntil = 2027-06-30
				""" + reason);

		assertEquals(3, scan());

		assertEquals(List.of("GHSA-6c3j-c64m-qhgq has no reason"), entriesToCorrect());
		assertTrue(err.toString().contains("sbom: correct these entries of " + accepted + ":"), err::toString);
		assertFalse(Files.exists(answers.resolve("calls.txt")), "the scanner must not start");
		assertFalse(Files.exists(report));
	}

	/** Without a date, the decision stays for all time, and the scanner accepts this. */
	@Test
	void anEntryWithoutAReviewDateNeedsAReview() throws IOException {
		acceptedFaults("""
				[[IgnoredVulns]]
				id = "GHSA-6c3j-c64m-qhgq"
				reason = "The page does not call this function."
				""");

		assertEquals(3, scan());

		assertEquals(List.of("GHSA-6c3j-c64m-qhgq has no review date (effectiveUntil)"), entriesToCorrect());
	}

	@Test
	void eachIncompleteEntryIsNamed() throws IOException {
		acceptedFaults("[[IgnoredVulns]]\nid = \"CVE-2019-11358\"\n" + ENTRY + "[[IgnoredVulns]]\nid = \"CVE-2025-11226\"\n"
				+ "effectiveUntil = 2027-06-30 # six months\nreason = \"\"\n");

		assertEquals(3, scan());

		assertEquals(List.of("CVE-2019-11358 has no reason", "CVE-2019-11358 has no review date (effectiveUntil)",
				"CVE-2025-11226 has no reason"), entriesToCorrect());
	}

	/** The scanner tells that the date is over: the fault is in its result again. */
	@Test
	void afterTheReviewDateAnAcceptedFaultIsAKnownFaultAgain() throws IOException {
		acceptedFaults(ENTRY.replace("2027-06-30", "2026-06-30"));
		answer(PRODUCT, 1, recorded(FAULTS), "");
		answerWithAcceptedFaults(PRODUCT, 1, recorded(FAULTS));

		assertEquals(4, scan(), err::toString);

		assertTrue(out.toString().contains("known faults: 3, accepted faults: 0, "), out::toString);
		assertTrue(out.toString().contains("  known fault: jquery 3.3.1: GHSA-6c3j-c64m-qhgq (CVE-2019-11358)"), out::toString);
	}

	/**
	 * The tool refuses each line that it does not know, also if TOML permits it. If not, the tool and the scanner can
	 * understand the file in a different way. For example, [[PackageOverrides]] hides all faults of a library.
	 */
	@ParameterizedTest
	@ValueSource(strings = { "until = 2027-06-30", "Reason = \"text\"", "effectiveUntil = \"2027-06-30\"", "effectiveUntil = 30.06.2027",
			"reason = 'text'", "reason = \"text", "reason = \"\"\"text\"\"\"", "reason = \"text\" id = \"CVE-1\"", "[[PackageOverrides]]",
			"[IgnoredVulns]", "text" })
	void aLineThatTheToolDoesNotKnowIsAFailureWithTheNumberOfTheLine(String line) throws IOException {
		acceptedFaults("# A comment\n[[IgnoredVulns]]\n" + line + "\n");

		assertEquals(1, scan());

		assertTrue(err.toString().contains(accepted + ", line 3: "), err::toString);
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"id = \"CVE-1\" | line 1: write [[IgnoredVulns]] before the first id",
			"[[IgnoredVulns]];id = \"CVE-1\";id = \"CVE-2\" | line 3: the entry has two lines with id",
			"[[IgnoredVulns]];id = \"CVE-1\";effectiveUntil = 2027-02-30;reason = \"text\" | line 3: there is no date 2027-02-30",
			"[[IgnoredVulns]];id = \"CVE-1\";effectiveUntil = 0001-01-01;reason = \"text\" | line 3: the scanner reads 0001-01-01 as no date",
			"[[IgnoredVulns]];effectiveUntil = 2027-06-30;reason = \"text\" | there is an entry without an id",
			"[[IgnoredVulns]];id = \" \";effectiveUntil = 2027-06-30;reason = \"text\" | there is an entry without an id",
			"[[IgnoredVulns]];id = \"CVE-1\";[[IgnoredVulns]];id = \"CVE-1\" | there are two entries for CVE-1" })
	void aMistakeInTheFileIsAFailure(String lines, String message) throws IOException {
		acceptedFaults(lines.replace(";", "\n"));

		assertEquals(1, scan());

		assertTrue(err.toString().contains(accepted.toString()), err::toString);
		assertTrue(err.toString().contains(message), err::toString);
	}

	/** Without a message, somebody could think that the scan used the file. */
	@Test
	void aMissingFileIsAFailure() throws IOException {
		acceptedFaults(ENTRY);
		Files.delete(accepted);

		assertEquals(1, scan());

		assertTrue(err.toString().contains("no accepted faults file at " + accepted), err::toString);
	}

	/** An old editor on Windows can use a different encoding for a reason. */
	@Test
	void aFileThatIsNotInUtf8IsAFailureWithItsName() throws IOException {
		acceptedFaults(ENTRY);
		Files.writeString(accepted, "# Gr\u00fc\u00dfe", StandardCharsets.ISO_8859_1);

		assertEquals(1, scan());

		assertTrue(err.toString().contains(accepted + " is not in UTF-8"), err::toString);
	}

	private static String withoutJquery(String result) {
		Object json = Json.parse(result);
		List<Object> packages = Json.asList(Json.get(Json.asList(Json.get(json, "results")).get(0), "packages"));
		packages.removeIf(entry -> "jquery".equals(Json.getString(Json.get(entry, "package"), "name")));
		return Json.stringify(json);
	}

	/** The lines of the text report that start with these words. */
	private List<String> lines(String start) {
		return text().stream().filter(line -> line.startsWith(start)).toList();
	}

	private List<String> entriesToCorrect() {
		return err.toString().lines().filter(line -> line.startsWith("  - ")).map(line -> line.substring(4)).toList();
	}
}
