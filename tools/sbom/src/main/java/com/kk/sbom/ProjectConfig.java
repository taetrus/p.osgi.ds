package com.kk.sbom;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import com.kk.sbom.json.Json;

/**
 * The configuration of one project.
 *
 * @param ownBundlePrefix   the start of the name of each bundle that the project makes itself
 * @param licenses          the license of the project, in the format of an SBOM entry
 * @param libraryIdentities the reviewed file with the library identities
 * @param acceptedFaults    the reviewed file with the accepted faults, or null if the project accepts no fault
 */
record ProjectConfig(String ownBundlePrefix, List<Object> licenses, Path libraryIdentities, Path acceptedFaults) {

	static ProjectConfig read(Path file) throws IOException {
		Map<String, Object> json = JsonFile.read(file, "project configuration");
		String prefix = Json.getString(json, "ownBundlePrefix");
		if (isBlank(prefix)) {
			// An empty prefix would make each bundle an own bundle, and hide each unidentified bundle.
			throw new IOException(file + " needs an ownBundlePrefix");
		}
		List<Object> licenses = licenses(json.get("license"));
		if (licenses == null) {
			throw new IOException(file + " needs a license with one field: id (SPDX), name or expression");
		}
		String identities = Json.getString(json, "libraryIdentities");
		if (isBlank(identities)) {
			// Without the file, nobody sees that the hidden libraries are missing in the SBOM.
			throw new IOException(file + " needs libraryIdentities, the location of the library identity file");
		}
		String accepted = Json.getString(json, "acceptedFaults");
		return new ProjectConfig(prefix, licenses, file.resolveSibling(identities),
				accepted == null ? null : file.resolveSibling(accepted));
	}

	/**
	 * A license of a configuration file as the value of the field {@code licenses} of an SBOM entry:
	 * {@code {"id": "MIT"}} for a license of the SPDX list, {@code {"name": "..."}} for a different one, or
	 * {@code {"expression": "Apache-2.0 OR EPL-1.0"}} for more than one license.
	 *
	 * @return null if the license does not have exactly one of these fields, because the SBOM is then not valid
	 */
	static List<Object> licenses(Object license) {
		if (!(license instanceof Map<?, ?> fields) || fields.size() != 1) {
			return null;
		}
		if (!isBlank(Json.getString(license, "expression"))) {
			return List.of(license);
		}
		return isBlank(Json.getString(license, "id")) && isBlank(Json.getString(license, "name")) ? null
				: List.of(Map.of("license", license));
	}

	private static boolean isBlank(String text) {
		return text == null || text.isBlank();
	}
}
