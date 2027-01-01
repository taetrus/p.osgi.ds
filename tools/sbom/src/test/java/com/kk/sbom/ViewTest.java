package com.kk.sbom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.kk.sbom.json.Json;

/**
 * The command {@code view}. The tests read the data of the SBOM page. The script of the page has its own tests, in
 * {@code src/test/js}.
 */
class ViewTest extends ScanFixture {

	private static final String DATA = "<script id=\"data\" type=\"application/json\">";

	private Path page;

	@BeforeEach
	void page() {
		page = tmp.resolve("pages/sbom-page.html");
	}

	@Test
	void thePageHasEachLibraryOfTheProduct() throws IOException {
		identities("""
				{"bundles": [{"bundle": "org.apache.felix.webconsole", "version": "4.3.16", "contains": [
				  {"library": "pkg:npm/jquery@3.3.1", "license": {"id": "MIT"}},
				  {"name": "jquery.cookies", "version": "2.2.0", "noPublicIdentity": "We found no npm package."}]}]}""");
		assertEquals(0, finish(), err::toString);
		answer(PRODUCT, 0, recorded(CLEAN), "");

		assertEquals(0, view(), err::toString);

		Object product = products().get(0);
		assertEquals("com.kk.pde.ds.product", Json.getString(product, "name"));
		assertEquals("1.0.0.202612310308", Json.getString(product, "version"));
		// 7 bundles, the two commonmark jars in the chatbot bundle, and the two libraries of the entry above.
		assertEquals(11, libraries(product).size());
		assertEquals("{\"name\":\"ch.qos.logback:logback-core\",\"version\":\"1.2.13\",\"license\":\"EPL-1.0 / LGPL-2.1-only\","
				+ "\"inside\":null,\"own\":false,\"notChecked\":null,\"faults\":[]}", library(product, "ch.qos.logback:logback-core"));
		assertEquals("{\"name\":\"com.kk.pde.ds.api\",\"version\":\"1.0.0.202612310308\",\"license\":\"MIT\",\"inside\":null,"
				+ "\"own\":true,\"notChecked\":null,\"faults\":[]}", library(product, "com.kk.pde.ds.api"));
		assertEquals("{\"name\":\"jquery\",\"version\":\"3.3.1\",\"license\":\"MIT\",\"inside\":\"org.apache.felix.webconsole\","
				+ "\"own\":false,\"notChecked\":null,\"faults\":[]}", library(product, "jquery"));
		assertEquals("{\"name\":\"jquery.cookies\",\"version\":\"2.2.0\",\"license\":null,\"inside\":\"org.apache.felix.webconsole\","
				+ "\"own\":false,\"notChecked\":\"We found no npm package.\",\"faults\":[]}", library(product, "jquery.cookies"));
		assertTrue(text().contains("Wrote " + page), out::toString);
	}

	/** The command {@code scan} is the check. It gives the exit code 4 for the same SBOM. */
	@Test
	void aKnownFaultIsOnThePageAndDoesNotChangeTheExitCode() throws IOException {
		withJquery();
		answer(PRODUCT, 1, recorded(FAULTS), "");

		assertEquals(0, view(), err::toString);

		Object logback = Json.parse(library(products().get(0), "ch.qos.logback:logback-core"));
		List<Object> faults = Json.asList(Json.get(logback, "faults"));
		assertEquals(2, faults.size());
		assertEquals("{\"identifier\":\"GHSA-25qh-j22f-pwp8 (CVE-2025-11226)\",\"summary\":\"QOS.CH logback-core is vulnerable to "
				+ "Arbitrary Code Execution through file processing\",\"accepted\":null}", Json.stringify(faults.get(0)));
		assertTrue(text().contains(PRODUCT + " 1.0.0.202612310308: known faults: 3, accepted faults: 0, examined libraries: 7, not checked: 0"), out::toString);
	}

	@Test
	void anAcceptedFaultHasItsReasonAndItsReviewDate() throws IOException {
		withJquery();
		acceptedFaults("""
				[[IgnoredVulns]]
				id = "GHSA-6c3j-c64m-qhgq"
				effectiveUntil = 2027-06-30
				reason = "The page does not call \\"extend\\" with data from C:\\\\temp."
				""");
		answer(PRODUCT, 1, recorded(FAULTS), "");
		answerWithAcceptedFaults(PRODUCT, 1, withoutJquery(recorded(FAULTS)));

		assertEquals(0, view(), err::toString);

		assertEquals("{\"reason\":\"The page does not call \\\"extend\\\" with data from C:\\\\temp.\",\"reviewDate\":\"2027-06-30\"}",
				accepted("jquery", 0));
		assertEquals("null", accepted("ch.qos.logback:logback-core", 0));
	}

	/** The scanner permits an entry with the CVE number, and a second entry for the same fault. The later date applies. */
	@Test
	void ofTwoEntriesForOneFaultThePageShowsTheOneThatApplies() throws IOException {
		withJquery();
		acceptedFaults("""
				[[IgnoredVulns]]
				id = "GHSA-6c3j-c64m-qhgq"
				effectiveUntil = 2027-03-31
				reason = "first"
				[[IgnoredVulns]]
				id = "CVE-2019-11358"
				effectiveUntil = 2027-06-30
				reason = "second"
				""");
		answer(PRODUCT, 1, recorded(FAULTS), "");
		answerWithAcceptedFaults(PRODUCT, 1, withoutJquery(recorded(FAULTS)));

		assertEquals(0, view(), err::toString);

		assertEquals("{\"reason\":\"second\",\"reviewDate\":\"2027-06-30\"}", accepted("jquery", 0));
	}

	/** The page compares these dates with the date on which a person opens it. */
	@Test
	void thePageHasTheDateOfTheFaultDataAndItsMaximumAge() throws IOException {
		answer(PRODUCT, 0, recorded(CLEAN), "");
		date("2026-12-31");

		assertEquals(0, view(), err::toString);

		assertEquals("2026-12-31", Json.getString(data(), "faultDataDate"));
		assertEquals("45", String.valueOf(Json.get(data(), "maximumAgeInDays")));
	}

	@Test
	void aMissingDateOfTheFaultDataIsNotADate() throws IOException {
		answer(PRODUCT, 0, recorded(CLEAN), "");
		Files.delete(kit.resolve("fault-data-date.txt"));

		assertEquals(0, view(), err::toString);

		assertTrue(Json.asObject(data()).containsKey("faultDataDate"));
		assertNull(Json.getString(data(), "faultDataDate"));
		assertTrue(out.toString().contains("WARNING: no date of the fault data"), out::toString);
	}

	/** The scanner and the tool then understand the file in a different way. */
	@Test
	void anAcceptedFaultWithoutAnEntryIsAFailure() throws IOException {
		withJquery();
		acceptedFaults("[[IgnoredVulns]]\nid = \"CVE-1\"\neffectiveUntil = 2027-06-30\nreason = \"text\"\n");
		answer(PRODUCT, 1, recorded(FAULTS), "");
		answerWithAcceptedFaults(PRODUCT, 1, withoutJquery(recorded(FAULTS)));

		assertEquals(1, view());

		assertTrue(err.toString().contains(accepted + " has no entry for the accepted fault GHSA-6c3j-c64m-qhgq (CVE-2019-11358)"), err::toString);
	}

	@Test
	void thePageOfAnEarlierRunDoesNotLookLikeTheResultOfARunThatFailed() throws IOException {
		answer(PRODUCT, 0, recorded(CLEAN), "");
		assertEquals(0, view(), err::toString);
		assertTrue(Files.exists(page));

		acceptedFaults("[[IgnoredVulns]]\nid = \"CVE-1\"\neffectiveUntil = 2027-06-30\n");

		assertEquals(3, view());
		assertTrue(err.toString().contains("CVE-1 has no reason"), err::toString);
		assertFalse(Files.exists(page));
	}

	@Test
	void aFolderForThePageIsAFailure() throws IOException {
		Files.createDirectories(page);

		assertEquals(1, view());

		assertTrue(err.toString().contains(page + " is a folder. Give the name of a file for the page"), err::toString);
	}

	@ParameterizedTest
	@ValueSource(strings = { "view", "view sboms --kit k --config c", "view sboms --kit k --config c -o p.html --open" })
	void aWrongCommandLinePrintsTheUsage(String line) {
		assertEquals(2, run(line.split(" ")));

		assertTrue(err.toString().contains("sbom view <sbom-or-folder>"), err::toString);
	}

	/** Other people write the summaries. Without this, the text would end the data, and a browser would run the script in it. */
	@Test
	void aSummaryCannotPutAScriptIntoThePage() throws IOException {
		withJquery();
		String summary = "XSS </script><script>alert(1)</script> <!-- {{data}}";
		answer(PRODUCT, 1, recorded(FAULTS).replace("XSS in jQuery as used in Drupal, Backdrop CMS, and other products", summary), "");

		assertEquals(0, view(), err::toString);

		Object jquery = Json.parse(library(products().get(0), "jquery"));
		assertEquals(summary, Json.getString(Json.asList(Json.get(jquery, "faults")).get(0), "summary"));
		assertFalse(Files.readString(page).contains("alert(1)</script>"));
	}

	@Test
	void eachSbomOfAFolderIsOnThePageWithItsVersion() throws IOException {
		Files.writeString(output().resolveSibling("z.cdx.json"), Files.readString(output()).replace("1.0.0.202612310308", "2.0.0"));
		answer(PRODUCT, 0, recorded(CLEAN), "");
		answer("z", 0, recorded(CLEAN), "");

		assertEquals(0, view(output().getParent()), err::toString);

		assertEquals(List.of("com.kk.pde.ds.product 1.0.0.202612310308", "com.kk.pde.ds.product 2.0.0"), products().stream()
				.map(product -> Json.getString(product, "name") + " " + Json.getString(product, "version")).toList());
	}

	/** The scanner writes the scope of an npm library and its name as one name. */
	@Test
	void aLibraryWithAScopeHasItsFault() throws IOException {
		identities("""
				{"bundles": [{"bundle": "org.apache.felix.webconsole", "version": "4.3.16", "contains": [
				  {"library": "pkg:npm/%40xterm/xterm@6.0.0"}]}]}""");
		assertEquals(0, finish(), err::toString);
		answer(PRODUCT, 1, recorded(FAULTS).replace("\"jquery\"", "\"@xterm/xterm\"").replace("\"3.3.1\"", "\"6.0.0\""), "");

		assertEquals(0, view(), err::toString);

		assertEquals("null", accepted("@xterm/xterm", 0));
	}

	/** A bundle with our prefix can have an entry that says that it is a public library. The scanner then examines it. */
	@Test
	void aBundleWithALibraryIdentityIsNotOurOwnBundle() throws IOException {
		Files.writeString(output(), Files.readString(output()).replace("pkg:p2/com.kk.pde.ds.api@1.0.0.202612310308?classifier=osgi.bundle",
				"pkg:maven/com.kk/com.kk.pde.ds.api@1.0.0.202612310308"));
		answer(PRODUCT, 0, recorded(CLEAN), "");

		assertEquals(0, view(), err::toString);

		assertTrue(out.toString().contains("examined libraries: 7, "), out::toString);
		assertTrue(library(products().get(0), "com.kk:com.kk.pde.ds.api").contains("\"own\":false"));
	}

	/** For example, two bundles contain org.apache.felix.utils. The scanner gives a fault of such a library one time. */
	@Test
	void aLibraryInTwoBundlesShowsItsFaultTwoTimesAndTheNumbersCountItOneTime() throws IOException {
		identities("""
				{"bundles": [
				  {"bundle": "org.apache.felix.webconsole", "version": "4.3.16", "contains": [{"library": "pkg:npm/jquery@3.3.1"}]},
				  {"bundle": "org.owasp.encoder", "version": "1.2.3", "contains": [{"library": "pkg:npm/jquery@3.3.1"}]}]}""");
		assertEquals(0, finish(), err::toString);
		answer(PRODUCT, 1, recorded(FAULTS), "");

		assertEquals(0, view(), err::toString);

		assertEquals(List.of(1, 1), numberOfFaults("jquery"));
		String numbers = "known faults: 3, accepted faults: 0, examined libraries: 8, not checked: 0";
		assertEquals(numbers, Json.getString(products().get(0), "numbers"));
		assertTrue(text().contains(PRODUCT + " 1.0.0.202612310308: " + numbers), out::toString);
	}

	/** The name and the version of such a library are not a library identity, so they can be the same by accident. */
	@Test
	void aLibraryThatIsNotCheckedDoesNotGetTheFaultsOfADifferentLibrary() throws IOException {
		identities("""
				{"bundles": [
				  {"bundle": "org.apache.felix.webconsole", "version": "4.3.16", "contains": [{"library": "pkg:npm/jquery@3.3.1"}]},
				  {"bundle": "org.owasp.encoder", "version": "1.2.3", "contains": [
				    {"name": "jquery", "version": "3.3.1", "noPublicIdentity": "It is a changed copy."}]}]}""");
		assertEquals(0, finish(), err::toString);
		answer(PRODUCT, 1, recorded(FAULTS), "");

		assertEquals(0, view(), err::toString);

		assertEquals(List.of(1, 0), numberOfFaults("jquery"));
	}

	/** Such a fault would not be on the page, and nobody would see that it is missing. */
	@Test
	void aFaultOfALibraryThatIsNotOnThePageIsAFailure() throws IOException {
		answer(PRODUCT, 1, recorded(FAULTS), "");

		assertEquals(1, view());

		assertTrue(err.toString().contains(output() + ": the scanner found a known fault of jquery 3.3.1, but the SBOM does not contain this library"), err::toString);
		assertFalse(Files.exists(page));
	}

	/** The recorded faults are in Logback and in jQuery, and the recorded SBOM does not contain jQuery. */
	private void withJquery() throws IOException {
		identities("""
				{"bundles": [{"bundle": "org.apache.felix.webconsole", "version": "4.3.16", "contains": [
				  {"library": "pkg:npm/jquery@3.3.1"}]}]}""");
		assertEquals(0, finish(), err::toString);
	}

	/** The number of faults of each library with this name. */
	private List<Integer> numberOfFaults(String name) throws IOException {
		return libraries(products().get(0)).stream().filter(library -> name.equals(Json.getString(library, "name")))
				.map(library -> Json.asList(Json.get(library, "faults")).size()).toList();
	}

	/** Why a fault of a library is an accepted fault. */
	private String accepted(String library, int fault) throws IOException {
		Object json = Json.parse(library(products().get(0), library));
		return Json.stringify(Json.get(Json.asList(Json.get(json, "faults")).get(fault), "accepted"));
	}

	private int view() {
		return view(output());
	}

	private int view(Path sboms) {
		return run("view", sboms.toString(), "--kit", kit.toString(), "--config", config.toString(), "-o", page.toString());
	}

	/** The data of the page, read as a browser does it: it ends at the first end tag. */
	private Object data() throws IOException {
		String html = Files.readString(page);
		int start = html.indexOf(DATA) + DATA.length();
		return Json.parse(html.substring(start, html.indexOf("</script", start)));
	}

	private List<Object> products() throws IOException {
		return Json.asList(Json.get(data(), "products"));
	}

	private static List<Object> libraries(Object product) {
		return Json.asList(Json.get(product, "libraries"));
	}

	private static String library(Object product, String name) {
		return libraries(product).stream().filter(library -> name.equals(Json.getString(library, "name"))).map(Json::stringify)
				.findFirst().orElse("no library " + name);
	}
}
