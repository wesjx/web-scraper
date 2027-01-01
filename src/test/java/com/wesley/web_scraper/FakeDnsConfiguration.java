package com.wesley.web_scraper;

import java.net.InetAddress;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import com.wesley.web_scraper.scraper.fetch.PublicUrlValidator;

/** API tests use fake host names: resolve any name to a public IP, literals stay literal (no real DNS). */
@TestConfiguration(proxyBeanMethods = false)
public class FakeDnsConfiguration {

	@Bean
	@Primary
	PublicUrlValidator fakeDnsPublicUrlValidator() {
		return new PublicUrlValidator(host -> {
			if (host.matches("[0-9.]+") || host.contains(":")) {
				return InetAddress.getAllByName(host);
			}
			return new InetAddress[] { InetAddress.getByAddress(new byte[] { (byte) 93, (byte) 184, (byte) 216, 34 }) };
		});
	}

}
