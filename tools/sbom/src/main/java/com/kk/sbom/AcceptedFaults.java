package com.kk.sbom;

import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The reviewed file with the accepted faults, in the format of osv-scanner (TOML). The scanner applies the file, but it
 * also accepts an entry without a reason or without a review date. Thus the tool examines each entry before the scan.
 */
final class AcceptedFaults {

	private static final String END = "\\s*(?:#.*)?";
	private static final Pattern NOTHING = Pattern.compile(END);
	private static final Pattern NEW_ENTRY = Pattern.compile("\\[\\[IgnoredVulns]]" + END);
	private static final Pattern TEXT = Pattern.compile("(id|reason)\\s*=\\s*\"((?:[^\"\\\\]|\\\\[\"\\\\])*)\"" + END);
	private static final Pattern DATE = Pattern.compile("(effectiveUntil)\\s*=\\s*(\\d{4}-\\d{2}-\\d{2})" + END);

	private AcceptedFaults() {
	}

	/** An entry of the file. */
	record Entry(String id, String reviewDate, String reason) {
	}

	/** Each entry of a file that is complete. */
	static List<Entry> entries(Path file) throws IOException {
		return read(file).stream().map(entry -> new Entry(entry.get("id"), entry.get("effectiveUntil"), entry.get("reason")))
				.toList();
	}

	/** What is missing in the entries: each entry without a reason or without a review date. */
	static List<String> incompleteEntries(Path file) throws IOException {
		if (!Files.isRegularFile(file)) {
			throw new IOException("no accepted faults file at " + file);
		}
		List<String> incomplete = new ArrayList<>();
		Set<String> ids = new HashSet<>();
		for (Map<String, String> entry : read(file)) {
			String id = entry.getOrDefault("id", "");
			if (id.isBlank()) {
				throw new IOException(file + ": there is an entry without an id");
			}
			if (!ids.add(id)) {
				throw new IOException(file + ": there are two entries for " + id);
			}
			if (entry.getOrDefault("reason", "").isBlank()) {
				incomplete.add(id + " has no reason");
			}
			if (!entry.containsKey("effectiveUntil")) {
				incomplete.add(id + " has no review date (effectiveUntil)");
			}
		}
		return incomplete;
	}

	private static List<Map<String, String>> read(Path file) throws IOException {
		List<String> lines;
		try {
			lines = Files.readAllLines(file);
		} catch (CharacterCodingException e) {
			throw new IOException(file + " is not in UTF-8", e);
		}
		List<Map<String, String>> entries = new ArrayList<>();
		for (int i = 0; i < lines.size(); i++) {
			try {
				readLine(lines.get(i).strip(), entries);
			} catch (IllegalArgumentException e) {
				throw new IOException(file + ", line " + (i + 1) + ": " + e.getMessage(), e);
			}
		}
		return entries;
	}

	/**
	 * Knows only the part of TOML that the file needs, and refuses each other line. If not, the tool and the scanner can
	 * understand the file in a different way. For example, a table PackageOverrides hides all faults of a library.
	 */
	private static void readLine(String line, List<Map<String, String>> entries) {
		if (NOTHING.matcher(line).matches()) {
			return;
		}
		if (NEW_ENTRY.matcher(line).matches()) {
			entries.add(new HashMap<>());
			return;
		}
		Matcher date = DATE.matcher(line);
		Matcher field = date.matches() ? date : TEXT.matcher(line);
		check(field.matches(), "write one of these: [[IgnoredVulns]], id = \"...\", effectiveUntil = 2027-06-30 or reason = \"...\"");
		String name = field.group(1);
		// A text can contain a quotation mark or a backslash, with a backslash before it.
		String value = field.group(2).replaceAll("\\\\([\"\\\\])", "$1");
		check(!entries.isEmpty(), "write [[IgnoredVulns]] before the first " + name);
		check(field != date || isDate(value), "there is no date " + value);
		// This is the value of an empty date in the language Go. In the time zone UTC, such an entry never ends.
		check(!value.equals("0001-01-01"), "the scanner reads 0001-01-01 as no date");
		check(entries.get(entries.size() - 1).put(name, value) == null, "the entry has two lines with " + name);
	}

	private static boolean isDate(String text) {
		try {
			LocalDate.parse(text);
			return true;
		} catch (DateTimeException e) {
			return false;
		}
	}

	private static void check(boolean condition, String problem) {
		if (!condition) {
			throw new IllegalArgumentException(problem);
		}
	}
}
