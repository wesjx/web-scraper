package com.wesley.web_scraper.domain;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "source")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Source {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "institution_id", nullable = false)
	private Institution institution;

	@Column(nullable = false, unique = true, length = 2048)
	private String url;

	@Setter
    @Column(nullable = false)
	private boolean active = true;

	@Column(name = "last_scraped_at")
	private Instant lastScrapedAt;

	@Column(name = "last_status", length = 32)
	private String lastStatus;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	public Source(Institution institution, String url) {
		this.institution = institution;
		this.url = url;
        this.createdAt = Instant.now();
	}

}
