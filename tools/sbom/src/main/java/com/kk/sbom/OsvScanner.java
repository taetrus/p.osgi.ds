package com.kk.sbom;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.kk.sbom.json.Json;

/** The program osv-scanner in the import kit. It compares an SBOM with the fault data in the kit. */
final class OsvScanner {

	private static final int NO_FAULT = 0;
	private static final int FAULTS = 1;
	private static final int LOG_LINES = 5;

	private final Path kit;
	private final Path program;

	OsvScanner(Path importKit) throws IOException {
		if (!Files.isDirectory(importKit)) {
			throw new IOException("no import kit at " + importKit);
		}
		kit = importKit.toAbsolutePath().normalize();
		// The tests on Windows use a script in the place of the scanner, because they cannot make an .exe file.
		List<String> names = File.separatorChar == '\\' ? List.of("osv-scanner.exe", "osv-scanner.cmd")
				: List.of("osv-scanner");
		program = names.stream().map(kit::resolve).filter(Files::isRegularFile).findFirst()
				.orElseThrow(() -> new IOException("no scanner at " + importKit.resolve(names.get(0))));
	}

	/**
	 * The known faults of one SBOM. Only the exit code tells if there is a fault, because the text can look clean
	 * after an error. Scan one SBOM at a time: if one of two has a fault, the scanner does not tell that it could not
	 * read the other one.
	 *
	 * @param acceptedFaults the file with the faults that are not in the result, or null for all known faults
	 */
	List<KnownFault> scan(FinishedSbom sbom, Path acceptedFaults) throws IOException {
		Path work = Files.createTempDirectory("sbom-scan");
		Path copy = work.resolve(sbom.file().getFileName());
		Path emptyConfig = work.resolve("osv-scanner.toml");
		Path log = work.resolve("scanner.log");
		try {
			// Without this option, the scanner uses a configuration next to the SBOM, and this file can hide faults.
			Files.createFile(emptyConfig);
			Path config = acceptedFaults == null ? emptyConfig : acceptedFaults.toAbsolutePath();
			DatedVersions datedVersions = sbom.datedVersions();
			if (!datedVersions.isEmpty()) {
				Files.writeString(copy, Json.stringify(datedVersions.addTo(sbom.json())));
			}
			Path scanned = datedVersions.isEmpty() ? sbom.file().toAbsolutePath() : copy;
			// The colon tells the scanner that the rest is a path. A path on Windows also contains a colon.
			ProcessBuilder command = new ProcessBuilder(program.toString(), "scan", "source", "--offline", "--format", "json",
					"--config", config.toString(), "-L", ":" + scanned);
			command.environment().put("OSV_SCANNER_LOCAL_DB_CACHE_DIRECTORY", kit.toString());
			Process process = command.redirectError(log.toFile()).start();
			String result = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
			int exitCode = process.waitFor();
			return switch (exitCode) {
				case NO_FAULT -> List.of();
				case FAULTS -> knownFaults(result, datedVersions);
				default -> throw new IOException("the scanner gave the exit code " + exitCode + ":\n" + lastLines(log));
			};
		} catch (IOException e) {
			throw new IOException(sbom.file() + ": " + e.getMessage(), e);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IOException(sbom.file() + ": the scan was interrupted", e);
		} finally {
			Files.deleteIfExists(emptyConfig);
			Files.deleteIfExists(log);
			Files.deleteIfExists(copy);
			Files.delete(work);
		}
	}

	private static String lastLines(Path log) throws IOException {
		List<String> lines = new String(Files.readAllBytes(log), StandardCharsets.UTF_8).lines().toList();
		return String.join("\n", lines.subList(Math.max(0, lines.size() - LOG_LINES), lines.size()));
	}

	private static List<KnownFault> knownFaults(String json, DatedVersions datedVersions) throws IOException {
		Object result;
		try {
			result = Json.parse(json);
		} catch (Json.JsonException e) {
			throw new IOException("the scanner found a known fault, but its result is not valid JSON: " + e.getMessage(), e);
		}
		// A library with a date in its version is two times in the result. A set lists each of its faults one time.
		Set<KnownFault> faults = new LinkedHashSet<>();
		boolean hasGroup = false;
		for (Object source : list(result, "results")) {
			for (Object entry : list(source, "packages")) {
				Object library = Json.get(entry, "package");
				String name = SbomEntry.nameAndVersion(library);
				List<Object> details = list(entry, "vulnerabilities");
				// One group is one fault. It can have an entry in more than one database.
				for (Object group : list(entry, "groups")) {
					hasGroup = true;
					if (!datedVersions.isOnlyAdded(name)) {
						faults.add(knownFault(name, group, details));
					}
					List<String> datedNames = datedVersions.datedNames(name);
					if (!datedNames.isEmpty() && isNamed(library, group, details)) {
						for (String datedName : datedNames) {
							faults.add(knownFault(datedName, group, details));
						}
					}
				}
			}
		}
		if (!hasGroup) {
			throw new IOException("the scanner found a known fault, but its result does not contain one");
		}
		return List.copyOf(faults);
	}

	private static boolean isNamed(Object library, Object group, List<Object> details) throws IOException {
		List<Object> ids = list(group, "ids");
		for (Object fault : details) {
			if (ids.contains(Json.get(fault, "id")) && DatedVersions.isNamed(library, list(fault, "affected"))) {
				return true;
			}
		}
		return false;
	}

	private static KnownFault knownFault(String library, Object group, List<Object> details) throws IOException {
		List<Object> ids = list(group, "ids");
		List<Object> aliases = list(group, "aliases");
		String cve = aliases.stream().map(Json::asString)
				.filter(alias -> alias.startsWith("CVE-") && !ids.contains(alias)).collect(Collectors.joining(", "));
		String identifier = ids.stream().map(Json::asString).collect(Collectors.joining(", "))
				+ (cve.isEmpty() ? "" : " (" + cve + ")");
		String summary = details.stream().filter(fault -> ids.contains(Json.get(fault, "id")))
				.map(fault -> Json.getString(fault, "summary")).filter(text -> text != null).findFirst().orElse("");
		// Other people write this text. XML does not permit most control characters, and a new line breaks the text report.
		return new KnownFault(library, Stream.of(ids, aliases).flatMap(List::stream).map(Json::asString).collect(Collectors.toSet()),
				identifier, summary.replaceAll("[\\s\\p{Cntrl}]+", " "));
	}

	private static List<Object> list(Object json, String field) throws IOException {
		List<Object> list = Json.asList(Json.get(json, field));
		if (list == null) {
			throw new IOException("the scanner found a known fault, but its result has no list " + field);
		}
		return list;
	}
}
