package com.kk.sbom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The fault data in the import kit. The scanner does not tell all of its problems with the exit code. With a
 * missing or damaged file for one ecosystem, osv-scanner 2.8.1 gave the exit code 1 if it found a fault in the
 * other ecosystem. The faults of the first one were missing in the result.
 */
class FaultDataTest extends ScanFixture {

	/** A product with a Maven library and an npm library. The scanner finds a fault. */
	@BeforeEach
	void aProductWithTwoEcosystems() throws IOException {
		identities("""
				{"bundles": [{"bundle": "org.apache.felix.webconsole", "version": "4.3.16", "contains": [
				  {"library": "pkg:npm/jquery@3.3.1"}]}]}""");
		assertEquals(0, finish(), err::toString);
		out.reset();
		answer(PRODUCT, 1, recorded(FAULTS), "could not load db for npm ecosystem\n");
	}

	@Test
	void completeFaultDataIsNoProblem() {
		assertEquals(4, scan(), err::toString);
	}

	@ParameterizedTest
	@ValueSource(strings = { "Maven", "npm" })
	void missingFaultDataIsAFailure(String ecosystem) throws IOException {
		Files.delete(faultData(ecosystem));

		assertEquals(1, scan());

		assertTrue(err.toString().contains("no fault data at " + faultData(ecosystem)), err::toString);
	}

	/** osv-scanner 2.8.1 gave the exit code 0 for a file with no entry. */
	@ParameterizedTest
	@ValueSource(strings = { "Maven", "npm" })
	void emptyFaultDataIsAFailure(String ecosystem) throws IOException {
		jar(faultData(ecosystem), Map.of());

		assertEquals(1, scan());

		assertTrue(err.toString().contains(faultData(ecosystem) + " is damaged: it contains no known fault"), err::toString);
	}

	@Test
	void anIncompleteFileIsAFailure() throws IOException {
		byte[] complete = Files.readAllBytes(faultData("Maven"));
		Files.write(faultData("Maven"), Arrays.copyOf(complete, complete.length / 2));

		assertEquals(1, scan());

		assertTrue(err.toString().contains(faultData("Maven") + " is damaged"), err::toString);
	}

	/** osv-scanner 2.8.1 ignored a damaged entry: the fault was missing, and neither the log nor the exit code told it. */
	@Test
	void aDamagedEntryIsAFailure() throws IOException {
		String fault = "{\"id\": \"GHSA-25qh-j22f-pwp8\"}";
		jar(faultData("Maven"), Map.of("GHSA-25qh-j22f-pwp8.json", fault));
		byte[] bytes = Files.readAllBytes(faultData("Maven"));
		int data = 30 + "GHSA-25qh-j22f-pwp8.json".getBytes(StandardCharsets.UTF_8).length;
		bytes[data + 5] ^= 0x10;
		Files.write(faultData("Maven"), bytes);

		assertEquals(1, scan());

		assertTrue(err.toString().contains(faultData("Maven") + " is damaged"), err::toString);
	}

	/** The npm data is large, so a project without browser libraries does not need it. */
	@Test
	void anEcosystemThatNoProductUsesNeedsNoFaultData() throws IOException {
		identities("{\"bundles\": []}");
		assertEquals(0, finish(), err::toString);
		answer(PRODUCT, 0, recorded(CLEAN), "");
		Files.delete(faultData("npm"));

		assertEquals(0, scan(), err::toString);
	}

	@ParameterizedTest
	@ValueSource(ints = { 0, 1, 45 })
	void theReportShowsTheDateOfTheFaultData(int age) throws IOException {
		LocalDate date = LocalDate.now().minusDays(age);
		date(date.toString());

		assertEquals(4, scan(), err::toString);

		assertEquals("Fault data of " + date, text().get(0));
		assertFalse(out.toString().contains("WARNING"), out::toString);
	}

	@Test
	void oldFaultDataGivesAWarningAndDoesNotChangeTheExitCode() throws IOException {
		LocalDate date = LocalDate.now().minusDays(46);
		date(date.toString());

		assertEquals(4, scan(), err::toString);

		assertEquals("Fault data of " + date, text().get(0));
		assertEquals("WARNING: the fault data is 46 days old, so newer known faults are missing in this report", text().get(1));

		out.reset();
		answer(PRODUCT, 0, recorded(CLEAN), "");
		assertEquals(0, scan(), err::toString);
		assertTrue(out.toString().contains("WARNING: the fault data is 46 days old"), out::toString);
	}

	/** The operator > of Windows PowerShell 5.1 writes UTF-16. */
	@Test
	void aDateInADifferentEncodingIsAMissingDate() throws IOException {
		Files.writeString(kit.resolve("fault-data-date.txt"), "\uFEFF" + LocalDate.now(), StandardCharsets.UTF_16LE);

		assertEquals(4, scan(), err::toString);

		assertEquals("Fault data of an unknown date", text().get(0));
	}

	@Test
	void aMissingDateGivesAWarning() throws IOException {
		Files.delete(kit.resolve("fault-data-date.txt"));

		assertEquals(4, scan(), err::toString);

		assertEquals("Fault data of an unknown date", text().get(0));
		assertEquals("WARNING: no date of the fault data in " + kit.resolve("fault-data-date.txt")
				+ ", so newer known faults can be missing in this report", text().get(1));
	}

	/** A date in the future would hide the age of the data. */
	@ParameterizedTest
	@ValueSource(strings = { "", "31.12.2026", "9999-01-01" })
	void aDateThatCannotBeCorrectIsAMissingDate(String text) throws IOException {
		date(text);

		assertEquals(4, scan(), err::toString);

		assertEquals("Fault data of an unknown date", text().get(0));
		assertTrue(text().get(1).startsWith("WARNING: no date of the fault data in "), out::toString);
	}
}
