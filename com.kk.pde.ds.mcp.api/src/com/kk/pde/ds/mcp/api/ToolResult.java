package com.kk.pde.ds.mcp.api;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * What one tool call gives back: a text, a mark that tells if the call failed, and the
 * sources. Immutable.
 *
 * <p>The text is for the reader, a model or a person. A caller must not search it for a failure
 * or for a source: use {@link #isFailure()} and {@link #getSources()}.</p>
 */
public final class ToolResult {

	private final String text;
	private final boolean failure;
	private final List<String> sources;

	private ToolResult(String text, boolean failure, Collection<String> sources) {
		if (text == null) {
			throw new IllegalArgumentException("A tool result needs a text");
		}
		this.text = text;
		this.failure = failure;
		this.sources = Collections.unmodifiableList(new ArrayList<String>(sources));
	}

	/** The call did its work. "Nothing found" is also such a result. */
	public static ToolResult ok(String text) {
		return new ToolResult(text, false, Collections.<String>emptyList());
	}

	/**
	 * The call did its work and used documents.
	 *
	 * @param sources the names of the documents, each name one time
	 */
	public static ToolResult ok(String text, Collection<String> sources) {
		return new ToolResult(text, false, sources);
	}

	/**
	 * The call failed, for example because of an invalid argument.
	 *
	 * @param text the cause. A model gets only this text and not the mark, so the text must
	 *             say that the call failed and why, for example {@code Error: url is required}.
	 */
	public static ToolResult failure(String text) {
		return new ToolResult(text, true, Collections.<String>emptyList());
	}

	public String getText() {
		return text;
	}

	public boolean isFailure() {
		return failure;
	}

	/** The documents that this result used. Empty for most tools. Never null. */
	public List<String> getSources() {
		return sources;
	}
}
