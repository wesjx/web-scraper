package com.wesley.web_scraper.scraper.fetch;

/** Thrown by {@link PublicUrlValidator} when a url must not be fetched (SSRF guard). */
public class UnsafeUrlException extends RuntimeException {

	public UnsafeUrlException(String message) {
		super(message);
	}

}
