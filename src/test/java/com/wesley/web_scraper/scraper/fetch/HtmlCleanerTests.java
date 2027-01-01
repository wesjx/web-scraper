package com.wesley.web_scraper.scraper.fetch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

class HtmlCleanerTests {

	private static String fixture() throws IOException {
		return new ClassPathResource("fixtures/sample.html").getContentAsString(StandardCharsets.UTF_8);
	}

	@Test
	void removesNoiseElements() throws IOException {
		String text = HtmlCleaner.clean(fixture(), 100_000).text();
		assertThat(text).doesNotContain("SCRIPT_TEXT", "COMMENT_TEXT", "NAV_TEXT", "FOOTER_TEXT", "NOSCRIPT_TEXT",
				"IFRAME_TEXT", "SVG_TEXT", "color: red");
	}

	@Test
	void removesHiddenElements() throws IOException {
		String text = HtmlCleaner.clean(fixture(), 100_000).text();
		assertThat(text).doesNotContain("HIDDEN_ATTR_TEXT", "ARIA_HIDDEN_TEXT", "DISPLAY_NONE_TEXT",
				"VISIBILITY_HIDDEN_TEXT");
		assertThat(text).contains("VISIBLE_STYLED_TEXT");
	}

	@Test
	void keepsStructureAndCollapsesWhitespace() throws IOException {
		HtmlCleaner.Cleaned c = HtmlCleaner.clean(fixture(), 100_000);
		assertThat(c.title()).isEqualTo("Computer Science");
		assertThat(c.truncated()).isFalse();
		assertThat(c.text()).startsWith("Bachelor in Computer Science\n");
		assertThat(c.text()).contains("Duration: 8 semesters.");
		assertThat(c.text()).contains("Intro\nsecond line");
		assertThat(c.text()).contains("- Algorithms\n- Databases");
		assertThat(c.text()).doesNotContain("  ").doesNotContain("\n\n\n");
	}

	@Test
	void truncatesAtMaxCharsAndFlags() throws IOException {
		HtmlCleaner.Cleaned c = HtmlCleaner.clean(fixture(), 20);
		assertThat(c.truncated()).isTrue();
		assertThat(c.text().length()).isLessThanOrEqualTo(20);
		assertThat(c.text()).startsWith("Bachelor in Computer");
	}

	@Test
	void notTruncatedWhenExactlyAtLimit() {
		HtmlCleaner.Cleaned c = HtmlCleaner.clean("<p>abcde</p>", 5);
		assertThat(c.truncated()).isFalse();
		assertThat(c.text()).isEqualTo("abcde");
	}

	@Test
	void doesNotSplitSurrogatePairs() {
		HtmlCleaner.Cleaned c = HtmlCleaner.clean("<p>ab\uD83D\uDE00cd</p>", 3);
		assertThat(c.truncated()).isTrue();
		assertThat(c.text()).isEqualTo("ab");
	}

	@Test
	void handlesEmptyAndNull() {
		assertThat(HtmlCleaner.clean("", 10).text()).isEmpty();
		assertThat(HtmlCleaner.clean(null, 10).text()).isEmpty();
	}

}
