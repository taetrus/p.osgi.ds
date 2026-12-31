package com.kk.sbom;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.kk.sbom.json.Json;

/** Changes the raw SBOM of the generator into the finished SBOM of one product. */
final class SbomFinisher {

	/** The property that keeps the name of the bundle, because the name field gets the Maven name. */
	private static final String BUNDLE_NAME = "osgi:bundle-symbolic-name";

	private final ProjectConfig config;
	private final List<String> unidentified = new ArrayList<>();
	private int libraries;
	private int ownBundles;

	SbomFinisher(ProjectConfig config) {
		this.config = config;
	}

	/** Changes the SBOM in place. The result is usable only if {@link #unidentified()} is empty. */
	void finish(Map<String, Object> sbom, String product) throws IOException {
		List<Object> components = Json.asList(sbom.get("components"));
		if (components == null || components.stream().allMatch(SbomFinisher::isData)) {
			throw new IOException("contains no library");
		}
		Map<String, Object> metadata = Json.asObject(sbom.get("metadata"));
		if (metadata == null) {
			throw new IOException("contains no metadata, so the generator did not make it");
		}
		metadata.put("component", subject(product, versionOf(product, components),
				Json.get(metadata.get("component"), "bom-ref")));
		removeData(sbom);
		for (Object component : components) {
			Map<String, Object> bundle = Json.asObject(component);
			String bundleName = Json.getString(bundle, "name");
			finishLibrary(bundle);
			keepBundleName(bundle, bundleName);
		}
	}

	int libraries() {
		return libraries;
	}

	int ownBundles() {
		return ownBundles;
	}

	/** Each bundle, and each hidden library, that has no library identity: name, version and file. */
	List<String> unidentified() {
		return unidentified;
	}

	/** The generator writes itself as the subject. The reference stays, because the dependencies use it. */
	private Map<String, Object> subject(String product, String version, Object ref) {
		Map<String, Object> subject = new LinkedHashMap<>();
		subject.put("type", "application");
		subject.put("bom-ref", ref);
		subject.put("name", product);
		subject.put("version", version);
		subject.put("licenses", config.licenses());
		return subject;
	}

	/** The p2 metadata of the product has the version. A bundle can have the same name as the product. */
	private static String versionOf(String product, List<Object> components) throws IOException {
		for (Object component : components) {
			if (isData(component) && product.equals(Json.getString(component, "name"))) {
				return Json.getString(component, "version");
			}
		}
		throw new IOException("does not describe the product " + product);
	}

	/** Entries of the type data are p2 metadata, not libraries. */
	private static boolean isData(Object component) {
		return "data".equals(Json.get(component, "type"));
	}

	/** Removes the p2 metadata, and each dependency that refers to it. */
	private static void removeData(Map<String, Object> sbom) {
		List<Object> components = Json.asList(sbom.get("components"));
		Set<Object> removed = components.stream().filter(SbomFinisher::isData)
				.map(component -> Json.get(component, "bom-ref")).collect(Collectors.toSet());
		components.removeIf(SbomFinisher::isData);
		List<Object> dependencies = Json.asList(sbom.get("dependencies"));
		if (dependencies == null) {
			return;
		}
		dependencies.removeIf(dependency -> removed.contains(Json.get(dependency, "ref")));
		for (Object dependency : dependencies) {
			List<Object> dependsOn = Json.asList(Json.get(dependency, "dependsOn"));
			if (dependsOn != null) {
				dependsOn.removeAll(removed);
			}
		}
	}

	private void finishLibrary(Map<String, Object> library) {
		libraries++;
		library.computeIfPresent("purl", (key, purl) -> PackageAddress.withoutLocalFiles((String) purl));
		String name = Json.getString(library, "name");
		PackageAddress.Maven maven = PackageAddress.maven(Json.getString(library, "purl"));
		if (name.startsWith(config.ownBundlePrefix())) {
			ownBundles++;
			library.putIfAbsent("licenses", config.licenses());
		} else if (maven != null) {
			// Scanners compare these fields with the fault data, and not the package address.
			library.put("group", maven.group());
			library.put("name", maven.name());
			library.put("version", maven.version());
		} else {
			unidentified.add(name + " " + Json.getString(library, "version") + " ("
					+ Json.getString(library, "bom-ref") + ")");
		}
		List<Object> hiddenLibraries = Json.asList(library.get("components"));
		if (hiddenLibraries != null) {
			hiddenLibraries.forEach(component -> finishLibrary(Json.asObject(component)));
		}
	}

	private static void keepBundleName(Map<String, Object> bundle, String bundleName) {
		Map<String, Object> property = new LinkedHashMap<>();
		property.put("name", BUNDLE_NAME);
		property.put("value", bundleName);
		Json.asList(bundle.computeIfAbsent("properties", key -> new ArrayList<>())).add(property);
	}
}
