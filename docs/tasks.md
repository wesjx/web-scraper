---
project: web-scraper
tags: [web-scraper, roadmap]
created: 2026-12-19
---
# Web Scraper — Tasks

> Each task ends with running, tested code and a commit. Flow per task: coder ↔ reviewer → tester → security-qa → I commit.
> May change after the architecture review (docs/architecture.md).

## 0. Compatibility spike
- [x] Spring Boot 4 (Jackson 3) + JSON Schema lib + Anthropic SDK (Jackson 2?) build together — Jackson 3.1.9 + networknt 3.0.9 (Jackson 3) + anthropic-java 3.25.0 (Jackson 2.21.9), no conflicts
- [ ] Haiku structured output accepts nullable fields — request body verified offline; live test (`StackCompatibilitySpikeTest`) pending `ANTHROPIC_API_KEY`
- [x] Move architecture.md to repo-root `docs/`
- **Done when:** a throwaway test proves all libs work together.

## 1. Project setup
- [x] Spring Boot project (Java 25, Maven wrapper)
- [x] `docker-compose.yml` with PostgreSQL
- [x] Flyway configured (`ddl-auto=validate`)
- [x] Health check endpoint (Actuator) working
- **Done when:** `./mvnw test` passes and the app starts connected to Postgres.

## 2. Source registration (admin API)
- [x] `Institution` + `Source` entities + Flyway migration (V1)
- [x] Repository + service
- [x] `POST/GET /institutions`, `POST/GET /sources`, `GET /sources/{id}`, `PATCH /sources/{id}` (activate/deactivate)
- [x] Integration tests with Testcontainers
- [x] `X-API-Key` header auth (`ApiKeyFilter`, `ADMIN_API_KEY` env var)
- **Done when:** admin can register and list URLs via API.

## 3. Page fetcher (Playwright)
- [ ] `PlaywrightFetcher` opens URL (all sites); Jsoup only cleans returned HTML
- [ ] Remove nav, footer, scripts, styles; size cap
- [ ] SSRF guard: block internal IPs on every request + tests
- [ ] Test with local HTML fixture
- **Done when:** given a URL, returns clean text.

## 4. AI extractor (Claude Haiku)
- [ ] Client for Claude API (`ANTHROPIC_API_KEY` env var)
- [ ] Prompt that returns JSON in the course schema (`null` for missing fields)
- [ ] Record input/output tokens
- [ ] Tests with mocked API (no cost)
- **Done when:** text in → JSON out, tokens logged.

## 5. Validation & mapping
- [ ] JSON Schema validation
- [ ] Map to `Institution` / `Course` (`BigDecimal` fees, ISO 4217 currency)
- [ ] Plausibility checks (fee ≥ 0, sane deadline, valid currency)
- [ ] Reject/flag invalid output
- **Done when:** invalid JSON never reaches the database.

## 6. Persistence & run log (ScrapePersister, short transactions)
- [ ] Flyway migrations for `Institution`, `Course`, `ScrapeRun`
- [ ] Save courses per institution, tagged with source; re-scrape replaces only that source's courses
- [ ] `ScrapeRun`: status, tokens (also on failures), failure_stage, model, finished_at, raw_response on failure only
- [ ] No cascade delete on scrape_run; sources deactivated, never deleted
- [ ] Drop guard + `?force=true` override; raw_response cleared after 30 days
- **Done when:** a scrape result is stored and readable by the other app.

## 7. Orchestration (scheduler)
- [ ] `@Scheduled` job runs all active sources
- [ ] One site failing does not stop the others
- [ ] Overlap guard, always reset after run
- [ ] Weekly cron + manual trigger endpoints (409 if a run is active); robots.txt respected
- **Done when:** full pipeline runs automatically end to end.

## 8. Cost case study
- [ ] Run with 5–10 real sites
- [ ] Report tokens and cost per site
- [ ] Estimate monthly cost for ~40 sites
- **Done when:** report ready to decide if Haiku is viable.

## Open decisions
All decided. See the decision log in docs/architecture.md (2026-12-19 / 2026-12-22).
