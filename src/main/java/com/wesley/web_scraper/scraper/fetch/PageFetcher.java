package com.wesley.web_scraper.scraper.fetch;

/** Fetches a page and returns its cleaned text. Kept as an interface so tests can use fakes (no browser).
 * Not necessarily safe to call concurrently: {@link PlaywrightFetcher} serializes calls with a lock. */
public interface PageFetcher {

	/**
	 * @throws FetchException if the page cannot be fetched (blocked URL, timeout, HTTP error, ...)
	 */
	FetchedPage fetch(String url);

}
