package com.wesley.web_scraper.scraper.fetch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.wesley.web_scraper.config.PlaywrightBrowserProvider;
import com.wesley.web_scraper.config.ScraperProperties;
import com.wesley.web_scraper.scraper.fetch.FetchException.Reason;

/** Limits and error classification of the fetcher, against a local server (loopback allowed in tests only). */
@Tag("browser")
class PlaywrightFetcherLimitsIntegrationTests {

	private static HttpServer server;
	private static int port;
	private static PlaywrightBrowserProvider browsers;

	@BeforeAll
	static void start() throws Exception {
		browsers = new PlaywrightBrowserProvider();
		try {
			browsers.browser();
		}
		catch (RuntimeException e) {
			browsers.close();
			Assumptions.abort("Chromium is not available: " + e.getMessage());
		}
		server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		port = server.getAddress().getPort();
		server.createContext("/ua", ex -> respond(ex, 200, "text/html",
				"<p>UA=" + ex.getRequestHeaders().getFirst("User-Agent") + "</p>"));
		server.createContext("/ok", ex -> respond(ex, 200, "text/html", "<p>OK_PAGE</p>"));
		server.createContext("/hop", ex -> {
			int n = Integer.parseInt(ex.getRequestURI().getQuery());
			redirect(ex, n == 0 ? "/ok" : "/hop?" + (n - 1));
		});
		server.createContext("/slow", ex -> {
			try {
				Thread.sleep(3000);
			}
			catch (InterruptedException ignored) {
				Thread.currentThread().interrupt();
			}
			try {
				respond(ex, 200, "text/html", "<p>late</p>");
			}
			catch (IOException ignored) {
				// client gave up
			}
		});
		server.createContext("/err404", ex -> respond(ex, 404, "text/plain", "not found"));
		server.createContext("/err500", ex -> respond(ex, 500, "text/plain", "boom"));
		server.createContext("/big-sub", ex -> respond(ex, 200, "text/html",
				"<p id=r>start</p><script>fetch('/huge').then(function(){document.getElementById('r').textContent='SUB_LOADED'})"
						+ ".catch(function(){document.getElementById('r').textContent='SUB_ABORTED'});</script>"));
		server.createContext("/huge", ex -> respond(ex, 200, "text/plain", "x".repeat(5000)));
		server.start();
	}

	@AfterAll
	static void stop() {
		if (server != null) {
			server.stop(0);
		}
		if (browsers != null) {
			browsers.close();
		}
	}

	private static void respond(HttpExchange ex, int status, String type, String body) throws IOException {
		byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
		ex.getResponseHeaders().add("Content-Type", type + "; charset=utf-8");
		ex.sendResponseHeaders(status, bytes.length);
		ex.getResponseBody().write(bytes);
		ex.close();
	}

	private static void redirect(HttpExchange ex, String location) throws IOException {
		ex.getResponseHeaders().add("Location", location);
		ex.sendResponseHeaders(302, -1);
		ex.close();
	}

	private static PlaywrightFetcher fetcher(ScraperProperties props) {
		PublicUrlValidator allowAll = new PublicUrlValidator(InetAddress::getAllByName, addr -> false);
		return new PlaywrightFetcher(browsers, allowAll, props);
	}

	private static ScraperProperties props(int maxRedirects, long maxBytes, String email) {
		return new ScraperProperties(100_000, Duration.ofSeconds(20), Duration.ofSeconds(40), maxRedirects, maxBytes, 200, 20_000_000L, Duration.ofSeconds(5), email);
	}

	private static String url(String path) {
		return "http://localhost:" + port + path;
	}

	private static void assertReason(String path, PlaywrightFetcher f, Reason reason) {
		assertThatThrownBy(() -> f.fetch(url(path))).isInstanceOfSatisfying(FetchException.class,
				e -> assertThat(e.reason()).isEqualTo(reason));
	}

	@Test
	void userAgentWithoutContactEmailHasNoMailto() {
		FetchedPage page = fetcher(props(5, 1_000_000, "")).fetch(url("/ua"));
		assertThat(page.text()).contains("UA=web-scraper-bot/1.0").doesNotContain("mailto");
	}

	@Test
	void followsRedirectChainUpToMaxRedirects() {
		FetchedPage page = fetcher(props(3, 1_000_000, "")).fetch(url("/hop?2"));
		assertThat(page.text()).contains("OK_PAGE");
		assertThat(page.finalUrl()).isEqualTo(url("/ok"));
	}

	@Test
	void failsWhenChainExceedsMaxRedirects() {
		assertReason("/hop?3", fetcher(props(3, 1_000_000, "")), Reason.REDIRECT_LIMIT);
	}

	@Test
	void totalDeadlineYieldsTimeout() {
		ScraperProperties p = new ScraperProperties(100_000, Duration.ofMillis(500), Duration.ofMillis(800), 5, 1_000_000, 200, 20_000_000L, Duration.ofSeconds(5), "");
		assertReason("/slow", fetcher(p), Reason.TIMEOUT);
	}

	@Test
	void oversizedSubresourceIsAbortedButPageLoads() {
		FetchedPage page = fetcher(props(5, 1000, "")).fetch(url("/big-sub"));
		assertThat(page.text()).contains("SUB_ABORTED").doesNotContain("SUB_LOADED");
	}

	@Test
	void http404WithPlainTextBodyIsHttpError() {
		assertReason("/err404", fetcher(props(5, 1_000_000, "")), Reason.HTTP_ERROR);
	}

	@Test
	void http500WithPlainTextBodyIsHttpError() {
		assertReason("/err500", fetcher(props(5, 1_000_000, "")), Reason.HTTP_ERROR);
	}

}
