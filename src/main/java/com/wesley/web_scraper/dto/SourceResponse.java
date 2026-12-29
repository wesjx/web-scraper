package com.wesley.web_scraper.dto;

import java.time.Instant;

import com.wesley.web_scraper.domain.Source;

public record SourceResponse(Long id, Long institutionId, String url, boolean active, Instant lastScrapedAt,
		String lastStatus, Instant createdAt) {

	public static SourceResponse from(Source s) {
		return new SourceResponse(s.getId(), s.getInstitution().getId(), s.getUrl(), s.isActive(),
				s.getLastScrapedAt(), s.getLastStatus(), s.getCreatedAt());
	}

}
