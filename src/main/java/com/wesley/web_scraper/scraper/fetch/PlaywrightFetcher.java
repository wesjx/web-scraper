package com.wesley.web_scraper.scraper.fetch;

import java.net.URI;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.microsoft.playwright.APIResponse;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.Request;
import com.microsoft.playwright.Response;
import com.microsoft.playwright.options.RequestOptions;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.TimeoutError;
import com.microsoft.playwright.options.LoadState;
import com.microsoft.playwright.options.ServiceWorkerPolicy;
import com.microsoft.playwright.options.WaitUntilState;
import com.wesley.web_scraper.config.PlaywrightBrowserProvider;
import com.wesley.web_scraper.config.ScraperProperties;
import com.wesley.web_scraper.scraper.fetch.FetchException.Reason;

@Component
public class PlaywrightFetcher implements PageFetcher {

	private static final Logger log = LoggerFactory.getLogger(PlaywrightFetcher.class);

	private static final Set<String> SKIPPED_RESOURCES = Set.of("image", "font", "media");

	private final PlaywrightBrowserProvider browsers;
	private final PublicUrlValidator validator;
	private final ScraperProperties props;
	private final ReentrantLock fetchLock = new ReentrantLock();

	public PlaywrightFetcher(PlaywrightBrowserProvider browsers, PublicUrlValidator validator,
			ScraperProperties props) {
		this.browsers = browsers;
		this.validator = validator;
		this.props = props;
		if (props.contactEmail() == null || props.contactEmail().isBlank()) {
			log.warn("SCRAPER_CONTACT_EMAIL is blank: the User-Agent will not identify a contact. Set it in production.");
		}
	}

	/** Playwright and Browser are not thread-safe: fetches are serialized with a lock. */
	@Override
	public FetchedPage fetch(String url) {
		boolean locked;
		try {
			locked = fetchLock.tryLock(props.totalTimeout().toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new FetchException(Reason.BUSY, "interrupted while waiting for another fetch");
		}
		if (!locked) {
			throw new FetchException(Reason.BUSY, "another fetch is still running");
		}
		try {
			return doFetch(url);
		}
		finally {
			fetchLock.unlock();
		}
	}

	private FetchedPage doFetch(String url) {
		try {
			validator.validate(url);
		}
		catch (UnsafeUrlException e) {
			throw new FetchException(Reason.BLOCKED_URL, e.getMessage(), e);
		}
		long deadline = System.nanoTime() + props.totalTimeout().toNanos();
		AtomicReference<FetchException> failure = new AtomicReference<>();
		Browser browser = browsers.browser();
		try (BrowserContext context = browser.newContext(new Browser.NewContextOptions()
				.setUserAgent(props.userAgent()).setAcceptDownloads(false).setServiceWorkers(ServiceWorkerPolicy.BLOCK));
				Page page = context.newPage()) {
			context.routeWebSocket("**/*", ws -> ws.close());
			Map<String, APIResponse> prefetched = new ConcurrentHashMap<>();
			Budget budget = new Budget();
			context.route("**/*", route -> guard(route, failure, prefetched, deadline, budget));
			page.setDefaultTimeout(props.totalTimeout().toMillis());

			// Chromium follows redirects inside its network stack WITHOUT calling the route handler per hop, so
			// the main document's redirect chain is resolved here, hop by hop, each hop validated and counted.
			// The browser then navigates straight to the final url and is served the response already fetched.
			String navUrl;
			try {
				Resolved resolved = follow(url, "GET", deadline, (hop, timeoutMs, method, strip) -> context.request()
						.get(hop, RequestOptions.create().setMaxRedirects(0).setHeader("User-Agent", props.userAgent())
								.setTimeout(timeoutMs)));
				budget.addBytes(resolved.response());
				if (resolved.response().status() >= 400) {
					throw new FetchException(Reason.HTTP_ERROR, "HTTP " + resolved.response().status());
				}
				String contentType = header(resolved.response(), "content-type");
				String mime = contentType == null ? "" : contentType.split(";")[0].strip().toLowerCase(Locale.ROOT);
				if (!mime.equals("text/html") && !mime.equals("application/xhtml+xml")) {
					throw new FetchException(Reason.UNSUPPORTED_CONTENT_TYPE,
							"unsupported content type: " + (mime.isEmpty() ? "none" : mime));
				}
				prefetched.put(normalize(resolved.url()), resolved.response());
				navUrl = resolved.url();
			}
			catch (TimeoutError e) {
				throw new FetchException(Reason.TIMEOUT, "request timed out", e);
			}
			catch (PlaywrightException e) {
				log.debug("Prefetch failed: {}", firstLine(e));
				throw new FetchException(Reason.NAVIGATION_FAILED, "request failed", e);
			}

			Response response;
			try {
				response = page.navigate(navUrl, new Page.NavigateOptions().setWaitUntil(WaitUntilState.LOAD)
						.setTimeout(hopTimeoutMs(deadline)));
			}
			catch (TimeoutError e) {
				throw failureOr(failure, Reason.TIMEOUT, "navigation timed out", e);
			}
			catch (PlaywrightException e) {
				log.debug("Navigation failed: {}", firstLine(e));
				throw failureOr(failure, Reason.NAVIGATION_FAILED, "navigation failed", e);
			}
			if (failure.get() != null) {
				throw failure.get();
			}
			if (response != null && response.status() >= 400) {
				throw new FetchException(Reason.HTTP_ERROR, "HTTP " + response.status());
			}
			long remainingMs = (deadline - System.nanoTime()) / 1_000_000;
			if (remainingMs > 0) {
				try {
					page.waitForLoadState(LoadState.NETWORKIDLE, new Page.WaitForLoadStateOptions().setTimeout(remainingMs));
				}
				catch (TimeoutError e) {
					log.debug("Page did not reach network idle, using what is rendered");
				}
			}
			if (failure.get() != null) {
				throw failure.get();
			}
			String finalUrl = page.url();
			try {
				validator.validate(finalUrl);
			}
			catch (UnsafeUrlException e) {
				throw new FetchException(Reason.BLOCKED_URL, e.getMessage(), e);
			}
			HtmlCleaner.Cleaned cleaned = HtmlCleaner.clean(page.content(), props.maxChars());
			return new FetchedPage(url, finalUrl, cleaned.title(), cleaned.text(), cleaned.truncated());
		}
		catch (FetchException e) {
			throw e;
		}
		catch (TimeoutError e) {
			throw new FetchException(Reason.TIMEOUT, "fetch timed out", e);
		}
		catch (PlaywrightException e) {
			log.debug("Fetch failed: {}", firstLine(e));
			throw new FetchException(Reason.NAVIGATION_FAILED, "fetch failed", e);
		}
	}

	@FunctionalInterface
	private interface HopFetcher {
		/**
		 * @param method the method to use for this hop (a redirect may have turned a POST into a GET)
		 * @param stripSensitive true after a cross-origin redirect: drop Authorization/Cookie headers
		 */
		APIResponse get(String url, double timeoutMs, String method, boolean stripSensitive);
	}

	/** Per-fetch limits on subresource count and total bytes served to the browser. */
	private final class Budget {

		private final AtomicInteger subresources = new AtomicInteger();
		private final AtomicLong bytes = new AtomicLong();

		boolean allowSubresource() {
			return subresources.incrementAndGet() <= props.maxSubresources();
		}

		void addBytes(APIResponse response) {
			if (bytes.addAndGet(response.body().length) > props.maxTotalBytes()) {
				throw new FetchException(Reason.RESPONSE_TOO_LARGE,
						"total response size exceeds " + props.maxTotalBytes() + " bytes");
			}
		}

	}

	/** Per-request timeout: the navigation timeout, capped by what is left of the total deadline. */
	private double hopTimeoutMs(long deadline) {
		long remainingMs = (deadline - System.nanoTime()) / 1_000_000;
		if (remainingMs <= 0) {
			throw new FetchException(Reason.TIMEOUT, "total fetch timeout exceeded");
		}
		return Math.min(props.navigationTimeout().toMillis(), remainingMs);
	}

	private void checkSize(APIResponse response) {
		String length = header(response, "content-length");
		boolean tooLarge = false;
		if (length != null) {
			try {
				tooLarge = Long.parseLong(length.strip()) > props.maxResponseBytes();
			}
			catch (NumberFormatException ignored) {
				// fall through to the real body size
			}
		}
		if (!tooLarge) {
			tooLarge = response.body().length > props.maxResponseBytes();
		}
		if (tooLarge) {
			throw new FetchException(Reason.RESPONSE_TOO_LARGE,
					"response larger than " + props.maxResponseBytes() + " bytes");
		}
	}

	/** Key for the prefetched main document: no fragment, lowercase scheme/host, empty path as "/". */
	static String normalize(String url) {
		try {
			URI u = new URI(url);
			String path = u.getRawPath() == null || u.getRawPath().isEmpty() ? "/" : u.getRawPath();
			return new URI(u.getScheme() == null ? null : u.getScheme().toLowerCase(Locale.ROOT), u.getRawAuthority() == null ? null
					: u.getRawAuthority().toLowerCase(Locale.ROOT), null, null, null).toString()
					+ path + (u.getRawQuery() == null ? "" : "?" + u.getRawQuery());
		}
		catch (java.net.URISyntaxException | RuntimeException e) {
			int i = url.indexOf('#');
			return i < 0 ? url : url.substring(0, i);
		}
	}

	private record Resolved(String url, APIResponse response) {
	}

	/**
	 * Fetches {@code startUrl} and follows redirects manually: every hop (including the start) is validated
	 * against the SSRF policy before it is requested, and the number of hops is capped.
	 */
	private Resolved follow(String startUrl, String startMethod, long deadline, HopFetcher fetch) {
		String current = startUrl;
		String method = startMethod;
		boolean strip = false;
		for (int hops = 0;; hops++) {
			try {
				validator.validate(current);
			}
			catch (UnsafeUrlException e) {
				throw new FetchException(Reason.BLOCKED_URL, hops == 0 ? e.getMessage()
						: "redirect to a private or non-public address", e);
			}
			double timeoutMs = hopTimeoutMs(deadline);
			APIResponse response = fetch.get(current, timeoutMs, method, strip);
			String location = isRedirect(response.status()) ? header(response, "location") : null;
			if (location == null) {
				checkSize(response);
				return new Resolved(current, response);
			}
			if (hops >= props.maxRedirects()) {
				throw new FetchException(Reason.REDIRECT_LIMIT, "too many redirects (max " + props.maxRedirects() + ")");
			}
			try {
				String next = URI.create(current).resolve(location.strip()).toString();
				if (!sameOrigin(current, next)) {
					strip = true;
				}
				int status = response.status();
				if (!method.equals("GET") && !method.equals("HEAD")
						&& (status == 303 || ((status == 301 || status == 302) && method.equals("POST")))) {
					method = "GET";
				}
				current = next;
			}
			catch (IllegalArgumentException e) {
				throw new FetchException(Reason.NAVIGATION_FAILED, "invalid redirect location", e);
			}
		}
	}

	/** Runs for EVERY request (document, frames, xhr, scripts, ...). Images, fonts and media are dropped. */
	private void guard(Route route, AtomicReference<FetchException> failure, Map<String, APIResponse> prefetched,
			long deadline, Budget budget) {
		Request request = null;
		boolean mainDocument = false;
		try {
			request = route.request();
			mainDocument = request.isNavigationRequest() && request.frame().parentFrame() == null;
			String url = request.url();
			if (SKIPPED_RESOURCES.contains(request.resourceType())) {
				route.abort();
				return;
			}
			APIResponse cached = mainDocument ? prefetched.remove(normalize(url)) : null;
			if (cached == null && !mainDocument && !budget.allowSubresource()) {
				log.debug("Subresource aborted: host={} reason=subresource limit", hostOf(url));
				abortQuietly(route);
				return;
			}
			Request original = request;
			Resolved resolved = cached != null ? new Resolved(url, cached)
					: follow(url, original.method(), deadline, (hop, timeoutMs, method, strip) -> {
						Route.FetchOptions opts = new Route.FetchOptions().setUrl(hop).setMaxRedirects(0)
								.setTimeout(timeoutMs);
						if (!method.equalsIgnoreCase(original.method())) {
							opts.setMethod(method).setPostData(new byte[0]);
						}
						if (strip) {
							opts.setHeaders(strippedHeaders(original.headers(), !method.equalsIgnoreCase(original.method())));
						}
						return route.fetch(opts);
					});
			if (cached == null) {
				budget.addBytes(resolved.response());
			}
			route.fulfill(new Route.FulfillOptions().setResponse(resolved.response()));
		}
		catch (FetchException e) {
			if (mainDocument) {
				failure.compareAndSet(null, e);
			}
			else {
				log.debug("Subresource aborted: host={} reason={}", request == null ? "?" : hostOf(request.url()),
						e.reason());
			}
			abortQuietly(route);
		}
		catch (RuntimeException e) {
			// Fail closed: if the check or the fetch breaks, the request must not go out.
			log.debug("Route handler error, aborting request", e);
			abortQuietly(route);
		}
	}

	/** Headers for a cross-origin redirect hop: no credentials, and no body headers if the body was dropped. */
	private static Map<String, String> strippedHeaders(Map<String, String> original, boolean bodyDropped) {
		Map<String, String> out = new java.util.LinkedHashMap<>();
		for (Map.Entry<String, String> h : original.entrySet()) {
			String k = h.getKey().toLowerCase(Locale.ROOT);
			if (k.equals("authorization") || k.equals("cookie") || k.equals("proxy-authorization")
					|| (bodyDropped && (k.equals("content-type") || k.equals("content-length")))) {
				continue;
			}
			out.put(h.getKey(), h.getValue());
		}
		return out;
	}

	private static String hostOf(String url) {
		try {
			String h = URI.create(url).getHost();
			return h == null ? "?" : h;
		}
		catch (RuntimeException e) {
			return "?";
		}
	}

	private static void abortQuietly(Route route) {
		try {
			route.abort("blockedbyclient");
		}
		catch (RuntimeException ignored) {
			// request already handled or page closed
		}
	}

	private static boolean sameOrigin(String a, String b) {
		try {
			URI x = URI.create(a);
			URI y = URI.create(b);
			return x.getScheme().equalsIgnoreCase(y.getScheme()) && x.getHost().equalsIgnoreCase(y.getHost())
					&& effectivePort(x) == effectivePort(y);
		}
		catch (RuntimeException e) {
			return false;
		}
	}

	private static int effectivePort(URI u) {
		return u.getPort() >= 0 ? u.getPort() : ("https".equalsIgnoreCase(u.getScheme()) ? 443 : 80);
	}

	private static boolean isRedirect(int status) {
		return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
	}

	private static String header(APIResponse response, String name) {
		for (Map.Entry<String, String> h : response.headers().entrySet()) {
			if (h.getKey().equalsIgnoreCase(name)) {
				return h.getValue();
			}
		}
		return null;
	}

	private static FetchException failureOr(AtomicReference<FetchException> failure, Reason reason, String message,
			Throwable cause) {
		FetchException f = failure.get();
		return f != null ? f : new FetchException(reason, message, cause);
	}

	private static String firstLine(Throwable e) {
		String m = e.getMessage();
		if (m == null) {
			return e.getClass().getSimpleName();
		}
		int nl = m.indexOf('\n');
		return nl < 0 ? m : m.substring(0, nl);
	}

}
