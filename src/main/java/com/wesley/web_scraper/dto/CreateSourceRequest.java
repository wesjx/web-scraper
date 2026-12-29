package com.wesley.web_scraper.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CreateSourceRequest(@NotNull Long institutionId, @NotBlank @Size(max = 2048) String url) {
}
