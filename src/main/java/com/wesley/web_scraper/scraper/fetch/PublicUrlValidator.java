package com.wesley.web_scraper.scraper.fetch;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.wesley.web_scraper.config.ScraperProperties;

import jakarta.annotation.PreDestroy;

/**
 * SSRF guard: only http/https urls whose host resolves exclusively to public addresses are accepted.
 * Fails closed: an unresolvable host is rejected. DNS rebinding is only mitigated (see docs/architecture.md section 8).
 */
@Component
public class PublicUrlValidator {

	/** Resolves a host to all of its addresses. Injectable so tests can fake DNS. */
	@FunctionalInterface
	public interface HostResolver {
		InetAddress[] resolve(String host) throws UnknownHostException;
	}

	private final HostResolver resolver;
	private final Predicate<InetAddress> blockedPolicy;
	private final Duration dnsTimeout;
	private final ThreadPoolExecutor dnsExecutor;
	private static final Duration DEFAULT_DNS_TIMEOUT = Duration.ofSeconds(5);

	@Autowired
	public PublicUrlValidator(ScraperProperties props) {
		this(InetAddress::getAllByName, props.dnsTimeout());
	}

	public PublicUrlValidator(HostResolver resolver) {
		this(resolver, DEFAULT_DNS_TIMEOUT);
	}

	public PublicUrlValidator(HostResolver resolver, Duration dnsTimeout) {
		this(resolver, PublicUrlValidator::isNonPublic, dnsTimeout);
	}

	/**
	 * Package-private on purpose, and never fed from configuration: only tests may replace the address policy.
	 */
	PublicUrlValidator(HostResolver resolver, Predicate<InetAddress> blockedPolicy) {
		this(resolver, blockedPolicy, DEFAULT_DNS_TIMEOUT);
	}

	private PublicUrlValidator(HostResolver resolver, Predicate<InetAddress> blockedPolicy, Duration dnsTimeout) {
		this.resolver = resolver;
		this.blockedPolicy = blockedPolicy;
		this.dnsTimeout = dnsTimeout;
		// Small bounded pool: a hostile DNS server can occupy at most a few daemon threads, never the caller.
		this.dnsExecutor = new ThreadPoolExecutor(2, 4, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(16), r -> {
			Thread t = new Thread(r, "dns-resolver");
			t.setDaemon(true);
			return t;
		});
		this.dnsExecutor.allowCoreThreadTimeOut(true);
	}

	@PreDestroy
	void shutdown() {
		dnsExecutor.shutdownNow();
	}

	private InetAddress[] resolveWithTimeout(String host) throws UnknownHostException {
		Future<InetAddress[]> future;
		try {
			future = dnsExecutor.submit(() -> resolver.resolve(host));
		}
		catch (RejectedExecutionException e) {
			throw new UnknownHostException("resolver busy");
		}
		try {
			return future.get(dnsTimeout.toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (TimeoutException e) {
			future.cancel(true);
			throw new UnknownHostException("dns timeout");
		catch (InterruptedException e) {
			future.cancel(true);
			Thread.currentThread().interrupt();
			throw new UnknownHostException("interrupted");
		}
		catch (ExecutionException e) {
			throw new UnknownHostException("resolution failed");
		}
	}

	/** @throws UnsafeUrlException if the url must not be fetched */
	public void validate(String url) {
		URI uri;
		try {
			uri = new URI(url);
		}
		catch (URISyntaxException | NullPointerException e) {
			throw new UnsafeUrlException("url is malformed");
		}
		String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
		if (!scheme.equals("http") && !scheme.equals("https")) {
			throw new UnsafeUrlException("url must use http or https");
		}
		String host = uri.getHost();
		if (host == null || host.isBlank()) {
			throw new UnsafeUrlException("url must have a host");
		}
		if (host.startsWith("[") && host.endsWith("]")) {
			host = host.substring(1, host.length() - 1);
		}
		InetAddress[] addresses;
		try {
			addresses = resolveWithTimeout(host);
		}
		catch (UnknownHostException | RuntimeException e) {
			throw new UnsafeUrlException("url host cannot be resolved");
		}
		if (addresses == null || addresses.length == 0) {
			throw new UnsafeUrlException("url host cannot be resolved");
		}
		for (InetAddress address : addresses) {
			if (blockedPolicy.test(address)) {
				throw new UnsafeUrlException("url resolves to a private or non-public address");
			}
		}
	}

	/** Default policy: true for any address that is not a normal public unicast address. */
	static boolean isNonPublic(InetAddress address) {
		if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
				|| address.isSiteLocalAddress() || address.isMulticastAddress()) {
			return true;
		}
		byte[] b = address.getAddress();
		if (address instanceof Inet4Address) {
			return isNonPublicV4(b);
		}
		if (address instanceof Inet6Address) {
			return isNonPublicV6(b);
		}
		return true;
	}

	private static boolean isNonPublicV4(byte[] b) {
		int a = b[0] & 0xff;
		int c = b[1] & 0xff;
		int d = b[2] & 0xff;
		return a == 0 // 0.0.0.0/8
				|| a == 10 // RFC1918
				|| (a == 100 && c >= 64 && c <= 127) // CGNAT 100.64/10
				|| a == 127 // loopback
				|| (a == 169 && c == 254) // link-local, cloud metadata
				|| (a == 172 && c >= 16 && c <= 31) // RFC1918
				|| (a == 192 && c == 0 && d == 0) // 192.0.0.0/24 IETF protocol assignments
				|| (a == 192 && c == 0 && d == 2) // TEST-NET-1
				|| (a == 192 && c == 168) // RFC1918
				|| (a == 198 && (c == 18 || c == 19)) // benchmarking 198.18/15
				|| (a == 198 && c == 51 && d == 100) // TEST-NET-2
				|| (a == 203 && c == 0 && d == 113) // TEST-NET-3
				|| (a == 192 && c == 88 && d == 99) // 6to4 relay anycast 192.88.99.0/24
				|| a >= 224; // multicast, reserved, broadcast
	}

	private static boolean isNonPublicV6(byte[] b) {
		boolean first80Zero = true;
		for (int i = 0; i < 10; i++) {
			if (b[i] != 0) {
				first80Zero = false;
				break;
			}
		}
		int b10 = b[10] & 0xff;
		int b11 = b[11] & 0xff;
		// ::/96 (unspecified, loopback, IPv4-compatible) and ::ffff:0:0/96 (IPv4-mapped): check the embedded v4
		if (first80Zero && ((b10 == 0 && b11 == 0) || (b10 == 0xff && b11 == 0xff))) {
			if (b10 == 0xff) {
				return isNonPublicV4(new byte[] { b[12], b[13], b[14], b[15] });
			}
			return true;
		}
		// 64:ff9b::/96 NAT64: check the embedded v4
		if (b[0] == 0 && b[1] == 0x64 && (b[2] & 0xff) == 0xff && (b[3] & 0xff) == 0x9b) {
			boolean zeros = true;
			for (int i = 4; i < 12; i++) {
				if (b[i] != 0) {
					zeros = false;
				}
			}
			if (zeros) {
				return isNonPublicV4(new byte[] { b[12], b[13], b[14], b[15] });
			}
		}
		int b0 = b[0] & 0xff;
		int b1 = b[1] & 0xff;
		if (b0 == 0x20 && b1 == 0x02) {
			return true; // 6to4 2002::/16 embeds an arbitrary IPv4: blocked outright
		}
		if (b0 == 0x20 && b1 == 0x01 && b[2] == 0 && b[3] == 0) {
			return true; // Teredo 2001::/32
		}
		if (b0 == 0 && b1 == 0x64 && (b[2] & 0xff) == 0xff && (b[3] & 0xff) == 0x9b && b[4] == 0 && b[5] == 1) {
			return true; // 64:ff9b:1::/48 local-use NAT64
		}
		return (b0 & 0xfe) == 0xfc // fc00::/7 unique local
				|| (b0 == 0xfe && (b1 & 0xc0) == 0x80) // fe80::/10 link-local
				|| (b0 == 0xfe && (b1 & 0xc0) == 0xc0) // fec0::/10 site-local (deprecated)
				|| b0 == 0xff // multicast
				|| (b0 == 0x20 && b1 == 0x01 && b[2] == 0x0d && (b[3] & 0xff) == 0xb8); // 2001:db8::/32 documentation
	}

}
