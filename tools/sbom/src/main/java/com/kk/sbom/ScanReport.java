package com.kk.sbom;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;

/** The result of a scan: the known faults of each product, and the libraries that the scanner cannot examine. */
final class ScanReport {

	private final String date;
	/** Tells why the result can be old, or null. */
	private final String warning;
	private final Map<FinishedSbom, List<KnownFault>> results = new LinkedHashMap<>();

	ScanReport(FaultData faultData) throws IOException {
		LocalDate dateOfData = faultData.date();
		date = dateOfData == null ? "an unknown date" : dateOfData.toString();
		warning = faultData.warning();
	}

	void add(FinishedSbom sbom, List<KnownFault> faults) {
		results.put(sbom, faults);
	}

	boolean hasFaults() {
		return results.values().stream().anyMatch(faults -> !faults.isEmpty());
	}

	void print(PrintStream out) {
		out.println("Fault data of " + date);
		if (warning != null) {
			out.println("WARNING: " + warning);
		}
		results.forEach((sbom, faults) -> {
			out.println(sbom.productAndVersion() + ": known faults: " + faults.size() + ", examined libraries: "
					+ sbom.examined() + ", not checked: " + sbom.notChecked().size());
			faults.forEach(fault -> out.println("  known fault: " + fault.library() + ": " + fault.identifier()
					+ (fault.summary().isEmpty() ? "" : ": " + fault.summary())));
			sbom.notChecked()
					.forEach(library -> out.println("  not checked: " + library.library() + ": " + library.reason()));
		});
	}

	/**
	 * Writes the report in the JUnit XML format. A known fault is a failed test case, and a library that is not checked
	 * is a skipped one.
	 */
	void writeJUnit(Path file) throws IOException {
		Files.createDirectories(file.toAbsolutePath().getParent());
		try (OutputStream out = Files.newOutputStream(file)) {
			XMLStreamWriter xml = XMLOutputFactory.newInstance().createXMLStreamWriter(out, "UTF-8");
			xml.writeStartDocument("UTF-8", "1.0");
			start(xml, "testsuites");
			for (Map.Entry<FinishedSbom, List<KnownFault>> result : results.entrySet()) {
				writeSuite(xml, result.getKey(), result.getValue());
			}
			xml.writeEndElement();
			xml.writeEndDocument();
			xml.close();
		} catch (XMLStreamException e) {
			throw new IOException("cannot write " + file + ": " + e.getMessage(), e);
		}
	}

	private void writeSuite(XMLStreamWriter xml, FinishedSbom sbom, List<KnownFault> faults) throws XMLStreamException {
		int notChecked = sbom.notChecked().size();
		start(xml, "testsuite", "name", sbom.productAndVersion(), "tests", String.valueOf(faults.size() + notChecked),
				"failures", String.valueOf(faults.size()), "errors", "0", "skipped", String.valueOf(notChecked));
		start(xml, "properties");
		writeProperty(xml, "fault-data-date", date);
		if (warning != null) {
			writeProperty(xml, "fault-data-warning", warning);
		}
		xml.writeEndElement();
		for (KnownFault fault : faults) {
			writeTestCase(xml, sbom, fault.library() + ": " + fault.identifier(), "failure", fault.summary());
		}
		for (FinishedSbom.NotChecked library : sbom.notChecked()) {
			writeTestCase(xml, sbom, library.library() + ": not checked", "skipped", library.reason());
		}
		xml.writeEndElement();
	}

	private static void writeProperty(XMLStreamWriter xml, String name, String value) throws XMLStreamException {
		start(xml, "property", "name", name, "value", value);
		xml.writeEndElement();
	}

	private static void writeTestCase(XMLStreamWriter xml, FinishedSbom sbom, String name, String result, String message)
			throws XMLStreamException {
		start(xml, "testcase", "classname", sbom.product(), "name", name);
		start(xml, result, "message", message);
		xml.writeEndElement();
		xml.writeEndElement();
	}

	/** Starts an element on a new line. */
	private static void start(XMLStreamWriter xml, String element, String... attributes) throws XMLStreamException {
		xml.writeCharacters("\n");
		xml.writeStartElement(element);
		for (int i = 0; i < attributes.length; i += 2) {
			xml.writeAttribute(attributes[i], attributes[i + 1]);
		}
	}
}
