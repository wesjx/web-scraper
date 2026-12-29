package com.wesley.web_scraper.dto;

import jakarta.validation.constraints.NotNull;

public record UpdateSourceRequest(@NotNull Boolean active) {
}
