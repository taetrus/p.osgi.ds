package com.kk.sbom;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import com.kk.sbom.json.Json;

/** Command line: make the finished SBOM of a product from the raw SBOM of the generator. */
public final class Main {

	static final String USAGE = String.join("\n", "Usage:",
			"  sbom finish <raw-sbom> <product-folder> --config <project.json> -o <sbom-folder>");

	private static final int OK = 0;
	/** The command could not do its work. An exception that nothing catches gives the same exit code. */
	private static final int FAILURE = 1;
	private static final int WRONG_COMMAND_LINE = 2;
	/** An unidentified bundle, or an entry of the library identity file that needs a new review. */
	private static final int REVIEW_NECESSARY = 3;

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
				default -> usage(err, "unknown command " + args[0]);
			};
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

	private static int finish(List<String> args, PrintStream out, PrintStream err) throws IOException {
		Path config = null;
		Path folder = null;
		List<String> positional = new ArrayList<>();
		for (int i = 0; i < args.size(); i++) {
			String arg = args.get(i);
			boolean hasValue = i + 1 < args.size();
			switch (arg) {
				case "--config" -> {
					if (!hasValue) {
						return usage(err, "--config needs a file name");
					}
					config = Path.of(args.get(++i));
				}
				case "-o" -> {
					if (!hasValue) {
						return usage(err, "-o needs a folder");
					}
					folder = Path.of(args.get(++i));
				}
				default -> {
					if (arg.startsWith("-")) {
						return usage(err, "unknown option " + arg);
					}
					positional.add(arg);
				}
			}
		}
		if (positional.size() != 2 || config == null || folder == null) {
			return usage(err, "finish needs <raw-sbom>, <product-folder>, --config and -o");
		}
		return finish(Path.of(positional.get(0)), Path.of(positional.get(1)), config, folder, out, err);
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
		if (!finisher.unidentified().isEmpty()) {
			err.println("sbom: " + product + ": these bundles have no library identity:");
			finisher.unidentified().forEach(bundle -> err.println("  - " + bundle));
		}
		if (!finisher.needReview().isEmpty()) {
			err.println("sbom: " + product + ": examine these entries of " + project.libraryIdentities() + " again:");
			finisher.needReview().forEach(entry -> err.println("  - " + entry));
		}
		if (!finisher.unidentified().isEmpty() || !finisher.needReview().isEmpty()) {
			return REVIEW_NECESSARY;
		}
		Files.createDirectories(folder);
		Files.writeString(output, Json.stringifyPretty(sbom));
		out.println("Wrote " + output + ": " + finisher.libraries() + " libraries, " + finisher.ownBundles()
				+ " of them our own bundles");
		return OK;
	}
}
