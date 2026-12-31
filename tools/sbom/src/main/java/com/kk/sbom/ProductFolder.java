package com.kk.sbom;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.Manifest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/**
 * The built product: one folder for each platform, and each of them contains the bundles. The path of a bundle in
 * such a folder is {@code plugins/<name>_<version>.jar}, or the same without {@code .jar} if it is a directory.
 */
record ProductFolder(Path folder) {

	private static final String MANIFEST = "META-INF/MANIFEST.MF";
	private static final Pattern MAVEN_DETAILS = Pattern.compile("META-INF/maven/([^/]+/[^/]+)/pom\\.(xml|properties)");

	/** The files of one bundle. The names in a path have the separator / on each system. */
	private interface Content {

		List<String> paths() throws IOException;

		/** The bytes of a file, or null if the bundle does not have this file. */
		byte[] read(String path) throws IOException;
	}

	private interface Reader<T> {
		T read(Content content) throws IOException;
	}

	/** The SHA-256 of one file in each copy of a bundle, or null for a copy without this file. */
	List<String> sha256(String bundle, String file) throws IOException {
		return readEachCopy(bundle, content -> {
			byte[] bytes = content.read(file);
			return bytes == null ? null : sha256(bytes);
		});
	}

	/** The path of each jar on the class path of a bundle. The class path can also name files that do not exist. */
	Set<String> classPath(String bundle) throws IOException {
		return readEachCopy(bundle, ProductFolder::classPath).stream().flatMap(Collection::stream)
				.collect(Collectors.toCollection(TreeSet::new));
	}

	/**
	 * The number of libraries that wrote their Maven details into a bundle. If the copies are different, this is
	 * the largest number.
	 *
	 * @param library the path of the bundle, or {@code <bundle>^<jar>} for a jar inside a bundle
	 */
	int countMavenDetails(String library) throws IOException {
		int jar = library.indexOf('^');
		return Collections.max(jar < 0 ? readEachCopy(library, content -> countMavenDetails(content.paths()))
				: readEachCopy(library.substring(0, jar),
						content -> countMavenDetails(pathsInJar(content.read(library.substring(jar + 1))))));
	}

	private <T> List<T> readEachCopy(String bundle, Reader<T> reader) throws IOException {
		List<Path> copies;
		try (Stream<Path> paths = Files.walk(folder)) {
			copies = paths.filter(path -> path.endsWith(bundle)).toList();
		}
		if (copies.isEmpty()) {
			throw new IOException("describes a bundle, but " + bundle + " is not in the product folder " + folder);
		}
		List<T> results = new ArrayList<>();
		for (Path copy : copies) {
			try {
				results.add(read(copy, reader));
			} catch (IOException e) {
				throw new IOException("describes a bundle, but the tool cannot read " + copy + ": " + e.getMessage(), e);
			}
		}
		return results;
	}

	private static <T> T read(Path bundle, Reader<T> reader) throws IOException {
		if (Files.isDirectory(bundle)) {
			return reader.read(directory(bundle));
		}
		try (ZipFile zip = new ZipFile(bundle.toFile())) {
			return reader.read(jar(zip));
		}
	}

	private static Content directory(Path directory) {
		return new Content() {
			@Override
			public List<String> paths() throws IOException {
				try (Stream<Path> files = Files.walk(directory)) {
					return files.filter(Files::isRegularFile)
							.map(file -> directory.relativize(file).toString().replace('\\', '/')).toList();
				}
			}

			@Override
			public byte[] read(String path) throws IOException {
				try {
					Path file = directory.resolve(path);
					return Files.isRegularFile(file) ? Files.readAllBytes(file) : null;
				} catch (InvalidPathException e) {
					return null; // the system cannot have a file with this name
				}
			}
		};
	}

	private static Content jar(ZipFile zip) {
		return new Content() {
			@Override
			public List<String> paths() {
				return zip.stream().map(ZipEntry::getName).toList();
			}

			@Override
			public byte[] read(String path) throws IOException {
				ZipEntry entry = zip.getEntry(path);
				if (entry == null || entry.isDirectory()) {
					return null;
				}
				try (InputStream in = zip.getInputStream(entry)) {
					return in.readAllBytes();
				}
			}
		};
	}

	private static List<String> pathsInJar(byte[] jar) throws IOException {
		List<String> paths = new ArrayList<>();
		if (jar != null) {
			try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(jar))) {
				for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
					paths.add(entry.getName());
				}
			}
		}
		return paths;
	}

	private static List<String> classPath(Content content) throws IOException {
		byte[] manifest = content.read(MANIFEST);
		if (manifest == null) {
			return List.of();
		}
		// Java ignores the last header of a manifest if there is no line end after it.
		String classPath = new Manifest(new SequenceInputStream(new ByteArrayInputStream(manifest),
				new ByteArrayInputStream("\n".getBytes(StandardCharsets.UTF_8)))).getMainAttributes().getValue("Bundle-ClassPath");
		if (classPath == null) {
			return List.of();
		}
		List<String> jars = new ArrayList<>();
		for (String part : classPath.split("[,;]")) {
			String path = part.trim().replaceFirst("^(\\./|/)+", "");
			if (content.read(path) != null) {
				jars.add(path);
			}
		}
		return jars;
	}

	/** A library has the folder {@code META-INF/maven/<group>/<name>} for its details. */
	private static int countMavenDetails(List<String> paths) {
		return (int) paths.stream().map(MAVEN_DETAILS::matcher).filter(Matcher::matches).map(details -> details.group(1))
				.distinct().count();
	}

	private static String sha256(byte[] bytes) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("each Java has SHA-256", e);
		}
	}
}
