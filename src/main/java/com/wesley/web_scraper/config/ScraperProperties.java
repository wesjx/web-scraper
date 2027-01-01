package com.wesley.web_scraper.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Scraper settings.
 *
 * @param maxChars page text is truncated at this many characters
 * @param navigationTimeout max time for the initial navigation (until the load event)
 * @param totalTimeout max time for the whole fetch, including waiting for the page to settle
 * @param maxRedirects max redirect hops followed for a request
 * @param maxResponseBytes max size of any single HTTP response body (main document or subresource)
 * @param maxSubresources max subresource requests served per fetch (the rest are aborted)
 * @param maxTotalBytes max total response bytes served per fetch (the rest are aborted)
 * @param dnsTimeout max time for one host resolution (a timeout is treated as unresolvable, fail closed)
 * @param contactEmail from {@code SCRAPER_CONTACT_EMAIL}. May be blank (the app still starts, e.g. in tests/dev):
 *        the User-Agent then has no mailto part and a warning is logged. Set it in production.
 */
@Validated
@ConfigurationProperties(prefix = "scraper")
public record ScraperProperties(
		@DefaultValue("100000") @Min(1) int maxChars,
		@DefaultValue("30s") @NotNull Duration navigationTimeout,
		@DefaultValue("60s") @NotNull Duration totalTimeout,
		@DefaultValue("5") @Min(0) int maxRedirects,
		@DefaultValue("5242880") @Min(1) long maxResponseBytes,
		@DefaultValue("200") @Min(0) int maxSubresources,
		@DefaultValue("20971520") @Min(1) long maxTotalBytes,
		@DefaultValue("5s") @NotNull Duration dnsTimeout,
		@DefaultValue("") String contactEmail) {

	public static final String BOT_NAME = "web-scraper-bot/1.0";

	public String userAgent() {
		if (contactEmail == null || contactEmail.isBlank()) {
			return BOT_NAME;
		}
		return BOT_NAME + " (+mailto:" + contactEmail.strip() + ")";
	}

}
