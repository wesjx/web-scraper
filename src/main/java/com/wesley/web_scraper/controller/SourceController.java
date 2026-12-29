package com.wesley.web_scraper.controller;

import java.net.URI;
import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.wesley.web_scraper.domain.Source;
import com.wesley.web_scraper.dto.CreateSourceRequest;
import com.wesley.web_scraper.dto.SourceResponse;
import com.wesley.web_scraper.dto.UpdateSourceRequest;
import com.wesley.web_scraper.service.SourceService;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/sources")
public class SourceController {

	private final SourceService service;

	public SourceController(SourceService service) {
		this.service = service;
	}

	@PostMapping
	public ResponseEntity<SourceResponse> create(@Valid @RequestBody CreateSourceRequest request) {
		Source created = service.create(request.institutionId(), request.url());
		return ResponseEntity.created(URI.create("/sources/" + created.getId())).body(SourceResponse.from(created));
	}

	@GetMapping
	public List<SourceResponse> list(@RequestParam(required = false) Long institutionId) {
		return service.list(institutionId).stream().map(SourceResponse::from).toList();
	}

	@GetMapping("/{id}")
	public SourceResponse get(@PathVariable Long id) {
		return SourceResponse.from(service.get(id));
	}

	@PatchMapping("/{id}")
	public SourceResponse update(@PathVariable Long id, @Valid @RequestBody UpdateSourceRequest request) {
		return SourceResponse.from(service.setActive(id, request.active()));
	}

}
