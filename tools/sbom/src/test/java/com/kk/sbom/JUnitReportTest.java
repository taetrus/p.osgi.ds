package com.kk.sbom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** The JUnit XML report of {@code scan}, for GitLab. */
class JUnitReportTest extends ScanFixture {

	@Test
	void eachKnownFaultIsAFailedTestCaseOfItsProduct() throws Exception {
		answer(PRODUCT, 1, recorded(FAULTS), "");

		assertEquals(4, scan(), err::toString);

		Element suite = elements("testsuite").get(0);
		assertEquals("3", suite.getAttribute("tests"));
		assertEquals("3", suite.getAttribute("failures"));
		assertEquals("0", suite.getAttribute("skipped"));
		List<Element> cases = elements("testcase");
		assertEquals(List.of("jquery 3.3.1: GHSA-6c3j-c64m-qhgq (CVE-2019-11358)",
				"ch.qos.logback:logback-core 1.2.13: GHSA-25qh-j22f-pwp8 (CVE-2025-11226)",
				"ch.qos.logback:logback-core 1.2.13: GHSA-6v67-2wr5-gvf4 (CVE-2024-12801)"),
				cases.stream().map(test -> test.getAttribute("name")).toList());
		// GitLab finds the same test in a different pipeline by these three names. Thus they must not contain the version
		// of the product, because each build has its own version.
		assertEquals("com.kk.pde.ds.product", suite.getAttribute("name"));
		assertEquals("com.kk.pde.ds.product", cases.get(0).getAttribute("classname"));
		assertEquals("product-version", elements("property").get(2).getAttribute("name"));
		assertEquals("1.0.0.202612310308", elements("property").get(2).getAttribute("value"));
		assertEquals("XSS in jQuery as used in Drupal, Backdrop CMS, and other products",
				elements("failure").get(0).getAttribute("message"));
		assertEquals(3, elements("failure").size());
	}

	@Test
	void aLibraryThatIsNotCheckedIsASkippedTestCase() throws Exception {
		identities("""
				{"bundles": [{"bundle": "org.apache.felix.webconsole", "version": "4.3.16", "contains": [
				  {"name": "jquery.cookies", "version": "2.2.0", "noPublicIdentity": "It has no npm <package> & no name."}]}]}""");
		assertEquals(0, finish(), err::toString);
		answer(PRODUCT, 0, recorded(CLEAN), "");

		assertEquals(0, scan(), err::toString);

		assertEquals("1", elements("testsuite").get(0).getAttribute("skipped"));
		assertEquals("jquery.cookies 2.2.0: not checked", elements("testcase").get(0).getAttribute("name"));
		assertEquals("It has no npm <package> & no name.", elements("skipped").get(0).getAttribute("message"));
	}

	@Test
	void theReportHasTheDateOfTheFaultDataAndTheWarning() throws Exception {
		answer(PRODUCT, 0, recorded(CLEAN), "");
		LocalDate date = LocalDate.now().minusDays(100);
		date(date.toString());

		assertEquals(0, scan(), err::toString);

		List<Element> properties = elements("property");
		assertEquals("fault-data-date", properties.get(0).getAttribute("name"));
		assertEquals(date.toString(), properties.get(0).getAttribute("value"));
		assertEquals("fault-data-warning", properties.get(3).getAttribute("name"));
		assertTrue(properties.get(3).getAttribute("value").contains("100 days old"));
	}

	@Test
	void anAcceptedFaultIsASkippedTestCase() throws Exception {
		acceptedFaults("[[IgnoredVulns]]\nid = \"CVE-1\"\neffectiveUntil = 2027-06-30\nreason = \"text\"\n");
		answer(PRODUCT, 1, recorded(FAULTS), "");
		answerWithAcceptedFaults(PRODUCT, 0, recorded(CLEAN));

		assertEquals(0, scan(), err::toString);

		assertEquals("accepted-faults", elements("property").get(1).getAttribute("name"));
		assertEquals("3", elements("property").get(1).getAttribute("value"));
		Element suite = elements("testsuite").get(0);
		assertEquals("3", suite.getAttribute("tests"));
		assertEquals("0", suite.getAttribute("failures"));
		assertEquals("3", suite.getAttribute("skipped"));
		assertEquals(3, elements("skipped").size());
		assertEquals("jquery 3.3.1: GHSA-6c3j-c64m-qhgq (CVE-2019-11358): accepted fault", elements("testcase").get(0).getAttribute("name"));
		assertEquals("XSS in jQuery as used in Drupal, Backdrop CMS, and other products",
				elements("skipped").get(0).getAttribute("message"));
	}

	@Test
	void eachSbomOfAFolderIsATestSuite() throws Exception {
		Files.copy(output(), output().resolveSibling("z.cdx.json"));
		answer(PRODUCT, 1, recorded(FAULTS), "");
		answer("z", 0, recorded(CLEAN), "");

		assertEquals(4, scan(output().getParent()), err::toString);

		assertEquals(List.of("3", "0"), elements("testsuite").stream().map(suite -> suite.getAttribute("tests")).toList());
	}

	/** Other people write the summaries. XML does not permit most control characters. */
	@Test
	void aSummaryWithControlCharactersGivesOneLineAndAValidReport() throws Exception {
		answer(PRODUCT, 1, recorded(FAULTS).replace("XSS in jQuery as used", "XSS in\\n\\u001b[31m<jQuery> as used"), "");

		assertEquals(4, scan(), err::toString);

		String summary = "XSS in [31m<jQuery> as used in Drupal, Backdrop CMS, and other products";
		assertEquals(summary, elements("failure").get(0).getAttribute("message"));
		assertTrue(text().contains("  known fault: jquery 3.3.1: GHSA-6c3j-c64m-qhgq (CVE-2019-11358): " + summary), out::toString);
	}

	@Test
	void theReportOfAnEarlierRunDoesNotLookLikeTheResultOfARunThatFailed() throws IOException {
		answer(PRODUCT, 0, recorded(CLEAN), "");
		assertEquals(0, scan(), err::toString);
		assertTrue(Files.exists(report));

		answer(PRODUCT, 127, recorded(CLEAN), "");
		assertEquals(1, scan());
		assertFalse(Files.exists(report));

		answer(PRODUCT, 0, recorded(CLEAN), "");
		assertEquals(0, scan(), err::toString);
		Files.delete(config);
		assertEquals(1, scan());
		assertFalse(Files.exists(report));
	}

	private List<Element> elements(String name) throws Exception {
		NodeList nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(report.toFile())
				.getElementsByTagName(name);
		List<Element> elements = new ArrayList<>();
		for (int i = 0; i < nodes.getLength(); i++) {
			elements.add((Element) nodes.item(i));
		}
		return elements;
	}
}
