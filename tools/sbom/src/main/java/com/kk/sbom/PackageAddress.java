package com.kk.sbom;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** The package address (purl) of a library: {@code pkg:type/group/name@version?key=value&key=value}. */
final class PackageAddress {

	private static final Pattern LIBRARY = Pattern
			.compile("pkg:(?:maven/([^/@?#\\s]+)/|npm/(?:(%40[^/@?#\\s]+)/)?)([^/@?#\\s]+)@([^?#\\s]+)([?#].*)?");

	/** A library identity: the public name and version. The group of an npm library is its scope, or null. */
	record Identity(String group, String name, String version) {

		/** The name as the fault data writes it: {@code group:name} for Maven, {@code @scope/name} or {@code name} for npm. */
		String publicName() {
			return group == null ? name : group + (group.startsWith("@") ? "/" : ":") + name;
		}
	}

	private PackageAddress() {
	}

	/** The address without each {@code key=value} part that contains an address of a local file. */
	static String withoutLocalFiles(String purl) {
		int query = purl.indexOf('?');
		if (query < 0) {
			return purl;
		}
		String kept = Arrays.stream(purl.substring(query + 1).split("&"))
				.filter(part -> !decode(part.substring(part.indexOf('=') + 1)).startsWith("file:"))
				.collect(Collectors.joining("&"));
		return purl.substring(0, query) + (kept.isEmpty() ? "" : "?" + kept);
	}

	/** The library identity in a Maven or npm address, or null for a different address. */
	static Identity identity(String purl) {
		Matcher matcher = LIBRARY.matcher(purl == null ? "" : purl);
		if (!matcher.matches()) {
			return null;
		}
		String group = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
		return new Identity(group == null ? null : decode(group), decode(matcher.group(3)), decode(matcher.group(4)));
	}

	/** The name that the fault data uses for the type of a library identity. */
	static String ecosystem(String purl) {
		return purl.startsWith("pkg:npm/") ? "npm" : "Maven";
	}

	/** Percent decoding. A plus sign stays a plus sign, because package addresses do not use it for a space. */
	private static String decode(String text) {
		return URLDecoder.decode(text.replace("+", "%2B"), StandardCharsets.UTF_8);
	}
}
