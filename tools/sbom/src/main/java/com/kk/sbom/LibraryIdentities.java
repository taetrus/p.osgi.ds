package com.kk.sbom;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.kk.sbom.json.Json;

/** The reviewed file that tells which library a bundle is or contains, if the generator cannot see it. */
record LibraryIdentities(List<Entry> entries) {

	/**
	 * What a person found in one version of a bundle.
	 *
	 * @param version  the version of the bundle, or null for a bundle of the project itself
	 * @param self     the library that the bundle is, or null if the entry does not tell it
	 * @param contains the libraries inside the bundle
	 */
	record Entry(String bundle, String version, Library self, List<Library> contains) {

		private boolean hasTheSameBundle(Entry other) {
			return bundle.equals(other.bundle) && Objects.equals(version, other.version);
		}
	}

	/**
	 * A library: a bundle, or a library inside a bundle.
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
				Entry entry = entry(bundle, ownBundlePrefix);
				check(entries.stream().noneMatch(entry::hasTheSameBundle), "there are two entries for " + entry.bundle()
						+ (entry.version() == null ? "" : " " + entry.version()));
				entries.add(entry);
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
		checkFields(json, "bundle", "version", "is", "noPublicIdentity", "license", "contains");
		String bundle = Json.getString(json, "bundle");
		check(bundle != null, "there is an entry without the name of its bundle");
		// The version of our own bundle does not tell if a file in the bundle changed. Only the file tells it.
		boolean ownBundle = bundle.startsWith(ownBundlePrefix);
		String version = Json.getString(json, "version");
		check(version != null || ownBundle, "the entry for " + bundle + " needs a version");
		check(version == null || !ownBundle, "the entry for " + bundle
				+ " must not have a version, because the version of our own bundle changes with each build");
		Library self = self(json, bundle, version, ownBundle);
		List<Library> libraries = new ArrayList<>();
		if (Json.get(json, "contains") != null) {
			List<Object> contains = Json.asList(Json.get(json, "contains"));
			check(contains != null && !contains.isEmpty(), "the entry for " + bundle + " contains no library");
			for (Object library : contains) {
				libraries.add(library(library, bundle, ownBundle));
			}
		}
		check(self != null || !libraries.isEmpty(), "the entry for " + bundle + " needs is, noPublicIdentity or contains");
		check(self != null || Json.get(json, "license") == null,
				"the entry for " + bundle + " has a license, but not is or noPublicIdentity");
		return new Entry(bundle, version, self, libraries);
	}

	private static Library self(Object json, String bundle, String version, boolean ownBundle) {
		boolean isPublic = Json.get(json, "is") != null;
		boolean isNotPublic = Json.get(json, "noPublicIdentity") != null;
		if (!isPublic && !isNotPublic) {
			return null;
		}
		check(!ownBundle, "the entry for " + bundle
				+ " must have only contains, because our own bundles need no library identity");
		check(!isPublic || !isNotPublic, "the entry for " + bundle + " has is and noPublicIdentity. Write one of them");
		return isPublic ? publicLibrary(json, Json.getString(json, "is"), bundle, ownBundle)
				: new Library(bundle, version, null, reason(json, "the entry for " + bundle), licenses(json, bundle, bundle),
						Map.of());
	}

	private static Library library(Object json, String bundle, boolean ownBundle) {
		String name = Json.getString(json, "name");
		if (Json.get(json, "noPublicIdentity") == null) {
			checkFields(json, "library", "license", "files");
			return publicLibrary(json, Json.getString(json, "library"), bundle, ownBundle);
		}
		checkFields(json, "name", "version", "noPublicIdentity", "license", "files");
		check(name != null, "a library without a public identity in " + bundle + " needs a name");
		return new Library(name, Json.getString(json, "version"), null,
				reason(json, "the library " + name + " in " + bundle), licenses(json, name, bundle),
				files(json, name, bundle, ownBundle));
	}

	private static String reason(Object json, String place) {
		check(Json.get(json, "noPublicIdentity") instanceof String reason && !reason.isBlank(),
				place + " needs a reason in noPublicIdentity");
		return Json.getString(json, "noPublicIdentity");
	}

	private static Library publicLibrary(Object json, String address, String bundle, boolean ownBundle) {
		PackageAddress.Identity identity = PackageAddress.identity(address);
		check(identity != null, "the entry for " + bundle + " has the library " + address
				+ ". Write pkg:maven/<group>/<name>@<version>, pkg:npm/<name>@<version> or pkg:npm/%40<scope>/<name>@<version>");
		return new Library(identity.name(), identity.version(), address, null, licenses(json, identity.name(), bundle),
				files(json, identity.name(), bundle, ownBundle));
	}

	private static List<Object> licenses(Object json, String name, String bundle) {
		Object license = Json.get(json, "license");
		List<Object> licenses = ProjectConfig.licenses(license);
		check(license == null || licenses != null,
				"the license of " + name + " in " + bundle + " needs one field: id (SPDX), name or expression");
		return licenses;
	}

	private static Map<String, Object> files(Object json, String name, String bundle, boolean ownBundle) {
		Object files = Json.get(json, "files");
		check(files == null ? !ownBundle : files instanceof Map<?, ?> map && !map.isEmpty(),
				"the files of " + name + " in " + bundle + " need the path and the SHA-256 of each file");
		return files == null ? Map.of() : Json.asObject(files);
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
