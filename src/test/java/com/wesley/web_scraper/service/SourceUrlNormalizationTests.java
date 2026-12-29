package com.wesley.web_scraper.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class SourceUrlNormalizationTests {

	@ParameterizedTest
	@NullAndEmptySource
	@ValueSource(strings = { "   ", "ftp://example.com/x", "javascript:alert(1)", "file:///etc/passwd",
			"data:text/html,x", "mailto:a@b.com", "/relative", "example.com", "//example.com/x", "http://",
			"https:///path", "https://user@example.com", "https://user:pw@example.com/a", "http://exa mple.com",
			"https://example.com/a b" })
	void rejectsInvalid(String url) {
		assertThatThrownBy(() -> SourceService.normalizeAndValidate(url)).isInstanceOf(InvalidUrlException.class);
	}

	@Test
	void rejectsOverMaxLength() {
		String url = "https://example.com/" + "a".repeat(SourceService.MAX_URL_LENGTH);
		assertThatThrownBy(() -> SourceService.normalizeAndValidate(url)).isInstanceOf(InvalidUrlException.class);
	}

	@Test
	void acceptsExactlyMaxLength() {
		String prefix = "https://example.com/";
		String url = prefix + "a".repeat(SourceService.MAX_URL_LENGTH - prefix.length());
		assertThat(SourceService.normalizeAndValidate(url)).isEqualTo(url);
	}

	@Test
	void trimsWhitespace() {
		assertThat(SourceService.normalizeAndValidate("  \thttps://example.com/a\n ")).isEqualTo("https://example.com/a");
	}

	@Test
	void lowercasesSchemeAndHostButKeepsPathCase() {
		assertThat(SourceService.normalizeAndValidate("HTTP://ExAmple.COM:8080/Path/X?Q=A#Frag"))
				.isEqualTo("http://example.com:8080/Path/X?Q=A");
	}

	@Test
	void keepsEncodedPathAndQuery() {
		assertThat(SourceService.normalizeAndValidate("https://example.com/a%20b?x=%2F"))
				.isEqualTo("https://example.com/a%20b?x=%2F");
	}

	@Test
	void acceptsHostOnly() {
		assertThat(SourceService.normalizeAndValidate("https://Example.com")).isEqualTo("https://example.com");
	}

}
