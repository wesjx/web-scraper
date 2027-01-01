package com.wesley.web_scraper.scraper.fetch;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PublicUrlValidatorTests {

	private static final String PUBLIC = "93.184.216.34";

	/** Fake DNS: names map to the given IP literals; IP literals resolve to themselves. */
	private final PublicUrlValidator validator = new PublicUrlValidator(rawHost -> {
		String host = rawHost.toLowerCase(java.util.Locale.ROOT);
		Map<String, String[]> table = Map.of("good.test", new String[] { PUBLIC }, "mixed.test",
				new String[] { PUBLIC, "10.0.0.7" }, "internal.test", new String[] { "192.168.1.10" }, "empty.test",
				new String[] {});
		if (table.containsKey(host)) {
			String[] ips = table.get(host);
			InetAddress[] out = new InetAddress[ips.length];
			for (int i = 0; i < ips.length; i++) {
				out[i] = InetAddress.getByName(ips[i]);
			}
			return out;
		}
		if (host.matches("[0-9a-fA-F:.]+") && (host.contains(":") || host.matches("[0-9.]+"))) {
			return InetAddress.getAllByName(host);
		}
		throw new UnknownHostException(host);
	});

	@ParameterizedTest
	@ValueSource(strings = { "http://127.0.0.1/", "http://127.1.2.3/", "http://10.1.2.3/", "http://172.16.0.1/",
			"http://172.31.255.255/", "http://192.168.0.1/", "http://169.254.169.254/latest/meta-data/",
			"http://[::1]/", "http://[fc00::1]/", "http://[fd12:3456::1]/", "http://[fe80::1]/",
			"http://[::ffff:127.0.0.1]/", "http://[::ffff:10.0.0.1]/", "http://[::ffff:169.254.169.254]/",
			"http://0.0.0.0/", "http://0.1.2.3/", "http://[::]/", "http://100.64.0.1/", "http://100.127.255.255/",
			"http://224.0.0.1/", "http://[ff02::1]/", "http://255.255.255.255/", "http://198.18.0.1/",
			"http://[64:ff9b::7f00:1]/", "http://[2002:7f00:1::1]/", "http://[2001:0:4136:e378:8000:63bf:3fff:fdd2]/",
			"http://[64:ff9b:1::1]/", "http://192.88.99.1/", "http://mixed.test/", "http://internal.test/" })
	void rejectsNonPublic(String url) {
		assertThatThrownBy(() -> validator.validate(url)).isInstanceOf(UnsafeUrlException.class);
	}

	@ParameterizedTest
	@ValueSource(strings = { "ftp://good.test/x", "file:///etc/passwd", "javascript:alert(1)", "data:text/html,x",
			"gopher://good.test/", "good.test/path", "http:///x", "" })
	void rejectsBadSchemeOrShape(String url) {
		assertThatThrownBy(() -> validator.validate(url)).isInstanceOf(UnsafeUrlException.class);
	}

	@Test
	void rejectsUnresolvableAndEmptyResolution() {
		assertThatThrownBy(() -> validator.validate("http://nxdomain.test/")).isInstanceOf(UnsafeUrlException.class);
		assertThatThrownBy(() -> validator.validate("http://empty.test/")).isInstanceOf(UnsafeUrlException.class);
	}

	@ParameterizedTest
	@ValueSource(strings = { "http://good.test/", "https://good.test:8443/a?b=c", "HTTPS://GOOD.test/",
			"http://93.184.216.34/", "http://172.32.0.1/", "http://100.128.0.1/", "http://[2606:2800:220:1::1]/" })
	void acceptsPublic(String url) {
		assertThatCode(() -> validator.validate(url)).doesNotThrowAnyException();
	}

	@Test
	void slowDnsFailsClosed() {
		PublicUrlValidator slow = new PublicUrlValidator(host -> {
			try {
				Thread.sleep(5_000);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			return new InetAddress[] { InetAddress.getByName(PUBLIC) };
		}, java.time.Duration.ofMillis(200));
		long start = System.nanoTime();
		assertThatThrownBy(() -> slow.validate("http://slow.test/")).isInstanceOf(UnsafeUrlException.class);
		org.assertj.core.api.Assertions.assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(3_000);
		slow.shutdown();
	}

}
