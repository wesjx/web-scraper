package com.wesley.web_scraper.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;

class AdminPropertiesStartupTests {

	@Configuration
	@EnableConfigurationProperties(AdminProperties.class)
	static class Cfg {
	}

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withConfiguration(AutoConfigurations.of(ValidationAutoConfiguration.class))
			.withUserConfiguration(Cfg.class, ApiKeyFilter.class);

	@Test
	void startsWithKey() {
		runner.withPropertyValues("admin.api-key=abc").run(ctx -> {
			assertThat(ctx).hasNotFailed();
			assertThat(ctx).hasSingleBean(ApiKeyFilter.class);
		});
	}

	@Test
	void failsWhenBlank() {
		runner.withPropertyValues("admin.api-key=").run(ctx -> assertThat(ctx).hasFailed());
	}

	@Test
	void failsWhenWhitespaceOnly() {
		runner.withPropertyValues("admin.api-key=   ").run(ctx -> assertThat(ctx).hasFailed());
	}

	@Test
	void failsWhenMissing() {
		runner.run(ctx -> assertThat(ctx).hasFailed());
	}

}
