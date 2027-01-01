package com.wesley.web_scraper.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Playwright;

/**
 * Owns the single Playwright + headless Chromium. Nothing is launched until {@link #browser()} is first called,
 * so contexts that never fetch (e.g. API tests) never start a browser. Relaunches Chromium if it disconnected.
 * Playwright objects are not thread-safe: callers must fetch sequentially.
 */
public class PlaywrightBrowserProvider implements AutoCloseable {

	private static final Logger log = LoggerFactory.getLogger(PlaywrightBrowserProvider.class);

	private Playwright playwright;
	private Browser browser;

	public synchronized Browser browser() {
		if (browser != null && browser.isConnected()) {
			return browser;
		}
		if (browser != null) {
			log.warn("Chromium disconnected, relaunching");
			closeQuietly();
		}
		if (playwright == null) {
			playwright = Playwright.create();
		}
		try {
			browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true).setArgs(java.util.List.of(
					"--force-webrtc-ip-handling-policy=disable_non_proxied_udp",
					"--disable-features=WebRtcHideLocalIpsWithMdns", "--dns-prefetch-disable",
					"--disable-background-networking")));
		}
		catch (RuntimeException e) {
			closeQuietly();
			throw e;
		}
		return browser;
	}

	@Override
	public synchronized void close() {
		closeQuietly();
	}

	private void closeQuietly() {
		try {
			if (browser != null) {
				browser.close();
			}
		}
		catch (RuntimeException e) {
			log.debug("Ignoring error closing browser", e);
		}
		try {
			if (playwright != null) {
				playwright.close();
			}
		}
		catch (RuntimeException e) {
			log.debug("Ignoring error closing playwright", e);
		}
		browser = null;
		playwright = null;
	}

}
