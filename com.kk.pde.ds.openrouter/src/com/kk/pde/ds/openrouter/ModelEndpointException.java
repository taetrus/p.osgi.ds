package com.kk.pde.ds.openrouter;

/**
 * A request to the model endpoint that gave no usable answer. {@link #getMessage()} is a text for the
 * user, on one line. It starts with a lowercase letter, so that a caller can put its own words before
 * it. It does not contain the API key.
 */
public final class ModelEndpointException extends Exception {

	private static final long serialVersionUID = 1L;

	/** Why there is no answer. */
	public enum Reason {
		/** OpenRouter needs an API key, and there is none. No request went out. */
		NO_KEY,
		/** No complete HTTP answer arrived, or the request was not possible. */
		NO_CONNECTION,
		/** The endpoint gave an error, or an answer that is not usable. See {@link ModelEndpointException#getStatus()}. */
		HTTP_STATUS
	}

	private final Reason reason;
	private final int status;

	ModelEndpointException(Reason reason, int status, String message) {
		super(message);
		this.reason = reason;
		this.status = status;
	}

	public Reason getReason() {
		return reason;
	}

	/**
	 * The HTTP status for {@link Reason#HTTP_STATUS}, else 0. It can be 200: some endpoints give an
	 * error with a success status.
	 */
	public int getStatus() {
		return status;
	}
}
