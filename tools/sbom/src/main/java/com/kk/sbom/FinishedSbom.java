package com.kk.sbom;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import com.kk.sbom.json.Json;

/** The SBOM of one product, made by the command {@code finish}. */
final class FinishedSbom {

	/** A library with no public identity, and the reason. */
	record NotChecked(String library, String reason) {
	}

	/**
	 * One library of the product.
	 *
	 * @param entry  the entry of the SBOM
	 * @param inside the name of the bundle that contains this hidden library, or null for a bundle
	 * @param own    tells if the project makes this bundle or jar, and it has no library identity
	 */
	record Library(Object entry, String inside, boolean own) {
	}

	private static final String FILE_NAME_END = ".cdx.json";

	private final Path file;
	private final String ownBundlePrefix;
	private Map<String, Object> json;
	private Object product;
	private int examined;
	private final Set<String> ecosystems = new TreeSet<>();
	private final DatedVersions datedVersions = new DatedVersions();
	private final List<Library> libraries = new ArrayList<>();
	private final List<NotChecked> notChecked = new ArrayList<>();
	private final List<String> unidentified = new ArrayList<>();

	private FinishedSbom(Path file, String ownBundlePrefix) {
		this.file = file;
		this.ownBundlePrefix = ownBundlePrefix;
	}

	/** Reads one SBOM, or each file {@code *.cdx.json} in a folder and in the folders inside it. */
	static List<FinishedSbom> readAll(Path sboms, String ownBundlePrefix) throws IOException {
		if (!Files.isDirectory(sboms)) {
			return List.of(read(sboms, ownBundlePrefix));
		}
		List<Path> files;
		try (Stream<Path> paths = Files.walk(sboms)) {
			files = paths.filter(path -> path.toString().endsWith(FILE_NAME_END)).sorted().toList();
		}
		if (files.isEmpty()) {
			throw new IOException("no file *" + FILE_NAME_END + " in " + sboms);
		}
		List<FinishedSbom> all = new ArrayList<>();
		for (Path file : files) {
			all.add(read(file, ownBundlePrefix));
		}
		return all;
	}

	private static FinishedSbom read(Path file, String ownBundlePrefix) throws IOException {
		FinishedSbom sbom = new FinishedSbom(file, ownBundlePrefix);
		sbom.json = JsonFile.read(file, "SBOM");
		List<Object> bundles = Json.asList(sbom.json.get("components"));
		if (bundles == null || bundles.isEmpty()) {
			throw new IOException(file + " contains no library");
		}
		for (Object bundle : bundles) {
			String bundleName = SbomEntry.property(bundle, SbomEntry.BUNDLE_NAME);
			if (bundleName == null) {
				// The scanner compares the name field, and other SBOMs have the name of the bundle there.
				throw new IOException(file + " is not a finished SBOM. Make it with the command finish");
			}
			sbom.add(bundle, bundleName, null, bundleName.startsWith(ownBundlePrefix));
		}
		sbom.product = Json.get(sbom.json.get("metadata"), "component");
		if (sbom.product() == null) {
			throw new IOException(file + " does not name its product");
		}
		return sbom;
	}

	/**
	 * @param bundle the name of the bundle that this library is, or that contains it
	 * @param inside the same name for a hidden library, or null for the bundle itself
	 * @param own    tells if the project makes this bundle or jar. Only then it needs no library identity.
	 */
	private void add(Object library, String bundle, String inside, boolean own) {
		libraries.add(new Library(library, inside, own && SbomEntry.isUnidentified(library)));
		String reason = SbomEntry.property(library, SbomEntry.NO_PUBLIC_IDENTITY);
		if (reason != null) {
			notChecked.add(new NotChecked(SbomEntry.nameAndVersion(library), reason));
		} else if (SbomEntry.identity(library) != null) {
			examined++;
			String purl = Json.getString(library, "purl");
			ecosystems.add(PackageAddress.ecosystem(purl));
			datedVersions.add(purl);
		} else if (!own) {
			unidentified.add(SbomEntry.describe(library));
		}
		List<Object> hiddenLibraries = Json.asList(Json.get(library, "components"));
		if (hiddenLibraries != null) {
			hiddenLibraries.forEach(hidden -> add(hidden, bundle, bundle, own && SbomEntry.isOwnJar(hidden, ownBundlePrefix)));
		}
	}

	Path file() {
		return file;
	}

	/** The content of the file. */
	Map<String, Object> json() {
		return json;
	}

	/** The libraries whose version ends with a date. */
	DatedVersions datedVersions() {
		return datedVersions;
	}

	String product() {
		return Json.getString(product, "name");
	}

	String version() {
		return Json.getString(product, "version");
	}

	String productAndVersion() {
		return SbomEntry.nameAndVersion(product);
	}

	/** Each library of the product. A hidden library comes after the bundle that contains it. */
	List<Library> libraries() {
		return libraries;
	}

	/** The number of libraries that a scanner can examine. */
	int examined() {
		return examined;
	}

	/** The ecosystems of these libraries. A scan needs the fault data of each of them. */
	Set<String> ecosystems() {
		return ecosystems;
	}

	/** Each library with no public identity. A scanner does not examine it and does not tell this. */
	List<NotChecked> notChecked() {
		return notChecked;
	}

	/** Each library that has no library identity and that nobody reviewed. */
	List<String> unidentified() {
		return unidentified;
	}
}
