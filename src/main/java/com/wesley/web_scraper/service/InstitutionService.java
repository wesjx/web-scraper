package com.wesley.web_scraper.service;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.wesley.web_scraper.domain.Institution;
import com.wesley.web_scraper.repository.InstitutionRepository;

@Service
@Transactional(readOnly = true)
public class InstitutionService {

	private final InstitutionRepository repository;

	public InstitutionService(InstitutionRepository repository) {
		this.repository = repository;
	}

	@Transactional
	public Institution create(String name) {
		String normalized = name.trim();
		if (repository.existsByNameIgnoreCase(normalized)) {
			throw new ConflictException("Institution name already exists");
		}
		return repository.saveAndFlush(new Institution(normalized));
	}

	public List<Institution> list() {
		return repository.findAll();
	}

	public Institution get(Long id) {
		return repository.findById(id)
				.orElseThrow(() -> new NotFoundException("Institution " + id + " not found"));
	}

}
