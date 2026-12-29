package com.kk.pde.ds.rag.api;

/** An embedding request failed. The message is the cause, in words for the user. */
public final class EmbeddingException extends Exception {

	private static final long serialVersionUID = 1L;

	private final boolean inputRejected;

	/** The model endpoint failed, or the request could not go out. The next request fails too. */
	public EmbeddingException(String cause) {
		this(cause, false);
	}

	/**
	 * @param inputRejected true if the endpoint works, but refuses the text of this request.
	 *                      A request with a different text can succeed.
	 */
	public EmbeddingException(String cause, boolean inputRejected) {
		super(cause);
		this.inputRejected = inputRejected;
	}

	public boolean isInputRejected() {
		return inputRejected;
	}
}
