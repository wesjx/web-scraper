package com.wesley.web_scraper.dto;

import java.time.Instant;

import com.wesley.web_scraper.domain.Institution;

public record InstitutionResponse(Long id, String name, Instant createdAt, Instant updatedAt) {

	public static InstitutionResponse from(Institution i) {
		return new InstitutionResponse(i.getId(), i.getName(), i.getCreatedAt(), i.getUpdatedAt());
	}

}
