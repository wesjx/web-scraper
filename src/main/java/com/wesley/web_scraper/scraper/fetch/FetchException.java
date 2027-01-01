package com.wesley.web_scraper.scraper.fetch;

/** A fetch failed. {@link #reason()} classifies it; the message is safe to store in a failed run. */
public class FetchException extends RuntimeException {

	public enum Reason {
		/** The url (or a redirect, or the final url) points to a non-public address or a non-http(s) scheme. */
		BLOCKED_URL,
		REDIRECT_LIMIT,
		TIMEOUT,
		HTTP_ERROR,
		RESPONSE_TOO_LARGE,
		UNSUPPORTED_CONTENT_TYPE,
		/** Another fetch held the (single-browser) lock for the whole wait. */
		BUSY,
		NAVIGATION_FAILED
	}

	private final Reason reason;

	public FetchException(Reason reason, String message) {
		super(message);
		this.reason = reason;
	}

	public FetchException(Reason reason, String message, Throwable cause) {
		super(message, cause);
		this.reason = reason;
	}

	public Reason reason() {
		return reason;
	}

}
