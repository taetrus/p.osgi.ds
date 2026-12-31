package com.kk.sbom;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

	/** Each library of the SBOM, with the name and the version that the result of the scanner has for a Maven library. */
	private final Set<String> names = new HashSet<>();
	/** The entries without the date. The key is the name and the version in the result of the scanner. */
	private final Map<String, Object> shortEntries = new LinkedHashMap<>();
	private final Map<String, List<String>> datedNames = new LinkedHashMap<>();

	/** Adds a library of the SBOM. */
	void add(String purl) {
		PackageAddress.Identity library = PackageAddress.identity(purl);
		names.add(name(library, library.version()));
		Matcher dated = DATED.matcher(purl);
		if (dated.matches()) {
			String shortName = name(library, dated.group(2));
			shortEntries.put(shortName, Map.of("type", "library", "group", library.group(), "name", library.name(), "version",
					dated.group(2), "purl", dated.group(1)));
			datedNames.computeIfAbsent(shortName, name -> new ArrayList<>()).add(name(library, library.version()));
		}
	}

	private static String name(PackageAddress.Identity library, String version) {
		return library.group() + ":" + library.name() + " " + version;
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

	/** Tells if only {@link #addTo} added this library. The SBOM can also contain the version without the date. */
	boolean isOnlyAdded(String nameAndVersion) {
		return datedNames.containsKey(nameAndVersion) && !names.contains(nameAndVersion);
	}

	/** The libraries of the SBOM that have this name and version, and also a date. */
	List<String> datedNames(String nameAndVersion) {
		return datedNames.getOrDefault(nameAndVersion, List.of());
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
