package com.wesley.web_scraper.scraper.fetch;

/**
 * Result of a fetch.
 *
 * @param url the requested url
 * @param finalUrl the url after redirects
 * @param title the document title (may be empty)
 * @param text cleaned, readable text, at most {@code scraper.max-chars} characters
 * @param truncated true if the text was cut at the limit
 */
public record FetchedPage(String url, String finalUrl, String title, String text, boolean truncated) {
}
