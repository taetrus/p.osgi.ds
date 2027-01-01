package com.kk.sbom;

import java.util.Set;

/**
 * A known fault of one library.
 *
 * @param library    the public name and version of the library
 * @param ids        each identifier of the fault in the public databases, for example its CVE number
 * @param identifier the identifier in the fault data, and the CVE number if there is one
 * @param summary    one line that describes the fault, or an empty text
 */
record KnownFault(String library, Set<String> ids, String identifier, String summary) {
}
