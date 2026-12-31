package com.kk.sbom;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

/**
 * The program that takes the place of osv-scanner in the tests. It gives a recorded answer from a folder:
 * {@code <sbom>.result}, {@code <sbom>.log} and {@code <sbom>.exit}. It also writes each call into {@code calls.txt}:
 * the folder of the fault data, the content of the file after {@code --config}, and then each argument.
 */
public final class SubstituteScanner {

	private SubstituteScanner() {
	}

	public static void main(String[] args) throws IOException {
		Path answers = Path.of(args[0]);
		List<String> call = List.of(args).subList(1, args.length);
		int config = call.indexOf("--config");
		Files.writeString(answers.resolve("calls.txt"), "data=" + System.getenv("OSV_SCANNER_LOCAL_DB_CACHE_DIRECTORY")
				+ "\nconfig=" + (config < 0 ? "none" : "[" + Files.readString(Path.of(call.get(config + 1))) + "]") + "\n"
				+ String.join("\n", call) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);

		// The colon at the start tells the real scanner that the rest is a path, and not the name of a format.
		String sbom = Path.of(call.get(call.indexOf("-L") + 1).substring(1)).getFileName().toString();
		System.out.print(Files.readString(answers.resolve(sbom + ".result")));
		System.err.print(Files.readString(answers.resolve(sbom + ".log")));
		System.out.flush();
		System.exit(Integer.parseInt(Files.readString(answers.resolve(sbom + ".exit"))));
	}
}
