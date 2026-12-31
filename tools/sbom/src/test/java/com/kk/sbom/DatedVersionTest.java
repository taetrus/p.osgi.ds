package com.kk.sbom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * A library whose version ends with a date, for example Jetty 9.4.58.v20250814. The fault data can give the last affected
 * version without this date, and osv-scanner 2.8.1 then does not report the fault. It missed CVE-2025-11143 in this way.
 * {@code osv-dated-versions.json} is its result for jetty-http 9.4.58 and jetty-xml 9.4.52, each with and without the date.
 */
class DatedVersionTest extends ScanFixture {

	private static final String DATED = "osv-dated-versions.json";

	@Test
	void aFaultWhoseLastAffectedVersionHasNoDateIsAKnownFault() throws IOException {
		product("jetty-http@9.4.58.v20250814", "jetty-xml@9.4.52.v20230823");
		answer(PRODUCT, 1, recorded(DATED), "");

		assertEquals(4, scan(), err::toString);

		assertEquals(List.of("GHSA-355h-qmc2-wpwf (CVE-2026-2332)", "GHSA-qh8g-58pp-2wxh (CVE-2024-6763)", "GHSA-wjpw-4j6x-6rwh (CVE-2025-11143)"),
				faults("org.eclipse.jetty:jetty-http 9.4.58.v20250814"));
		assertTrue(out.toString().contains("known faults: 3, accepted faults: 0, examined libraries: 8, "), out::toString);
	}

	@Test
	void theScannerGetsTheLibraryWithAndWithoutTheDate() throws IOException {
		product("jetty-http@9.4.58.v20250814");
		String before = Files.readString(output());
		answer(PRODUCT, 0, recorded(CLEAN), "");

		assertEquals(0, scan(), err::toString);

		String scanned = Files.readString(answers.resolve(PRODUCT + ".cdx.json.scanned"));
		assertTrue(scanned.contains("\"pkg:maven/org.eclipse.jetty/jetty-http@9.4.58.v20250814\""), scanned);
		assertTrue(scanned.contains("\"pkg:maven/org.eclipse.jetty/jetty-http@9.4.58\""), scanned);
		assertEquals(before, Files.readString(output()), "the SBOM must not change");
	}

	/** The entry GHSA-58qw-p7qm-5rvh says that 9.4.52.v20230823 has the fix. The scanner sorts 9.4.52 before it. */
	@Test
	void aFaultThatHasItsFixInTheVersionWithTheDateIsNotAKnownFault() throws IOException {
		product("jetty-xml@9.4.52.v20230823");
		answer(PRODUCT, 1, jettyXmlWithoutTheDate(), "");

		assertEquals(0, scan(), err::toString);

		assertFalse(out.toString().contains("GHSA-58qw-p7qm-5rvh"), out::toString);
	}

	@Test
	void aProductCanAlsoContainTheVersionWithoutTheDate() throws IOException {
		product("jetty-xml@9.4.52.v20230823", "jetty-xml@9.4.52");
		answer(PRODUCT, 1, jettyXmlWithoutTheDate(), "");

		assertEquals(4, scan(), err::toString);

		assertEquals(List.of("GHSA-58qw-p7qm-5rvh"), faults("org.eclipse.jetty:jetty-xml 9.4.52"));
		assertEquals(List.of(), faults("org.eclipse.jetty:jetty-xml 9.4.52.v20230823"));
	}

	@Test
	void eachOfTwoDatesOfOneVersionHasTheFault() throws IOException {
		product("jetty-http@9.4.58.v20250814", "jetty-http@9.4.58.v20250101");
		answer(PRODUCT, 1, recorded(DATED), "");

		assertEquals(4, scan(), err::toString);

		String fault = "GHSA-wjpw-4j6x-6rwh (CVE-2025-11143)";
		assertTrue(faults("org.eclipse.jetty:jetty-http 9.4.58.v20250814").contains(fault), out::toString);
		assertTrue(faults("org.eclipse.jetty:jetty-http 9.4.58.v20250101").contains(fault), out::toString);
	}

	/** The part of the recorded result for jetty-xml 9.4.52. */
	private static String jettyXmlWithoutTheDate() throws IOException {
		String result = recorded(DATED);
		int start = result.lastIndexOf("\"package\": {", result.indexOf("\"version\": \"9.4.52\""));
		return "{\"results\": [{\"packages\": [{" + result.substring(start);
	}

	/** Makes a product that contains these Jetty modules. */
	private void product(String... modules) throws IOException {
		identities("{\"bundles\": [{\"bundle\": \"org.apache.felix.webconsole\", \"version\": \"4.3.16\", \"contains\": ["
				+ String.join(", ", List.of(modules).stream()
						.map(module -> "{\"library\": \"pkg:maven/org.eclipse.jetty/" + module + "\"}").toList())
				+ "]}]}");
		assertEquals(0, finish(), err::toString);
		out.reset();
	}

	/** The identifiers of the known faults that the report shows for a library. */
	private List<String> faults(String library) {
		String start = "  known fault: " + library + ": ";
		return text().stream().filter(line -> line.startsWith(start)).map(line -> line.substring(start.length()))
				.map(line -> line.substring(0, line.indexOf(": "))).sorted().toList();
	}
}
