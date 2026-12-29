package com.wesley.web_scraper.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.wesley.web_scraper.domain.Institution;

public interface InstitutionRepository extends JpaRepository<Institution, Long> {

	boolean existsByNameIgnoreCase(String name);

}
