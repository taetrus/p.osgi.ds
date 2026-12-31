package com.kk.sbom;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.kk.sbom.json.Json;

/**
 * The libraries of one SBOM whose version ends with a date, for example Jetty 9.4.58.v20250814. The fault data can give
 * the last affected version without this date. The scanner sorts our version after 9.4.58 and does not report the
 * fault. Thus the scanner gets each of these libraries two times, with and without the date.
 */
final class DatedVersions {

	private static final Pattern DATED = Pattern.compile("(pkg:maven/[^@]+@([^@?#]+))(\\.v\\d{8})(?:[?#].*)?");

	/** The entries without the date. The key is the name and the version in the result of the scanner. */
	private final Map<String, Object> shortEntries = new LinkedHashMap<>();
	private final Map<String, String> datedNames = new LinkedHashMap<>();

	void add(String purl) {
		Matcher dated = DATED.matcher(purl);
		if (dated.matches()) {
			PackageAddress.Identity library = PackageAddress.identity(purl);
			String shortName = library.group() + ":" + library.name() + " " + dated.group(2);
			shortEntries.put(shortName, Map.of("type", "library", "group", library.group(), "name", library.name(), "version",
					dated.group(2), "purl", dated.group(1)));
			datedNames.put(shortName, shortName + dated.group(3));
		}
	}

	boolean isEmpty() {
		return shortEntries.isEmpty();
	}

	/** A copy of the SBOM that also contains each library without the date. */
	Map<String, Object> addTo(Map<String, Object> sbom) {
		Map<String, Object> copy = new LinkedHashMap<>(sbom);
		List<Object> libraries = new ArrayList<>(Json.asList(sbom.get("components")));
		libraries.addAll(shortEntries.values());
		copy.put("components", libraries);
		return copy;
	}

	/** The name and the version with the date, or null if this is not an entry without the date. */
	String datedName(String nameAndVersion) {
		return datedNames.get(nameAndVersion);
	}

	/**
	 * Tells if an entry of the fault data names exactly this version as affected. Without this rule, a library that has
	 * the fix gets a known fault: the entry can say that 9.4.52.v20230823 has the fix, and 9.4.52 sorts before it.
	 *
	 * @param library the name and the version without the date
	 * @param affected what the entry tells about each library
	 */
	static boolean isNamed(Object library, List<Object> affected) {
		String version = Json.getString(library, "version");
		return affected.stream()
				.filter(entry -> Json.getString(library, "name").equals(Json.getString(Json.get(entry, "package"), "name")))
				.anyMatch(entry -> elements(entry, "versions").anyMatch(version::equals) || elements(entry, "ranges")
						.flatMap(range -> elements(range, "events"))
						.anyMatch(event -> version.equals(Json.getString(event, "last_affected"))));
	}

	private static Stream<Object> elements(Object json, String field) {
		List<Object> list = Json.asList(Json.get(json, field));
		return list == null ? Stream.empty() : list.stream();
	}
}
