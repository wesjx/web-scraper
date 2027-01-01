package com.wesley.web_scraper.scraper.fetch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.wesley.web_scraper.config.PlaywrightBrowserProvider;
import com.wesley.web_scraper.config.ScraperProperties;
import com.wesley.web_scraper.scraper.fetch.FetchException.Reason;

/**
 * Runs a real headless Chromium against a local JDK HttpServer. Needs Chromium (Playwright downloads it on first
 * run); if it cannot be launched (e.g. offline) the tests are skipped, not failed. Select/exclude with tag "browser".
 */
@Tag("browser")
class PlaywrightFetcherIntegrationTests {

	private static final String CONTACT = "test@example.com";
	private static final InetAddress FAKE_PUBLIC = fakePublic();

	private static HttpServer server;
	private static int port;
	private static PlaywrightBrowserProvider browsers;
	private static final AtomicInteger secretHits = new AtomicInteger();
	private static final AtomicInteger counted = new AtomicInteger();
	private static final AtomicInteger redirectHops = new AtomicInteger();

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
		server.createContext("/js", ex -> {
			String html = new ClassPathResource("fixtures/js-page.html").getContentAsString(StandardCharsets.UTF_8)
					.replace("__PORT__", String.valueOf(port));
			respond(ex, 200, "text/html", html);
		});
		server.createContext("/secret", ex -> {
			secretHits.incrementAndGet();
			respond(ex, 200, "text/plain", "SECRET");
		});
		server.createContext("/to-private", ex -> redirect(ex, "http://127.0.0.1:" + port + "/secret"));
		server.createContext("/loop", ex -> {
			redirectHops.incrementAndGet();
			redirect(ex, "http://localhost:" + port + "/loop");
		});
		server.createContext("/to-js", ex -> redirect(ex, "http://localhost:" + port + "/js"));
		server.createContext("/sub-redirect", ex -> redirect(ex, "http://127.0.0.1:" + port + "/secret"));
		server.createContext("/xhr-redirect", ex -> respond(ex, 200, "text/html",
				"<p id=r>start</p><script>fetch('/sub-redirect').then(function(){document.getElementById('r').textContent='XHR_REACHED'})"
						+ ".catch(function(){document.getElementById('r').textContent='XHR_BLOCKED'});</script>"));
		server.createContext("/big", ex -> respond(ex, 200, "text/html", "<p>" + "x".repeat(1_500_000) + "</p>"));
		server.createContext("/pdf", ex -> respond(ex, 200, "application/pdf", "%PDF-1.4"));
		server.createContext("/many", ex -> respond(ex, 200, "text/html",
				"<p id=r>0</p><script>var n=0,i;for(i=0;i<10;i++){fetch('/count?'+i).then(function(){n++;document.getElementById('r').textContent='ok'+n;}).catch(function(){});}</script>"));
		server.createContext("/count", ex -> {
			counted.incrementAndGet();
			respond(ex, 200, "text/plain", "x");
		});
		server.createContext("/ua", ex -> respond(ex, 200, "text/html",
				"<p>UA=" + ex.getRequestHeaders().getFirst("User-Agent") + "</p>"));
		server.createContext("/missing", ex -> respond(ex, 404, "text/html", "<p>nope</p>"));
		server.createContext("/long", ex -> respond(ex, 200, "text/html", "<p>" + "word ".repeat(200) + "</p>"));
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

	private static InetAddress fakePublic() {
		try {
			return InetAddress.getByAddress(new byte[] { (byte) 93, (byte) 184, (byte) 216, 34 });
		}
		catch (java.net.UnknownHostException e) {
			throw new IllegalStateException(e);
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

	private static ScraperProperties props(int maxChars, int maxRedirects) {
		return new ScraperProperties(maxChars, Duration.ofSeconds(20), Duration.ofSeconds(40), maxRedirects, 1_000_000, 200, 20_000_000L, Duration.ofSeconds(5), CONTACT);
	}

	/** Test-only policy: allows loopback so the local server is reachable. The prod validator has no such switch. */
	private PlaywrightFetcher permissiveFetcher(int maxChars, int maxRedirects) {
		PublicUrlValidator allowAll = new PublicUrlValidator(InetAddress::getAllByName, addr -> false);
		return new PlaywrightFetcher(browsers, allowAll, props(maxChars, maxRedirects));
	}

	/** Real policy, but the host name "localhost" is faked to resolve to a public IP (literals stay literal). */
	private PlaywrightFetcher realPolicyFetcher(int maxRedirects) {
		PublicUrlValidator v = new PublicUrlValidator(
				host -> host.equals("localhost") ? new InetAddress[] { FAKE_PUBLIC } : InetAddress.getAllByName(host));
		return new PlaywrightFetcher(browsers, v, props(100_000, maxRedirects));
	}

	@Test
	void executesJavaScriptAndCleansHtml() {
		FetchedPage page = permissiveFetcher(100_000, 5).fetch("http://localhost:" + port + "/js");
		assertThat(page.title()).isEqualTo("JS page");
		assertThat(page.text()).contains("Static heading", "Rendered by JS 42");
		assertThat(page.text()).doesNotContain("placeholder", "fetch(");
		assertThat(page.truncated()).isFalse();
		assertThat(page.finalUrl()).isEqualTo("http://localhost:" + port + "/js");
	}

	@Test
	void sendsIdentifiableUserAgent() {
		FetchedPage page = permissiveFetcher(100_000, 5).fetch("http://localhost:" + port + "/ua");
		assertThat(page.text()).contains("UA=web-scraper-bot/1.0 (+mailto:" + CONTACT + ")");
	}

	@Test
	void truncatesLongPages() {
		FetchedPage page = permissiveFetcher(50, 5).fetch("http://localhost:" + port + "/long");
		assertThat(page.truncated()).isTrue();
		assertThat(page.text().length()).isLessThanOrEqualTo(50);
	}

	@Test
	void httpErrorFails() {
		assertThatThrownBy(() -> permissiveFetcher(1000, 5).fetch("http://localhost:" + port + "/missing"))
				.isInstanceOfSatisfying(FetchException.class, e -> assertThat(e.reason()).isEqualTo(Reason.HTTP_ERROR));
	}

	@Test
	void realPolicyBlocksLoopbackMainDocument() {
		int before = secretHits.get();
		assertThatThrownBy(() -> new PlaywrightFetcher(browsers, new PublicUrlValidator(props(1000, 5)), props(1000, 5))
				.fetch("http://127.0.0.1:" + port + "/secret"))
				.isInstanceOfSatisfying(FetchException.class, e -> assertThat(e.reason()).isEqualTo(Reason.BLOCKED_URL));
		assertThat(secretHits.get()).isEqualTo(before);
	}

	@Test
	void redirectFromAllowedHostToPrivateIpIsBlocked() {
		int before = secretHits.get();
		assertThatThrownBy(() -> realPolicyFetcher(5).fetch("http://localhost:" + port + "/to-private"))
				.isInstanceOfSatisfying(FetchException.class, e -> assertThat(e.reason()).isEqualTo(Reason.BLOCKED_URL));
		assertThat(secretHits.get()).isEqualTo(before);
	}

	@Test
	void subresourceRequestsToPrivateIpsAreBlocked() {
		int before = secretHits.get();
		FetchedPage page = realPolicyFetcher(5).fetch("http://localhost:" + port + "/js");
		assertThat(page.text()).contains("Rendered by JS 42", "PROBE_BLOCKED").doesNotContain("PROBE_REACHED");
		assertThat(secretHits.get()).isEqualTo(before);
	}

	@Test
	void redirectLoopIsCapped() {
		redirectHops.set(0);
		assertThatThrownBy(() -> realPolicyFetcher(3).fetch("http://localhost:" + port + "/loop"))
				.isInstanceOfSatisfying(FetchException.class,
						e -> assertThat(e.reason()).isEqualTo(Reason.REDIRECT_LIMIT));
		assertThat(redirectHops.get()).isLessThanOrEqualTo(5);
	}

	@Test
	void followsAllowedRedirectAndReportsFinalUrl() {
		FetchedPage page = realPolicyFetcher(5).fetch("http://localhost:" + port + "/to-js");
		assertThat(page.finalUrl()).isEqualTo("http://localhost:" + port + "/js");
		assertThat(page.text()).contains("Rendered by JS 42");
	}

	@Test
	void subresourceRedirectToPrivateIpIsBlocked() {
		int before = secretHits.get();
		FetchedPage page = realPolicyFetcher(5).fetch("http://localhost:" + port + "/xhr-redirect");
		assertThat(page.text()).contains("XHR_BLOCKED").doesNotContain("XHR_REACHED");
		assertThat(secretHits.get()).isEqualTo(before);
	}

	@Test
	void rejectsOversizedResponse() {
		assertThatThrownBy(() -> permissiveFetcher(1000, 5).fetch("http://localhost:" + port + "/big"))
				.isInstanceOfSatisfying(FetchException.class,
						e -> assertThat(e.reason()).isEqualTo(Reason.RESPONSE_TOO_LARGE));
	}

	@Test
	void rejectsNonHtmlMainDocument() {
		assertThatThrownBy(() -> permissiveFetcher(1000, 5).fetch("http://localhost:" + port + "/pdf"))
				.isInstanceOfSatisfying(FetchException.class,
						e -> assertThat(e.reason()).isEqualTo(Reason.UNSUPPORTED_CONTENT_TYPE));
	}

	@Test
	void normalizeIgnoresFragmentAndEmptyPath() {
		assertThat(PlaywrightFetcher.normalize("HTTP://Host:80#frag")).isEqualTo(PlaywrightFetcher.normalize("http://host:80/"));
	}

	@Test
	void subresourceCountIsCapped() {
		counted.set(0);
		ScraperProperties p = new ScraperProperties(100_000, Duration.ofSeconds(20), Duration.ofSeconds(40), 5,
				1_000_000, 3, 20_000_000L, Duration.ofSeconds(5), CONTACT);
		PublicUrlValidator allowAll = new PublicUrlValidator(InetAddress::getAllByName, addr -> false);
		new PlaywrightFetcher(browsers, allowAll, p).fetch("http://localhost:" + port + "/many");
		assertThat(counted.get()).isEqualTo(3);
	}

}
