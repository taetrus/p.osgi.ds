package com.kk.sbom;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.kk.sbom.json.Json;

/** Changes the raw SBOM of the generator into the finished SBOM of one product. */
final class SbomFinisher {

	/** The property that keeps the name of the bundle, because the name field gets the Maven name. */
	private static final String BUNDLE_NAME = "osgi:bundle-symbolic-name";
	/** The property of a library that no scanner can examine. A person examined it, and the value is the reason. */
	private static final String NO_PUBLIC_IDENTITY = "sbom:no-public-identity";
	/** The property of a changed library whose identity comes from its own Maven details. */
	private static final String MODIFIED = "sbom:modified";

	private final ProjectConfig config;
	private final LibraryIdentities identities;
	private final ProductFolder productFolder;
	private final List<String> unidentified = new ArrayList<>();
	private final Set<String> needReview = new LinkedHashSet<>();
	private int libraries;
	private int ownBundles;

	SbomFinisher(ProjectConfig config, LibraryIdentities identities, ProductFolder productFolder) {
		this.config = config;
		this.identities = identities;
		this.productFolder = productFolder;
	}

	/** Changes the SBOM in place. The result is usable only if the two lists of problems are empty. */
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
			listClassPath(bundle);
			for (LibraryIdentities.Entry entry : entriesFor(bundleName, Json.getString(bundle, "version"))) {
				if (entry.self() != null) {
					identifyByEntry(bundle, entry.self());
				}
				for (LibraryIdentities.Library library : entry.contains()) {
					examineFiles(bundle, library);
					addHiddenLibrary(bundle, library);
				}
			}
			finishLibrary(bundle, bundleName.startsWith(config.ownBundlePrefix()));
			addProperty(bundle, BUNDLE_NAME, bundleName);
		}
	}

	int libraries() {
		return libraries;
	}

	int ownBundles() {
		return ownBundles;
	}

	/** Each bundle, and each jar inside a bundle, that has no library identity and that nobody reviewed. */
	List<String> unidentified() {
		return unidentified;
	}

	/** Each entry of the library identity file that a person must examine again, with the reason. */
	Set<String> needReview() {
		return needReview;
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

	/** Adds each jar on the class path that the generator did not list. It has the same form as an unidentified jar. */
	private void listClassPath(Map<String, Object> bundle) throws IOException {
		String bundleRef = Json.getString(bundle, "bom-ref");
		for (String jar : productFolder.classPath(bundleRef)) {
			String ref = bundleRef + "^" + jar;
			List<Object> inside = Json.asList(bundle.computeIfAbsent("components", key -> new ArrayList<>()));
			if (inside.stream().noneMatch(component -> ref.equals(Json.getString(component, "bom-ref")))) {
				Map<String, Object> component = new LinkedHashMap<>();
				component.put("type", "library");
				component.put("bom-ref", ref);
				component.put("name", jar);
				inside.add(component);
			}
		}
	}

	/** The entries for this version of the bundle. A new version can contain different libraries. */
	private List<LibraryIdentities.Entry> entriesFor(String bundle, String version) {
		List<LibraryIdentities.Entry> entries = identities.of(bundle);
		List<LibraryIdentities.Entry> sameVersion = entries.stream()
				.filter(entry -> entry.version() == null || entry.version().equals(version)).toList();
		if (sameVersion.isEmpty() && !entries.isEmpty()) {
			String reviewed = entries.stream().map(LibraryIdentities.Entry::version).collect(Collectors.joining(", "));
			needReview.add(bundle + ": the entry is for version " + reviewed + ", and the product contains version "
					+ version);
		}
		return sameVersion;
	}

	/** The generator compared the content with the public library, so an entry cannot change this identity. */
	private void identifyByEntry(Map<String, Object> bundle, LibraryIdentities.Library library) {
		PackageAddress.Identity identity = identityOf(bundle);
		if (identity == null || identity.equals(PackageAddress.identity(library.address()))) {
			describe(bundle, library);
			return;
		}
		needReview.add(Json.getString(bundle, "name") + ": the entry says that the bundle "
				+ (library.address() == null ? "has no public identity" : "is " + library.address())
				+ ", and the generator found " + Json.getString(bundle, "purl"));
	}

	/** A file that changed can be a different version of the library, although the bundle has the same version. */
	private void examineFiles(Map<String, Object> bundle, LibraryIdentities.Library library) throws IOException {
		for (Map.Entry<String, Object> file : library.files().entrySet()) {
			String place = Json.getString(bundle, "name") + ": the file " + file.getKey();
			for (String sha256 : productFolder.sha256(Json.getString(bundle, "bom-ref"), file.getKey())) {
				if (sha256 == null) {
					needReview.add(place + " is missing");
				} else if (!sha256.equalsIgnoreCase(Json.asString(file.getValue()))) {
					needReview.add(place + " changed, its SHA-256 is now " + sha256);
				}
			}
		}
	}

	/**
	 * Adds a library to the libraries inside a bundle. The generator lists each jar on the class path of the
	 * bundle. If it did not identify a jar that the entry names, this jar becomes the library.
	 */
	private static void addHiddenLibrary(Map<String, Object> bundle, LibraryIdentities.Library library) {
		List<Object> inside = Json.asList(bundle.computeIfAbsent("components", key -> new ArrayList<>()));
		PackageAddress.Identity identity = PackageAddress.identity(library.address());
		String bundleRef = Json.getString(bundle, "bom-ref") + "^";
		String ref = bundleRef + (identity != null ? library.address()
				: library.name() + (library.version() == null ? "" : "@" + library.version()));

		List<Object> components = inside.stream().filter(SbomFinisher::isUnidentified)
				.filter(jar -> library.files().keySet().stream()
						.anyMatch(file -> (bundleRef + file).equals(Json.getString(jar, "bom-ref"))))
				.toList();
		if (components.isEmpty()) {
			components = inside.stream().filter(component -> ref.equals(Json.getString(component, "bom-ref"))
					|| identity != null && identity.equals(identityOf(component))).toList();
		}
		if (components.isEmpty()) {
			Map<String, Object> component = new LinkedHashMap<>();
			component.put("type", "library");
			component.put("bom-ref", ref);
			inside.add(component);
			components = List.of(component);
		}
		components.forEach(component -> describe(Json.asObject(component), library));
	}

	private static void describe(Map<String, Object> component, LibraryIdentities.Library library) {
		// The generator can read a different group, version and ancestor from the jar.
		component.keySet().removeAll(List.of("group", "version", "pedigree"));
		component.put("name", library.name());
		if (library.version() != null) {
			component.put("version", library.version());
		}
		if (library.licenses() != null) {
			component.put("licenses", library.licenses());
		}
		if (library.address() != null) {
			component.put("purl", library.address());
		} else if (isUnidentified(component)) {
			addProperty(component, NO_PUBLIC_IDENTITY, library.noPublicIdentity());
		}
	}

	private static PackageAddress.Identity identityOf(Object component) {
		return PackageAddress.identity(Json.getString(component, "purl"));
	}

	/** A library is unidentified if it has no library identity and nobody wrote the reason for it. */
	private static boolean isUnidentified(Object component) {
		List<Object> properties = Json.asList(Json.get(component, "properties"));
		return identityOf(component) == null && (properties == null || properties.stream()
				.noneMatch(property -> NO_PUBLIC_IDENTITY.equals(Json.getString(property, "name"))));
	}

	/**
	 * Identifies a repacked library. The generator reads the Maven details in the jar and compares the jar with the
	 * public library of this name. If the content is different, it does not give the jar the name. It only writes
	 * the public library as the ancestor. If the library is not public, it writes no ancestor.
	 */
	private void identifyByMavenDetails(Map<String, Object> library) throws IOException {
		List<Object> ancestors = Json.asList(Json.get(library.get("pedigree"), "ancestors"));
		if (ancestors == null || ancestors.size() != 1 || identityOf(ancestors.get(0)) == null
				|| productFolder.countMavenDetails(Json.getString(library, "bom-ref")) != 1) {
			return;
		}
		library.put("purl", Json.getString(ancestors.get(0), "purl"));
		addProperty(library, MODIFIED, "The content is different from the public library. "
				+ "The library identity comes from its own Maven details.");
	}

	/** @param own tells if the project makes this bundle or jar */
	private void finishLibrary(Map<String, Object> library, boolean own) throws IOException {
		libraries++;
		library.computeIfPresent("purl", (key, purl) -> PackageAddress.withoutLocalFiles((String) purl));
		String name = Json.getString(library, "name");
		if (!own && isUnidentified(library)) {
			identifyByMavenDetails(library);
		}
		PackageAddress.Identity identity = identityOf(library);
		if (own) {
			ownBundles++;
			library.putIfAbsent("licenses", config.licenses());
		} else if (identity != null) {
			// Scanners compare these fields with the fault data, and not the package address.
			if (identity.group() != null) {
				library.put("group", identity.group());
			}
			library.put("name", identity.name());
			library.put("version", identity.version());
		} else if (isUnidentified(library)) {
			String version = Json.getString(library, "version");
			unidentified.add(name + (version == null ? "" : " " + version) + " (" + Json.getString(library, "bom-ref") + ")");
		}
		List<Object> hiddenLibraries = Json.asList(library.get("components"));
		if (hiddenLibraries != null) {
			for (Object component : hiddenLibraries) {
				finishLibrary(Json.asObject(component), own && isOwnJar(component));
			}
		}
	}

	/** The generator gives an unidentified jar inside a bundle the name of its path, for example lib/a.jar. */
	private boolean isOwnJar(Object component) {
		String path = Json.getString(component, "name");
		return isUnidentified(component)
				&& path.substring(path.lastIndexOf('/') + 1).startsWith(config.ownBundlePrefix());
	}

	private static void addProperty(Map<String, Object> component, String name, String value) {
		Map<String, Object> property = new LinkedHashMap<>();
		property.put("name", name);
		property.put("value", value);
		Json.asList(component.computeIfAbsent("properties", key -> new ArrayList<>())).add(property);
	}
}
