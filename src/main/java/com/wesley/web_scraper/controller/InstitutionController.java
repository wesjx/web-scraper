package com.wesley.web_scraper.controller;

import java.net.URI;
import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.wesley.web_scraper.domain.Institution;
import com.wesley.web_scraper.dto.CreateInstitutionRequest;
import com.wesley.web_scraper.dto.InstitutionResponse;
import com.wesley.web_scraper.service.InstitutionService;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/institutions")
public class InstitutionController {

	private final InstitutionService service;

	public InstitutionController(InstitutionService service) {
		this.service = service;
	}

	@PostMapping
	public ResponseEntity<InstitutionResponse> create(@Valid @RequestBody CreateInstitutionRequest request) {
		Institution created = service.create(request.name());
		return ResponseEntity.created(URI.create("/institutions/" + created.getId()))
				.body(InstitutionResponse.from(created));
	}

	@GetMapping
	public List<InstitutionResponse> list() {
		return service.list().stream().map(InstitutionResponse::from).toList();
	}

	@GetMapping("/{id}")
	public InstitutionResponse get(@PathVariable Long id) {
		return InstitutionResponse.from(service.get(id));
	}

}
