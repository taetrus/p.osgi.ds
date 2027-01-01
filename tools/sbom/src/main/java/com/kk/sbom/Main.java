package com.kk.sbom;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.kk.sbom.json.Json;

/** Command line: make the finished SBOM of a product, scan finished SBOMs for known faults, and show them on a page. */
public final class Main {

	static final String USAGE = String.join("\n", "Usage:",
			"  sbom finish <raw-sbom> <product-folder> --config <project.json> -o <sbom-folder>",
			"  sbom scan <sbom-or-folder> --kit <import-kit> --config <project.json> -o <report.xml>",
			"  sbom view <sbom-or-folder> --kit <import-kit> --config <project.json> -o <page.html>");

	private static final int OK = 0;
	/** The command could not do its work. An exception that nothing catches gives the same exit code. */
	private static final int FAILURE = 1;
	private static final int WRONG_COMMAND_LINE = 2;
	/** An unidentified bundle, or an entry of a reviewed file that a person must correct. */
	private static final int REVIEW_NECESSARY = 3;
	private static final int KNOWN_FAULT = 4;

	private Main() {
	}

	public static void main(String[] args) {
		System.exit(run(args, System.out, System.err));
	}

	static int run(String[] args, PrintStream out, PrintStream err) {
		if (args.length == 0) {
			return usage(err, null);
		}
		List<String> rest = Arrays.asList(args).subList(1, args.length);
		try {
			return switch (args[0]) {
				case "finish" -> finish(rest, out, err);
				case "scan" -> scan(rest, out, err);
				case "view" -> view(rest, out, err);
				default -> usage(err, "unknown command " + args[0]);
			};
		} catch (UsageException e) {
			return usage(err, e.getMessage());
		} catch (IOException e) {
			err.println("sbom: " + e.getMessage());
			return FAILURE;
		}
	}

	private static int usage(PrintStream err, String problem) {
		if (problem != null) {
			err.println("sbom: " + problem);
		}
		err.println(USAGE);
		return WRONG_COMMAND_LINE;
	}

	/** The arguments of one command. Each option is mandatory and has a value. */
	private record Arguments(List<Path> files, Map<String, Path> options) {

		/**
		 * @param files   the number of arguments that are not options
		 * @param options each option with the words for its value, for example "a folder"
		 * @param problem the message for a missing file or option
		 */
		static Arguments parse(List<String> args, int files, Map<String, String> options, String problem)
				throws UsageException {
			Arguments parsed = new Arguments(new ArrayList<>(), new HashMap<>());
			for (int i = 0; i < args.size(); i++) {
				String arg = args.get(i);
				if (options.containsKey(arg)) {
					if (i + 1 == args.size()) {
						throw new UsageException(arg + " needs " + options.get(arg));
					}
					parsed.options.put(arg, Path.of(args.get(++i)));
				} else if (arg.startsWith("-")) {
					throw new UsageException("unknown option " + arg);
				} else {
					parsed.files.add(Path.of(arg));
				}
			}
			if (parsed.files.size() != files || parsed.options.size() != options.size()) {
				throw new UsageException(problem);
			}
			return parsed;
		}
	}

	private static final class UsageException extends Exception {
		private static final long serialVersionUID = 1L;

		UsageException(String message) {
			super(message);
		}
	}

	private static int finish(List<String> args, PrintStream out, PrintStream err) throws IOException, UsageException {
		Arguments parsed = Arguments.parse(args, 2, Map.of("--config", "a file name", "-o", "a folder"),
				"finish needs <raw-sbom>, <product-folder>, --config and -o");
		return finish(parsed.files.get(0), parsed.files.get(1), parsed.options.get("--config"), parsed.options.get("-o"),
				out, err);
	}

	private static int finish(Path raw, Path productFolder, Path config, Path folder, PrintStream out,
			PrintStream err) throws IOException {
		String product = productFolder.toAbsolutePath().normalize().getFileName().toString();
		Path output = folder.resolve(product + ".cdx.json");
		// The SBOM of an earlier run must not look like the result of a run that failed.
		Files.deleteIfExists(output);

		if (!Files.isDirectory(productFolder)) {
			throw new IOException("no product folder at " + productFolder);
		}
		ProjectConfig project = ProjectConfig.read(config);
		SbomFinisher finisher = new SbomFinisher(project,
				LibraryIdentities.read(project.libraryIdentities(), project.ownBundlePrefix()), new ProductFolder(productFolder));
		Map<String, Object> sbom = JsonFile.read(raw, "SBOM");
		if (!"CycloneDX".equals(sbom.get("bomFormat"))) {
			throw new IOException(raw + " is not a CycloneDX SBOM");
		}
		try {
			finisher.finish(sbom, product);
		} catch (IOException e) {
			throw new IOException(raw + " " + e.getMessage(), e);
		}
		boolean unidentified = printUnidentified(product, finisher.unidentified(), err);
		if (!finisher.needReview().isEmpty()) {
			err.println("sbom: " + product + ": examine these entries of " + project.libraryIdentities() + " again:");
			finisher.needReview().forEach(entry -> err.println("  - " + entry));
		}
		if (unidentified || !finisher.needReview().isEmpty()) {
			return REVIEW_NECESSARY;
		}
		Files.createDirectories(folder);
		Files.writeString(output, Json.stringifyPretty(sbom));
		out.println("Wrote " + output + ": " + finisher.libraries() + " libraries, " + finisher.ownBundles()
				+ " of them our own bundles");
		return OK;
	}

	private static int scan(List<String> args, PrintStream out, PrintStream err) throws IOException, UsageException {
		Arguments parsed = parseScan("scan", args);
		ScanReport report = scan(parsed, "report", err);
		if (report == null) {
			return REVIEW_NECESSARY;
		}
		report.writeJUnit(parsed.options.get("-o"));
		report.print(out);
		return report.hasFaults() ? KNOWN_FAULT : OK;
	}

	/** Only {@code scan} is the check for known faults. Thus a page with known faults is not a failure here. */
	private static int view(List<String> args, PrintStream out, PrintStream err) throws IOException, UsageException {
		Arguments parsed = parseScan("view", args);
		ScanReport report = scan(parsed, "page", err);
		if (report == null) {
			return REVIEW_NECESSARY;
		}
		Path page = parsed.options.get("-o");
		new SbomPage(report).write(page);
		report.printNumbers(out);
		out.println("Wrote " + page);
		return OK;
	}

	private static Arguments parseScan(String command, List<String> args) throws UsageException {
		return Arguments.parse(args, 1, Map.of("--kit", "a folder", "--config", "a file name", "-o", "a file name"),
				command + " needs <sbom-or-folder>, --kit, --config and -o");
	}

	/**
	 * Does the scan for the commands {@code scan} and {@code view}.
	 *
	 * @param output the word for the file after {@code -o}
	 * @return null if a person must examine something first
	 */
	private static ScanReport scan(Arguments parsed, String output, PrintStream err) throws IOException {
		Path file = parsed.options.get("-o");
		if (Files.isDirectory(file)) {
			throw new IOException(file + " is a folder. Give the name of a file for the " + output);
		}
		// The file of an earlier run must not look like the result of a run that failed.
		Files.deleteIfExists(file);

		ProjectConfig project = ProjectConfig.read(parsed.options.get("--config"));
		List<FinishedSbom> all = FinishedSbom.readAll(parsed.files.get(0), project.ownBundlePrefix());
		boolean unidentified = false;
		for (FinishedSbom sbom : all) {
			unidentified |= printUnidentified(sbom.file().toString(), sbom.unidentified(), err);
		}
		List<String> incomplete = project.acceptedFaults() == null ? List.of()
				: AcceptedFaults.incompleteEntries(project.acceptedFaults());
		if (!incomplete.isEmpty()) {
			err.println("sbom: correct these entries of " + project.acceptedFaults() + ":");
			incomplete.forEach(entry -> err.println("  - " + entry));
		}
		if (unidentified || !incomplete.isEmpty()) {
			return null;
		}
		Path kit = parsed.options.get("--kit");
		OsvScanner scanner = new OsvScanner(kit);
		FaultData faultData = new FaultData(kit);
		for (String ecosystem : all.stream().flatMap(sbom -> sbom.ecosystems().stream()).distinct().toList()) {
			faultData.examine(ecosystem);
		}
		ScanReport report = new ScanReport(faultData, project.acceptedFaults());
		for (FinishedSbom sbom : all) {
			// With nothing to examine, the scanner gives an error. The report shows the number 0.
			List<KnownFault> known = sbom.examined() == 0 ? List.of() : scanner.scan(sbom, null);
			// The scanner tells the accepted faults only in its log, so the report compares two scans.
			List<KnownFault> notAccepted = known.isEmpty() || project.acceptedFaults() == null ? known
					: scanner.scan(sbom, project.acceptedFaults());
			report.add(sbom, known, notAccepted);
		}
		return report;
	}

	/** @return true if there is an unidentified bundle */
	private static boolean printUnidentified(String place, List<String> bundles, PrintStream err) {
		if (!bundles.isEmpty()) {
			err.println("sbom: " + place + ": these bundles have no library identity:");
			bundles.forEach(bundle -> err.println("  - " + bundle));
		}
		return !bundles.isEmpty();
	}
}
