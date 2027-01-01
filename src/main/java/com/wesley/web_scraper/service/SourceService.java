package com.wesley.web_scraper.service;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.wesley.web_scraper.domain.Institution;
import com.wesley.web_scraper.domain.Source;
import com.wesley.web_scraper.repository.InstitutionRepository;
import com.wesley.web_scraper.repository.SourceRepository;
import com.wesley.web_scraper.scraper.fetch.PublicUrlValidator;
import com.wesley.web_scraper.scraper.fetch.UnsafeUrlException;

@Service
@Transactional(readOnly = true)
public class SourceService {

	static final int MAX_URL_LENGTH = 2048;

	private final SourceRepository sources;
	private final InstitutionRepository institutions;
	private final PublicUrlValidator urlValidator;

	public SourceService(SourceRepository sources, InstitutionRepository institutions,
			PublicUrlValidator urlValidator) {
		this.sources = sources;
		this.institutions = institutions;
		this.urlValidator = urlValidator;
	}

	@Transactional
	public Source create(Long institutionId, String rawUrl) {
		Institution institution = institutions.findById(institutionId)
				.orElseThrow(() -> new NotFoundException("Institution " + institutionId + " not found"));
		String url = normalizeAndValidate(rawUrl);
		try {
			urlValidator.validate(url);
		}
		catch (UnsafeUrlException e) {
			throw new InvalidUrlException(e.getMessage());
		}
		if (sources.existsByUrl(url)) {
			throw new ConflictException("Source url already exists");
		}
		return sources.saveAndFlush(new Source(institution, url));
	}

	public List<Source> list(Long institutionId) {
		return institutionId == null ? sources.findAllWithInstitution() : sources.findByInstitutionId(institutionId);
	}

	public Source get(Long id) {
		return sources.findById(id).orElseThrow(() -> new NotFoundException("Source " + id + " not found"));
	}

	@Transactional
	public Source setActive(Long id, boolean active) {
		Source source = sources.findById(id).orElseThrow(() -> new NotFoundException("Source " + id + " not found"));
		source.setActive(active);
		return source;
	}

	static String normalizeAndValidate(String rawUrl) {
		if (rawUrl == null || rawUrl.isBlank()) {
			throw new InvalidUrlException("url is required");
		}
		String url = rawUrl.trim();
		if (url.length() > MAX_URL_LENGTH) {
			throw new InvalidUrlException("url is too long (max " + MAX_URL_LENGTH + ")");
		}
		URI uri;
		try {
			uri = new URI(url);
		}
		catch (URISyntaxException e) {
			throw new InvalidUrlException("url is malformed");
		}
		String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
		if (!scheme.equals("http") && !scheme.equals("https")) {
			throw new InvalidUrlException("url must be an absolute http or https url");
		}
		if (uri.getHost() == null || uri.getHost().isBlank()) {
			throw new InvalidUrlException("url must have a host");
		}
		if (uri.getUserInfo() != null) {
			throw new InvalidUrlException("url must not contain credentials");
		}
		StringBuilder sb = new StringBuilder(scheme).append("://").append(uri.getRawAuthority().toLowerCase(Locale.ROOT));
		if (uri.getRawPath() != null) {
			sb.append(uri.getRawPath());
		}
		if (uri.getRawQuery() != null) {
			sb.append('?').append(uri.getRawQuery());
		}
		// Fragment is intentionally dropped: it is never sent to the server.
		return sb.toString();
	}

}
