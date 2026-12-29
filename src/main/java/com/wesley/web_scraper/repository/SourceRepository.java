package com.wesley.web_scraper.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.wesley.web_scraper.domain.Source;

public interface SourceRepository extends JpaRepository<Source, Long> {

	boolean existsByUrl(String url);

	@Query("select s from Source s join fetch s.institution order by s.id")
	List<Source> findAllWithInstitution();

	@Query("select s from Source s join fetch s.institution i where i.id = :institutionId order by s.id")
	List<Source> findByInstitutionId(Long institutionId);

}
