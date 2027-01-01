package com.kk.sbom;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.kk.sbom.json.Json;

/**
 * The SBOM page: one file that shows the SBOMs and their known faults in a browser. This class makes the data of the page.
 * {@code sbom-page.html} and {@code sbom-page.js} show it.
 */
final class SbomPage {

	private final ScanReport report;
	private final List<AcceptedFaults.Entry> entries;

	SbomPage(ScanReport report) throws IOException {
		this.report = report;
		entries = report.acceptedFaults() == null ? List.of() : AcceptedFaults.entries(report.acceptedFaults());
	}

	void write(Path file) throws IOException {
		List<Object> products = new ArrayList<>();
		for (Map.Entry<FinishedSbom, ScanReport.Result> result : report.results().entrySet()) {
			products.add(product(result.getKey(), result.getValue()));
		}
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("faultDataDate", report.date() == null ? null : report.date().toString());
		data.put("maximumAgeInDays", FaultData.MAXIMUM_AGE_IN_DAYS);
		data.put("products", products);
		// Other people write a part of the data. Without this, a text with an end tag would end the data in the page.
		String json = Json.stringify(data).replace("<", "\\u003c");
		// The data comes last, because a text in it can look like a marker.
		String page = resource("sbom-page.html").replace("{{script}}", resource("sbom-page.js")).replace("{{data}}", json);
		Files.createDirectories(file.toAbsolutePath().getParent());
		Files.writeString(file, page);
	}

	private Map<String, Object> product(FinishedSbom sbom, ScanReport.Result result) throws IOException {
		// The key is the name and the version of a library, as the scanner gives them.
		Map<String, List<Object>> faults = new LinkedHashMap<>();
		for (KnownFault fault : result.notAccepted()) {
			faults.computeIfAbsent(fault.library(), key -> new ArrayList<>()).add(fault(fault, null));
		}
		for (KnownFault fault : result.accepted()) {
			faults.computeIfAbsent(fault.library(), key -> new ArrayList<>()).add(fault(fault, entry(fault)));
		}
		List<Object> libraries = new ArrayList<>();
		Set<String> examined = new HashSet<>();
		for (FinishedSbom.Library library : sbom.libraries()) {
			PackageAddress.Identity identity = SbomEntry.identity(library.entry());
			String name = identity == null ? Json.getString(library.entry(), "name") : identity.publicName();
			String version = Json.getString(library.entry(), "version");
			// Without a library identity, the same name and version can be a different library.
			String key = identity == null ? null : name + " " + version;
			examined.add(key);
			Map<String, Object> json = new LinkedHashMap<>();
			json.put("name", name);
			json.put("version", version);
			json.put("license", license(library.entry()));
			json.put("inside", library.inside());
			json.put("own", library.own());
			json.put("notChecked", SbomEntry.property(library.entry(), SbomEntry.NO_PUBLIC_IDENTITY));
			json.put("faults", faults.getOrDefault(key, List.of()));
			libraries.add(json);
		}
		faults.keySet().removeAll(examined);
		if (!faults.isEmpty()) {
			throw new IOException(sbom.file() + ": the scanner found a known fault of " + String.join(", ", faults.keySet())
					+ ", but the SBOM does not contain this library");
		}
		Map<String, Object> product = new LinkedHashMap<>();
		product.put("name", sbom.product());
		product.put("version", sbom.version());
		product.put("numbers", ScanReport.numbers(sbom, result));
		product.put("libraries", libraries);
		return product;
	}

	/** @param entry why this is an accepted fault, or null */
	private static Map<String, Object> fault(KnownFault fault, AcceptedFaults.Entry entry) {
		Map<String, Object> accepted = null;
		if (entry != null) {
			accepted = new LinkedHashMap<>();
			accepted.put("reason", entry.reason());
			accepted.put("reviewDate", entry.reviewDate());
		}
		Map<String, Object> json = new LinkedHashMap<>();
		json.put("identifier", fault.identifier());
		json.put("summary", fault.summary());
		json.put("accepted", accepted);
		return json;
	}

	/** The entry of an accepted fault. If there is one for the GHSA identifier and one for the CVE number, the later date applies. */
	private AcceptedFaults.Entry entry(KnownFault fault) throws IOException {
		return entries.stream().filter(entry -> fault.ids().contains(entry.id()))
				.max(Comparator.comparing(AcceptedFaults.Entry::reviewDate)).orElseThrow(() -> new IOException(
						report.acceptedFaults() + " has no entry for the accepted fault " + fault.identifier()));
	}

	/** The licenses of a library in one line, or null if the SBOM has none. */
	private static String license(Object entry) {
		List<Object> licenses = Json.asList(Json.get(entry, "licenses"));
		return licenses == null ? null : licenses.stream().map(SbomPage::licenseName).collect(Collectors.joining(" / "));
	}

	private static String licenseName(Object license) {
		String expression = Json.getString(license, "expression");
		if (expression != null) {
			return expression;
		}
		String id = Json.getString(Json.get(license, "license"), "id");
		return id != null ? id : Json.getString(Json.get(license, "license"), "name");
	}

	private static String resource(String name) throws IOException {
		try (InputStream in = SbomPage.class.getResourceAsStream("/" + name)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}
}
