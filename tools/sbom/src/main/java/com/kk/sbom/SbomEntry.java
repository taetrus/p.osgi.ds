package com.kk.sbom;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.kk.sbom.json.Json;

/** What an entry of an SBOM tells about its library. The command {@code finish} writes it, and {@code scan} and {@code view} read it. */
final class SbomEntry {

	/** The property that keeps the name of the bundle, because the name field gets the Maven name. */
	static final String BUNDLE_NAME = "osgi:bundle-symbolic-name";
	/** The property of a library that no scanner can examine. A person examined it, and the value is the reason. */
	static final String NO_PUBLIC_IDENTITY = "sbom:no-public-identity";
	/** The property of a changed library whose identity comes from its own Maven details. */
	static final String MODIFIED = "sbom:modified";

	private SbomEntry() {
	}

	static PackageAddress.Identity identity(Object entry) {
		return PackageAddress.identity(Json.getString(entry, "purl"));
	}

	/** A library is unidentified if it has no library identity and nobody wrote the reason for it. */
	static boolean isUnidentified(Object entry) {
		return identity(entry) == null && property(entry, NO_PUBLIC_IDENTITY) == null;
	}

	/** The generator gives an unidentified jar inside a bundle the name of its path, for example lib/a.jar. */
	static boolean isOwnJar(Object entry, String ownBundlePrefix) {
		String path = Json.getString(entry, "name");
		return isUnidentified(entry) && path.substring(path.lastIndexOf('/') + 1).startsWith(ownBundlePrefix);
	}

	/** The name and the version for a message, and the place in the product. */
	static String describe(Object entry) {
		return nameAndVersion(entry) + " (" + Json.getString(entry, "bom-ref") + ")";
	}

	static String nameAndVersion(Object entry) {
		String version = Json.getString(entry, "version");
		return Json.getString(entry, "name") + (version == null ? "" : " " + version);
	}

	/** The value of a property, or null if the entry does not have it. */
	static String property(Object entry, String name) {
		List<Object> properties = Json.asList(Json.get(entry, "properties"));
		return properties == null ? null
				: properties.stream().filter(property -> name.equals(Json.getString(property, "name")))
						.map(property -> Json.getString(property, "value")).findFirst().orElse(null);
	}

	static void addProperty(Map<String, Object> entry, String name, String value) {
		Map<String, Object> property = new LinkedHashMap<>();
		property.put("name", name);
		property.put("value", value);
		Json.asList(entry.computeIfAbsent("properties", key -> new ArrayList<>())).add(property);
	}
}
