package com.wesley.web_scraper.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateInstitutionRequest(@NotBlank @Size(max = 255) String name) {
}
