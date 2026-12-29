package com.kk.pde.ds.mcp.llm;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * What one turn gives back: an answer with its sources, or a failure with its cause. Immutable.
 *
 * <p>The text is for a person. A caller must not search it for a failure or for a source: use
 * {@link #isFailure()}, {@link #getCause()} and {@link #getSources()}.</p>
 */
public final class TurnResult {

	/** Why a turn has no answer. */
	public enum Cause {
		/** OpenRouter needs an API key, and there is none. No request went out. */
		NO_KEY,
		/** The model endpoint gave an error, or no answer arrived. */
		ENDPOINT,
		/** The model endpoint answered, but the answer has no text and no tool call. */
		NO_ANSWER,
		/** The model called tools in each step, until the last step that a turn can have. */
		STEP_LIMIT
	}

	private final String text;
	private final Cause cause;
	private final List<String> sources;

	private TurnResult(String text, Cause cause, Collection<String> sources) {
		if (text == null) {
			throw new IllegalArgumentException("The result of a turn needs a text");
		}
		this.text = text;
		this.cause = cause;
		this.sources = Collections.unmodifiableList(new ArrayList<String>(sources));
	}

	/**
	 * The model gave an answer. An answer that the model cut short is also an answer.
	 *
	 * @param text    the answer with its References footer
	 * @param sources the names of the documents, each name one time
	 */
	public static TurnResult answer(String text, Collection<String> sources) {
		return new TurnResult(text, null, sources);
	}

	/** The turn has no answer. For the text, see {@link #getText()}. */
	public static TurnResult failure(Cause cause, String text) {
		if (cause == null) {
			throw new IllegalArgumentException("A failure needs a cause");
		}
		return new TurnResult(text, cause, Collections.<String>emptyList());
	}

	public boolean isFailure() {
		return cause != null;
	}

	/**
	 * The answer with its References footer, or the text of the failure. The text of a failure starts with
	 * a lowercase letter, so that a caller can put its own words before it. It does not contain the API key.
	 */
	public String getText() {
		return text;
	}

	/** Why there is no answer. Null for an answer. */
	public Cause getCause() {
		return cause;
	}

	/** The documents that the answer used. Empty for a failure. Never null. */
	public List<String> getSources() {
		return sources;
	}
}
