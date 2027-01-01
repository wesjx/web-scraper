package com.wesley.web_scraper.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ScraperProperties.class)
public class PlaywrightConfig {

	/** Cheap to create (launches nothing); closed on context shutdown. */
	@Bean(destroyMethod = "close")
	PlaywrightBrowserProvider playwrightBrowserProvider() {
		return new PlaywrightBrowserProvider();
	}

}
