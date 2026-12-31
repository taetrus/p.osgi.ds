package com.kk.sbom;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.zip.CRC32;
import java.util.zip.CheckedInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * The local copy of the public fault data in the import kit: one ZIP file for each ecosystem, with one entry for each
 * fault. The data itself does not tell its date, so a text file in the kit gives it.
 */
record FaultData(Path kit) {

	private static final int MAXIMUM_AGE_IN_DAYS = 45;

	/**
	 * Reads all fault data of an ecosystem. The exit code of the scanner does not tell each problem with this data:
	 * the scanner ignores a damaged entry, and it hides a missing file if it finds a fault in a different ecosystem.
	 *
	 * @param ecosystem the name of the ecosystem in the fault data, for example Maven
	 */
	void examine(String ecosystem) throws IOException {
		Path file = kit.resolve("osv-scalibr").resolve(ecosystem).resolve("all.zip");
		if (!Files.isRegularFile(file)) {
			throw new IOException("no fault data at " + file);
		}
		try (ZipFile zip = new ZipFile(file.toFile())) {
			if (zip.size() == 0) {
				throw new IOException("it contains no known fault");
			}
			for (ZipEntry entry : Collections.list(zip.entries())) {
				CRC32 checksum = new CRC32();
				try (InputStream in = new CheckedInputStream(zip.getInputStream(entry), checksum)) {
					in.transferTo(OutputStream.nullOutputStream());
				}
				if (checksum.getValue() != entry.getCrc()) {
					throw new IOException("the entry " + entry.getName() + " has a wrong checksum");
				}
			}
		} catch (IOException e) {
			throw new IOException("the fault data " + file + " is damaged: " + e.getMessage(), e);
		}
	}

	/** The date of the data, or null if the kit does not have a correct one. */
	LocalDate date() throws IOException {
		if (!Files.isRegularFile(dateFile())) {
			return null;
		}
		try {
			// This encoding can read each file. With UTF-8, a file in a different encoding would stop the scan.
			LocalDate date = LocalDate.parse(Files.readString(dateFile(), StandardCharsets.ISO_8859_1).trim());
			// It can already be tomorrow in the time zone of the server. A later date would hide the age of the data.
			return date.isAfter(LocalDate.now().plusDays(1)) ? null : date;
		} catch (DateTimeParseException e) {
			return null;
		}
	}

	/** Tells why the result can be old, or null. */
	String warning() throws IOException {
		LocalDate date = date();
		if (date == null) {
			return "no date of the fault data in " + dateFile() + ", so newer known faults can be missing in this report";
		}
		long age = ChronoUnit.DAYS.between(date, LocalDate.now());
		return age <= MAXIMUM_AGE_IN_DAYS ? null
				: "the fault data is " + age + " days old, so newer known faults are missing in this report";
	}

	private Path dateFile() {
		return kit.resolve("fault-data-date.txt");
	}
}
