package com.kk.sbom;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import com.kk.sbom.json.Json;

/** Reads the JSON files that a person gives to the tool. */
final class JsonFile {

	private JsonFile() {
	}

	/** Reads a JSON object. The messages name the file, so that a CI log is sufficient to find the problem. */
	static Map<String, Object> read(Path file, String what) throws IOException {
		if (!Files.isRegularFile(file)) {
			throw new IOException("no " + what + " at " + file);
		}
		Object json;
		try {
			json = Json.parse(Files.readString(file));
		} catch (Json.JsonException e) {
			throw new IOException(file + " is not valid JSON: " + e.getMessage(), e);
		}
		if (Json.asObject(json) == null) {
			throw new IOException(file + " does not contain a JSON object");
		}
		return Json.asObject(json);
	}
}
