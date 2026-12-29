package com.wesley.web_scraper.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.NotBlank;

/** Admin API settings. The app fails at startup if {@code ADMIN_API_KEY} is blank. */
@Validated
@ConfigurationProperties(prefix = "admin")
public record AdminProperties(@NotBlank String apiKey) {

	@Override
	public String toString() {
		return "AdminProperties[apiKey=***]";
	}

}
