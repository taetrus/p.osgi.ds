package com.kk.sbom;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.kk.sbom.json.Json;

/** The reviewed file that tells which libraries are inside which bundle, because the generator cannot see them. */
record LibraryIdentities(List<Entry> entries) {

	/** What a person found in one version of a bundle. The version is null for a bundle of the project itself. */
	record Entry(String bundle, String version, List<Library> contains) {
	}

	/**
	 * A library inside a bundle.
	 *
	 * @param version          the version, or null if nobody knows it. A public library always has one
	 * @param address          the package address of a public library, or null
	 * @param noPublicIdentity the reason why the library has no package address, or null for a public library
	 * @param licenses         the licenses in the format of an SBOM entry, or null
	 * @param files            the files of the library in the bundle, each with its SHA-256
	 */
	record Library(String name, String version, String address, String noPublicIdentity, List<Object> licenses,
			Map<String, Object> files) {
	}

	/**
	 * People write this file by hand. A mistake in an entry is a failure, because a check that does not run hides
	 * a library from the scanner. A wrong name of a bundle is not a failure: the products share the file, so an
	 * entry can be for a bundle of a different product.
	 */
	static LibraryIdentities read(Path file, String ownBundlePrefix) throws IOException {
		List<Object> bundles = Json.asList(JsonFile.read(file, "library identity file").get("bundles"));
		if (bundles == null) {
			throw new IOException(file + " needs a list with the name bundles");
		}
		List<Entry> entries = new ArrayList<>();
		for (Object bundle : bundles) {
			try {
				entries.add(entry(bundle, ownBundlePrefix));
			} catch (IllegalArgumentException e) {
				throw new IOException(file + ": " + e.getMessage(), e);
			}
		}
		return new LibraryIdentities(entries);
	}

	List<Entry> of(String bundle) {
		return entries.stream().filter(entry -> entry.bundle().equals(bundle)).toList();
	}

	private static Entry entry(Object json, String ownBundlePrefix) {
		checkFields(json, "bundle", "version", "contains");
		String bundle = Json.getString(json, "bundle");
		check(bundle != null, "there is an entry without the name of its bundle");
		// The version of our own bundle does not tell if a file in the bundle changed. Only the file tells it.
		boolean ownBundle = bundle.startsWith(ownBundlePrefix);
		String version = Json.getString(json, "version");
		check(version != null || ownBundle, "the entry for " + bundle + " needs a version");
		check(version == null || !ownBundle, "the entry for " + bundle
				+ " must not have a version, because the version of our own bundle changes with each build");
		List<Object> contains = Json.asList(Json.get(json, "contains"));
		check(contains != null && !contains.isEmpty(), "the entry for " + bundle + " contains no library");
		List<Library> libraries = new ArrayList<>();
		for (Object library : contains) {
			libraries.add(library(library, bundle, ownBundle));
		}
		return new Entry(bundle, version, libraries);
	}

	private static Library library(Object json, String bundle, boolean ownBundle) {
		String address = Json.getString(json, "library");
		String name = Json.getString(json, "name");
		String version = Json.getString(json, "version");
		String noPublicIdentity = Json.getString(json, "noPublicIdentity");
		if (noPublicIdentity == null) {
			checkFields(json, "library", "license", "files");
			PackageAddress.Identity identity = PackageAddress.identity(address);
			check(identity != null, "the entry for " + bundle + " has the library " + address
					+ ". Write pkg:maven/<group>/<name>@<version>, pkg:npm/<name>@<version> or pkg:npm/%40<scope>/<name>@<version>");
			name = identity.name();
			version = identity.version();
		} else {
			checkFields(json, "name", "version", "noPublicIdentity", "license", "files");
			check(name != null, "a library without a public identity in " + bundle + " needs a name");
			check(!noPublicIdentity.isBlank(), "the library " + name + " in " + bundle
					+ " needs a reason in noPublicIdentity");
		}
		Object license = Json.get(json, "license");
		List<Object> licenses = ProjectConfig.licenses(license);
		check(license == null || licenses != null,
				"the license of " + name + " in " + bundle + " needs one field: id (SPDX), name or expression");
		Object files = Json.get(json, "files");
		check(files == null ? !ownBundle : files instanceof Map<?, ?> map && !map.isEmpty(),
				"the files of " + name + " in " + bundle + " need the path and the SHA-256 of each file");
		return new Library(name, version, address, noPublicIdentity, licenses,
				files == null ? Map.of() : Json.asObject(files));
	}

	/** A field with a wrong name has no effect. For example, without "files" nobody compares the SHA-256. */
	private static void checkFields(Object json, String... names) {
		if (json instanceof Map<?, ?> map) {
			map.keySet().stream().filter(name -> !List.of(names).contains(name)).findFirst().ifPresent(name -> check(false,
					"unknown field " + name + " in " + Json.stringify(json) + ". The fields are " + String.join(", ", names)));
		}
	}

	private static void check(boolean condition, String problem) {
		if (!condition) {
			throw new IllegalArgumentException(problem);
		}
	}
}
