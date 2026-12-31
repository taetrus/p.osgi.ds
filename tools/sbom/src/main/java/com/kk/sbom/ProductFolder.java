package com.kk.sbom;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** The built product: one folder for each platform, and each of them contains the bundles. */
record ProductFolder(Path folder) {

	/**
	 * The SHA-256 of one file in each copy of a bundle, or null for a copy without this file.
	 *
	 * @param bundle the path of the bundle in the folder of one platform: {@code plugins/<name>_<version>.jar}
	 */
	List<String> sha256(String bundle, String file) throws IOException {
		List<Path> copies;
		try (Stream<Path> paths = Files.walk(folder)) {
			copies = paths.filter(path -> path.endsWith(bundle)).toList();
		}
		if (copies.isEmpty()) {
			throw new IOException("describes a bundle, but " + bundle + " is not in the product folder " + folder);
		}
		List<String> hashes = new ArrayList<>();
		for (Path copy : copies) {
			hashes.add(sha256(copy, file));
		}
		return hashes;
	}

	private static String sha256(Path jar, String file) throws IOException {
		try (ZipFile zip = new ZipFile(jar.toFile())) {
			ZipEntry entry = zip.getEntry(file);
			if (entry == null) {
				return null;
			}
			try (InputStream in = zip.getInputStream(entry)) {
				return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(in.readAllBytes()));
			}
		} catch (IOException e) {
			throw new IOException("describes a bundle, but the tool cannot read " + jar + ": " + e.getMessage(), e);
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("each Java has SHA-256", e);
		}
	}
}
