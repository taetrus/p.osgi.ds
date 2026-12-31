package com.kk.sbom;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import com.kk.sbom.json.Json;

/**
 * The configuration of one project.
 *
 * @param ownBundlePrefix the start of the name of each bundle that the project makes itself
 * @param license         the license of the project, as a CycloneDX license: {@code {"id": "MIT"}} for an
 *                        SPDX license, or {@code {"name": "..."}} for a different one
 */
record ProjectConfig(String ownBundlePrefix, Map<String, Object> license) {

	static ProjectConfig read(Path file) throws IOException {
		Map<String, Object> json = JsonFile.read(file, "project configuration");
		String prefix = Json.getString(json, "ownBundlePrefix");
		if (isBlank(prefix)) {
			// An empty prefix would make each bundle an own bundle, and hide each unidentified bundle.
			throw new IOException(file + " needs an ownBundlePrefix");
		}
		Map<String, Object> license = Json.asObject(json.get("license"));
		if (isBlank(Json.getString(license, "id")) && isBlank(Json.getString(license, "name"))) {
			throw new IOException(file + " needs a license with an id (SPDX) or a name");
		}
		return new ProjectConfig(prefix, license);
	}

	private static boolean isBlank(String text) {
		return text == null || text.isBlank();
	}

	/** The license as the value of the field {@code licenses} of an SBOM entry. */
	List<Object> licenses() {
		return List.of(Map.of("license", license));
	}
}
