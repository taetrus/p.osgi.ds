package com.kk.sbom;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** The package address (purl) of a library: {@code pkg:type/group/name@version?key=value&key=value}. */
final class PackageAddress {

	private static final Pattern MAVEN = Pattern.compile("pkg:maven/([^/@?#]+)/([^/@?#]+)@([^?#]+)([?#].*)?");

	record Maven(String group, String name, String version) {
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

	/** The Maven name and version in the address, or null if the address does not give them. */
	static Maven maven(String purl) {
		Matcher matcher = MAVEN.matcher(purl == null ? "" : purl);
		return matcher.matches()
				? new Maven(decode(matcher.group(1)), decode(matcher.group(2)), decode(matcher.group(3)))
				: null;
	}

	/** Percent decoding. A plus sign stays a plus sign, because package addresses do not use it for a space. */
	private static String decode(String text) {
		return URLDecoder.decode(text.replace("+", "%2B"), StandardCharsets.UTF_8);
	}
}
