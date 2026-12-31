package com.kk.sbom;

/**
 * A known fault of one library.
 *
 * @param library    the public name and version of the library
 * @param identifier the identifier in the fault data, and the CVE number if there is one
 * @param summary    one line that describes the fault, or an empty text
 */
record KnownFault(String library, String identifier, String summary) {
}
