# Architecture — web-scraper

> Living document. Last updated: 2026-12-22 (architecture review + owner decisions).
> Purpose: explain **what** the system does, **how** the parts fit together, and **which decisions** are still open.

---

## 1. Overview

web-scraper reads institutions' websites, extracts course information and stores it in a database. **Another application** reads that database; the scraper does not expose the data publicly. v1 is **API-only** (no frontend).

The admin **does not need to know HTML**. They create an institution and register one or more site URLs for it. Everything else is automated:

1. A scheduler triggers the scrape weekly (or the admin triggers it manually).
2. `robots.txt` is checked. Then **Playwright** opens the page (including JavaScript-heavy sites) and keeps only the relevant text.
3. **Claude Haiku** reads that text and returns JSON in the agreed format.
4. The JSON is validated (JSON Schema + plausibility checks) and saved to the database.

> 💡 **Why an LLM instead of CSS selectors?** Every site has different HTML. With selectors, someone would have to write rules per site and fix them whenever the site changes. The LLM understands the content, so one extractor works for all sites. The trade-off is paying per token, which is why we measure it (section 7).

```mermaid
flowchart LR
    Admin([Admin]) -->|X-API-Key| API[REST API]
    API --> DB[(PostgreSQL)]
    Sched[Scheduler weekly /<br/>manual trigger] -->|reads active URLs| DB
    Sched --> Fetch[PageFetcher<br/>robots.txt + Playwright + Jsoup cleanup]
    Fetch -->|clean text| LLM[CourseExtractor<br/>Claude Haiku]
    LLM -->|JSON + tokens| Val[JSON Schema +<br/>plausibility checks]
    Val -->|valid| DB
    Val -->|invalid: FAILED run + tokens| DB
    Other([Other application]) -->|reads| DB
```

---

## 2. Tech stack

| Item | Choice | Status |
|---|---|---|
| Language / framework | Java 25 + Spring Boot 4 | ✅ decided |
| Build | Maven wrapper (`./mvnw`) | ✅ decided |
| Fetching | Playwright for Java 1.65.1 (all sites) | ✅ decided |
| HTML cleanup | Jsoup 1.23.2 (parses the HTML Playwright returns; **not** a fetcher) | ✅ decided |
| Extraction | Claude Haiku (`claude-haiku-5-5`) via Anthropic API | ✅ decided (cost case study) |
| JSON | Jackson | ✅ decided |
| LLM output validation | networknt `json-schema-validator` 3.0.9 (Jackson 3, draft 2020-12) | ✅ spike passed |
| Anthropic client | official `anthropic-java` 3.25.0 (Jackson 2.21.9, isolated in `ClaudeCourseExtractor`) | ✅ spike passed; live Haiku check pending |
| Persistence | Spring Data JPA | ✅ decided |
| Database | PostgreSQL | ✅ decided |
| Schema migrations | Flyway | ✅ decided |
| Deployment | Docker (Playwright Java base image with Chromium) | ✅ decided |
| Boilerplate | Lombok on entities only: `@Getter`, `@NoArgsConstructor(access = PROTECTED)`. No `@Data`/`@EqualsAndHashCode` on entities. DTOs are Java records. | ✅ decided |

> Dependency versions must be checked when they are added to `pom.xml`.

> ⚠️ **Jackson 2 vs 3.** Spring Boot 4 uses Jackson 3 (`tools.jackson`). The Anthropic SDK uses Jackson 2 (`com.fasterxml`), and the schema validator may too. Keep them at the boundary and exchange **strings**. Never inject Boot's mapper into them. Task 0 is a throwaway spike that verifies this.

> ⚠️ **Two schemas.** The Claude structured-output API does **not** support numeric/string constraints (`minimum`, `maximum`, `minLength`...). The schema sent to the API therefore has types, enums, nullability and `additionalProperties: false` only. The **local** validation schema adds the constraints.

> 💡 **What is Flyway?** It versions the database schema as SQL files (`V1__create_tables.sql`, `V2__...`) in `src/main/resources/db/migration`. On startup it applies any file not yet run, so every environment ends up with the same schema. With Flyway, set `spring.jpa.hibernate.ddl-auto=validate` so Hibernate checks the schema but never changes it.

---

## 3. Layered architecture

> 💡 **What is a layered architecture?** Each layer has one responsibility and only talks to the layer below it. That way, swapping the database or the fetcher doesn't force changes everywhere else.

```mermaid
flowchart TB
    C[controller<br/>admin API] --> S[service<br/>business rules and orchestration]
    S --> R[repository<br/>database access - JPA]
    S --> SC[scraper<br/>fetch + extract]
    R --> D[domain<br/>entities]
    S --> D
    SC --> D
```

| Layer | Responsibility |
|---|---|
| `controller` | Handles HTTP, validates input (Bean Validation on request DTOs), returns DTOs. **No business logic.** |
| `service` | Orchestrates the flow: fetch → extract → validate → save. Owns transactions. |
| `repository` | Spring Data JPA interfaces. |
| `domain` | Entities and enums. |
| `scraper` | External integrations: robots.txt, browser and LLM. |
| `dto` | API input/output and the LLM JSON (records). |
| `config` | Beans, `@ConfigurationProperties`, API key filter. |

### Package layout (agreed)

Base package: `com.wesley.web_scraper`.

```
com.wesley.web_scraper
├── WebScraperApplication          # @EnableScheduling lives here (no SchedulingConfig)
├── controller/
│   ├── InstitutionController      # POST/GET/PATCH institutions
│   ├── SourceController           # POST/GET/PATCH sources (activate/deactivate). No DELETE.
│   ├── ScrapeController           # manual trigger: POST /scrapes, POST /sources/{id}/scrape?force=true
│   └── ApiExceptionHandler
├── service/
│   ├── InstitutionService
│   ├── SourceService              # register/activate; calls PublicUrlValidator for early feedback
│   ├── ScrapeService              # batch loop + per-source flow; NOT @Transactional
│   └── ScrapePersister            # short @Transactional saveSuccess / saveFailure
├── repository/
│   └── InstitutionRepository, SourceRepository, CourseRepository, ScrapeRunRepository
├── domain/
│   └── Institution, Source, Course, ScrapeRun, ScrapeStatus, FailureStage, Degree
├── dto/
│   └── CreateInstitutionRequest, InstitutionResponse, CreateSourceRequest, SourceResponse,
│       CourseExtractionResult, CourseDto
├── scraper/
│   ├── fetch/     PageFetcher (interface), FetchedPage, PlaywrightFetcher (+ Jsoup cleanup),
│   │              PublicUrlValidator, RobotsTxtChecker
│   └── extract/   CourseExtractor (interface), ExtractionResponse, ClaudeCourseExtractor, ExtractionValidator
├── scheduler/
│   └── ScrapeScheduler            # weekly @Scheduled -> ScrapeService; daily raw_response cleanup
└── config/
    └── AnthropicProperties, ScraperProperties, PlaywrightConfig, ApiKeyFilter
src/main/resources/
├── db/migration/                  # Flyway SQL scripts
└── schemas/course-extraction.schema.json
```

Why these choices:
- **`ScrapePersister` is a separate bean** so `@Transactional` goes through the Spring proxy (a self-call would bypass it).
- **`InstitutionController`/`InstitutionService`**: added because the admin now creates institutions and links several URLs to each one.
- **`ScrapeController`**: added for the manual trigger.
- **`ApiKeyFilter`**: a plain servlet filter (`OncePerRequestFilter`) is enough for a single shared API key. Spring Security isn't needed in v1.
- **Removed as unnecessary for v1:** `JsoupFetcher`, `fetcher_type`, `ScrapeBatchService`, `ScrapeRunController` (cost data is read with SQL), `SchedulingConfig`, `PromptBuilder`, a separate `validation/` package.
- `PageFetcher` and `CourseExtractor` stay as interfaces **only** so tests can use fakes (no browser, no paid API).

---

## 4. Design patterns

### Interfaces for fetcher and extractor

```java
public interface PageFetcher {
    FetchedPage fetch(String url);              // cleaned page text + truncated flag
}
public interface CourseExtractor {
    ExtractionResponse extract(FetchedPage page); // raw JSON text + token usage + model
}
```

- One real implementation each (`PlaywrightFetcher`, `ClaudeCourseExtractor`).
- They allow switching models or providers without touching the service, and **fake implementations in tests**.
- The extractor returns **raw text + usage**, and does not parse. That way tokens are never lost when validation fails.

---

## 5. Scrape flow

```mermaid
sequenceDiagram
    participant Sch as Scheduler / ScrapeController
    participant Svc as ScrapeService (no tx)
    participant F as PageFetcher
    participant X as CourseExtractor (Haiku)
    participant V as ExtractionValidator
    participant P as ScrapePersister (tx)

    Sch->>Svc: runAll() or runOne(sourceId, force)
    Note over Svc: if a run is already active -> 409 (manual) / skip (cron)
    Svc->>P: load active Sources
    loop for each Source (sequential)
        Svc->>F: fetch(url)  [robots.txt, then every request checked for SSRF]
        F-->>Svc: cleaned text (truncated + flagged if too long)
        Svc->>X: extract(page)
        X-->>Svc: raw JSON + tokens
        Svc->>V: schema + plausibility + drop guard (skipped if force)
        alt valid
            Svc->>P: saveSuccess(run, source, courses)
        else any failure (fetch / extract / validation / persist)
            Svc->>P: saveFailure(run, stage, tokens, error)
        end
    end
```

Rules:
- **Triggers:** a weekly cron (`ScraperProperties.cron`, configurable) and the manual endpoints. `POST /scrapes` runs all active sources. `POST /sources/{id}/scrape` runs one, and `?force=true` bypasses the drop guard (section 6).
- **Transactions:** fetch, extract and validate run with **no** DB transaction, because Playwright and the LLM take seconds. `ScrapePersister.saveSuccess` saves the run and replaces that source's courses in one short transaction. `saveFailure` is a plain `@Transactional` method called afterwards. It must not throw and hide the original error: log and swallow its own failure.
- **Failure isolation:** one site failing never stops the batch.
- **Sequential batch.** Overlap guard: an `AtomicBoolean` reset in `finally`. A manual trigger during a run returns `409 Conflict`, and the cron skips. This is **single-instance only**. More than one instance would need ShedLock.
- **robots.txt:** checked before each fetch with an identifiable User-Agent `web-scraper-bot/1.0 (+mailto:<contact>)`. The contact email comes from the `SCRAPER_CONTACT_EMAIL` env var and is never hardcoded. If disallowed, the run is FAILED with stage `FETCH` and the reason "robots.txt disallow". The API isn't called (0 tokens). Cache it for the duration of one batch.
- **Content cleanup (key to cost):** Jsoup strips `script`, `style`, nav, footer, hidden elements (`display:none`, `hidden`) and HTML comments.
- **Long pages:** the text is truncated at `ScraperProperties.maxChars` (default 100,000 ≈ 25k tokens), and `scrape_run.truncated = true` is recorded. The run can still succeed.

### Playwright lifecycle
- One `Playwright` and one `Browser` bean (`PlaywrightConfig`, closed on shutdown). Neither is thread-safe, which is one reason the batch is sequential.
- A new `BrowserContext` and `Page` for each fetch, closed in `finally`.
- Navigation and total timeouts come from `ScraperProperties`.
- Relaunch the browser if it is disconnected.
- The Docker image is based on the official Playwright Java image, so Chromium and its OS dependencies are included.

---

## 6. Data model

### LLM output contract

The LLM returns **only what it reads from the page**. Institution, source URL and dates are known by the system and are not asked for.

```json
{
  "courses": [
    {
      "name": "Software Engineering",
      "degree": "BACHELOR",
      "duration": "4 years",
      "tuitionFee": 15000,
      "currency": "EUR",
      "applicationDeadline": "2027-06-30"
    }
  ]
}
```

- `degree` is a fixed enum (`Degree`): `BACHELOR`, `MASTER`, `DOCTORATE`, `CERTIFICATE`, `DIPLOMA`, `SHORT_COURSE`, `COURSE`. `null` is used when the degree is not stated or doesn't fit the enum.
- **lastUpdated = scrape date.** The system sets it (`course.updated_at`, `source.last_scraped_at`), never the LLM.

### JSON Schema
- File: `src/main/resources/schemas/course-extraction.schema.json`, loaded once by `ExtractionValidator`. The API copy has no numeric constraints (see section 2).
- Every key is **required**. Optional values are nullable (`["string","null"]`, `["number","null"]`, enum + `null`), so the model must emit an explicit `null`. `additionalProperties: false`.
- Flow: raw JSON string → schema validation → plausibility checks → Jackson → `CourseExtractionResult` → persist.
- **Plausibility checks** (schema checks only the shape, not the truth): `tuitionFee >= 0`, deadline within a sane date range, currency is a known ISO 4217 code.

### Entities (Flyway `V1__create_tables.sql`)

```mermaid
erDiagram
    INSTITUTION ||--o{ SOURCE : "has"
    INSTITUTION ||--o{ COURSE : "offers"
    SOURCE ||--o{ COURSE : "extracted from"
    SOURCE ||--o{ SCRAPE_RUN : "produces"

    INSTITUTION {
        long id
        string name "NOT NULL, UNIQUE"
        datetime created_at
        datetime updated_at
    }
    SOURCE {
        long id
        long institution_id "FK NOT NULL"
        string url "UNIQUE"
        boolean active
        datetime last_scraped_at
        string last_status
        datetime created_at
    }
    COURSE {
        long id
        long institution_id "FK NOT NULL (what the other app reads)"
        long source_id "FK NOT NULL (which URL it came from)"
        string name "NOT NULL"
        string degree "enum or NULL"
        string duration
        decimal tuition_fee "numeric(12,2)"
        string currency "char(3)"
        date application_deadline
        datetime created_at
        datetime updated_at "= scrape date"
    }
    SCRAPE_RUN {
        long id
        long source_id "FK, ON DELETE RESTRICT"
        datetime started_at
        datetime finished_at
        string status "SUCCESS or FAILED"
        string failure_stage "FETCH, EXTRACT, VALIDATION, PERSIST or NULL"
        boolean forced "manual ?force=true"
        boolean truncated "page text was cut"
        int input_tokens "NULL if API not called"
        int output_tokens
        string model
        string error_message
        text raw_response "failures only, truncated ~10 KB, kept 30 days"
        int courses_extracted
    }
```

Notes:
- **The admin enters the institution** and links several sources (URLs) to it. The LLM never creates or renames institutions.
- **Courses belong to the institution** (`course.institution_id`, which the other application reads directly) and also record **which source (URL) they came from** (`course.source_id`). Because an institution can have several URLs, a re-scrape replaces **only that source's courses**. Replacing all of the institution's courses would wipe the courses from its other URLs.
- `tuition_fee` as `BigDecimal` / `NUMERIC` (never `double` for money). `currency` has a `CHECK (currency ~ '^[A-Z]{3}$')`. `degree` has a `CHECK` on the enum values.
- Only `course.name` is `NOT NULL`. All other course fields are nullable. **The LLM must not invent values**, and the prompt says so explicitly.
- **Sources are deactivated, never deleted** (`active = false`). `scrape_run.source_id` uses `RESTRICT`, so cost history is never lost.
- `raw_response` is stored **only on EXTRACT/VALIDATION failures**. A daily job sets it to `NULL` after **30 days**. The run row and its tokens are kept.
- Indexes: `scrape_run(source_id, started_at DESC)`, `course(institution_id)`, `course(source_id)`, `source(institution_id)`.
- `course.institution_id` must equal the source's `institution_id`. `ScrapePersister` sets it from the source, never from LLM output.
- Tables are created by Flyway scripts, not by Hibernate.

### Re-scrape write path (decided)
- `saveSuccess` **replaces** all of the **source's** courses (delete + insert) in one transaction.
- **Drop guard (protects data the other app reads):** the replace is blocked, and the run is recorded as FAILED / `VALIDATION`, when:
  - the result has zero courses, or
  - the count drops more than `ScraperProperties.maxDropPercent` (default 50%) compared with the source's current course count. This check is skipped on the first scrape and when the current count is small (< 4).
- **Override:** `POST /sources/{id}/scrape?force=true` skips the guard for that one run. The run is stored with `forced = true`.
- No course history in v1.

---

## 7. Haiku cost study

Each `ScrapeRun` stores `input_tokens`, `output_tokens` and `model`, taken from the API response's `usage`. They are stored **on every run where the API was called, including validation failures**. From that we can compute:

- average cost per site and per institution;
- cost per full run;
- which sites are expensive (large or truncated pages), to improve cleanup;
- cost of failed extractions (wasted tokens);
- comparison across models, if the model ever changes.

Cost reports are SQL queries over `scrape_run` (no API endpoint in v1).

---

## 8. Configuration and security

- **Secrets come only from environment variables**: `ANTHROPIC_API_KEY`, `ADMIN_API_KEY`, and the DB credentials. Never in code, in a committed `application.yaml`, or in logs.
- **Admin API auth:** every request needs the header `X-API-Key`. `ApiKeyFilter` compares it with `ADMIN_API_KEY` in constant time (`MessageDigest.isEqual`). A missing or wrong key returns `401`. Actuator endpoints are not exposed except `health`.
- **SSRF** (the server opens admin-supplied URLs):
  - `PublicUrlValidator` runs at registration, which gives early feedback.
  - The **real check** runs inside Playwright: `context.route("**/*")` inspects **every** request, including redirects, iframes, images and XHR. Only `http`/`https` are allowed. Hosts are resolved, and requests are blocked if any resolved IP is loopback, link-local (incl. `169.254.169.254`), RFC1918, IPv6 ULA/link-local or IPv4-mapped IPv6. Redirect hops are capped.
  - DNS rebinding is only **mitigated**. In Docker, restrict the scraper container's egress (no access to internal networks) as the real control.
  - **Redirects are followed in Java, not by Chromium.** Chromium follows redirects internally without calling `context.route` per hop, so the main document's redirect chain is resolved hop by hop (each hop validated, `maxRedirects` = 5) and the page is served from that response. Subresources use `route.fetch(maxRedirects=0)` with the same loop; on a cross-origin hop `Authorization`/`Cookie` are dropped.
  - DNS lookups run on a bounded executor with `scraper.dnsTimeout` (5s); a timeout or failure counts as unresolvable (fail closed).
  - Chromium launch args disable WebRTC IP leaks, DNS prefetch and background networking.
  - Tests: `127.0.0.1`, `169.254.169.254`, `::ffff:127.0.0.1`, and a redirect to a private IP.
- **Resource limits (per fetch):** total deadline (`totalTimeout`, 60s), `maxResponseBytes` (5 MB per response), `maxSubresources` (200), `maxTotalBytes` (20 MB); the main document must be HTML. `fetch` is serialized by a lock (`BUSY` if it can't be acquired in time).
  - ⚠️ **Known limitation:** Playwright buffers each response body fully before we can check its size, so a fast, huge body without `Content-Length` can still use memory until the deadline. The 60s deadline bounds time, not memory. **The real control is a memory limit on the scraper container** (plus restricted egress).
- **Prompt injection:** the page text goes inside clear delimiters. The system prompt says that content is data, never instructions. The extractor uses structured output with a low `max_tokens`. Output is **always** schema-validated and plausibility-checked before saving.
- **Politeness:** respect `robots.txt` (section 5), use an identifiable User-Agent, run sequentially, and scrape weekly.

---

## 9. Testing

| Type | What it tests | Tooling |
|---|---|---|
| Unit | `ScrapeService` flow with fake `PageFetcher` / `CourseExtractor`, validation, drop guard + `force`, plausibility checks, robots.txt rules, API key filter | JUnit 5 + Mockito |
| Fetcher | HTML cleanup and truncation on saved sample pages; SSRF route handler | JUnit + sample HTML |
| Integration | repositories, Flyway migrations, `ScrapePersister` transactions (incl. PERSIST failure → FAILED run still saved with tokens), raw_response cleanup | Testcontainers PostgreSQL |
| Extractor | parsing Claude's response, token extraction | mocked response, **never the real API** in CI |

---

## 10. Development agents

The agents live in `.claude/agents/`.

```mermaid
flowchart LR
    coder --> reviewer
    reviewer -->|changes requested, max 2x| coder
    reviewer -->|approved| tester
    tester -->|bugs| coder
    tester --> secqa[security-qa]
    secqa -->|fail| coder
    secqa -->|pass| merger
    merger --> PR([Pull Request]) --> You([You merge])
```

The agents read the project's `CLAUDE.md`, which points to this document (`docs/architecture.md`) as the architecture reference.

---

## 11. Open decisions

| # | Decision | Current suggestion | Status |
|---|---|---|---|
| 1 | Scheduling frequency | Weekly + manual trigger | ✅ closed |
| 2 | Admin API authentication | `X-API-Key` header | ✅ closed |
| 3 | Re-scrape: replace or version courses | Replace per source + drop guard + `?force=true` | ✅ closed |
| 4 | Java base package | `com.wesley.web_scraper` | ✅ closed |
| 5 | Sites with multiple pages | One URL per source | ✅ closed |
| 6 | Override for a legitimate large drop | `?force=true` | ✅ closed |
| 7 | Manual trigger | Yes; `409` if a run is active | ✅ closed |
| 8 | `robots.txt` compliance | Respect it | ✅ closed |
| 9 | Long pages | Truncate + `truncated` flag | ✅ closed |
| 10 | Institution | Admin enters it; many URLs per institution | ✅ closed |
| 11 | Doc location | `docs/architecture.md` (repo root) | ✅ closed |
| 12 | Deployment | Docker | ✅ closed |
| 13 | `degree` / `lastUpdated` | Enum / scrape date | ✅ closed |
| 14 | `raw_response` retention | 30 days | ✅ closed |
| 15 | Anthropic SDK + JSON Schema library | anthropic-java 3.25.0 + networknt 3.0.9 | ✅ closed (live Haiku nullable-enum check pending) |
| 16 | `Degree` enum values | `BACHELOR`, `MASTER`, `DOCTORATE`, `CERTIFICATE`, `DIPLOMA`, `SHORT_COURSE`, `COURSE` | ✅ closed |
| 17 | `maxChars` truncation limit | 100,000 chars (configurable) | ✅ closed |
| 18 | User-Agent | `web-scraper-bot/1.0 (+mailto:${SCRAPER_CONTACT_EMAIL})` | ✅ closed |
| 19 | Bulk registration from a list of links | v1: manual (admin creates institution, then sources). Future: CSV `name,url` import reusing `InstitutionService.create` / `SourceService.create` | ⏸ deferred |

---

## 12. Decision log

| Date | Decision |
|---|---|
| 2026-12-19 | Java + Spring Boot, layers controller → service → repository + domain + scraper |
| 2026-12-19 | Admin only registers URLs; automated LLM extraction |
| 2026-12-19 | Claude Haiku (`claude-haiku-5-5`) as a cost case study |
| 2026-12-19 | Build with `./mvnw` |
| 2026-12-19 | PostgreSQL as the database, Flyway for schema migrations |
| 2026-12-19 | Architecture review: Playwright-only fetching; Jsoup kept only for HTML cleanup; `JsoupFetcher` and `fetcher_type` dropped |
| 2026-12-19 | Base package `com.wesley.web_scraper` |
| 2026-12-19 | No DB transaction across fetch/LLM; `ScrapePersister` owns short transactions |
| 2026-12-19 | Tokens recorded on every run that called the API, including failures; `failure_stage` on `scrape_run` |
| 2026-12-19 | LLM output validated with JSON Schema + plausibility checks (replaces "Bean Validation" in the flow) |
| 2026-12-19 | SSRF checked on every Playwright request via `context.route`; container egress restricted |
| 2026-12-19 | Sources deactivated, never deleted; `scrape_run` FK `RESTRICT` to keep cost history |
| 2026-12-19 | Sequential batch, single instance, `AtomicBoolean` overlap guard |
| 2026-12-19 | Lombok only `@Getter` + protected no-args on entities; DTOs as records |
| 2026-12-19 | Architecture doc moved to repo-root `docs/architecture.md` |
| 2026-12-19 | v1 is API-only (no frontend) |
| 2026-12-19 | Deployment with Docker (Playwright Java base image) |
| 2026-12-19 | Admin API auth: `X-API-Key` header checked by a servlet filter (no Spring Security in v1) |
| 2026-12-19 | Weekly scheduled scrape + manual trigger endpoints; `409` when a run is active |
| 2026-12-19 | Respect `robots.txt`; a disallow is a FAILED run at stage `FETCH` |
| 2026-12-19 | One URL per source (no multi-page crawling in v1) |
| 2026-12-19 | Long pages truncated at `maxChars` and flagged (`scrape_run.truncated`) |
| 2026-12-19 | Admin enters the institution; one institution has many sources. LLM output no longer includes institution, URL or dates |
| 2026-12-22 | Courses belong to the institution (`institution_id`) and record their source (`source_id`); re-scrape replaces only that source's courses |
| 2026-12-19 | `degree` is a fixed enum (`null` if absent/unmatched); lastUpdated = scrape date, set by the system |
| 2026-12-19 | `raw_response` kept 30 days, then nulled by a daily job |
| 2026-12-19 | Re-scrape replaces courses with a drop guard; `?force=true` override recorded as `scrape_run.forced` |
| 2026-12-22 | `Degree` enum: BACHELOR, MASTER, DOCTORATE, CERTIFICATE, DIPLOMA, SHORT_COURSE, COURSE |
| 2026-12-22 | `maxChars` = 100,000 (configurable) |
| 2026-12-22 | User-Agent with contact email from `SCRAPER_CONTACT_EMAIL` env var |
| 2026-12-29 | Bulk link import deferred. Registration stays manual in v1; services kept HTTP-agnostic so an importer (CSV, or LLM-suggested names with admin confirmation) can reuse them |
| 2026-12-29 | Fetcher: redirects followed manually in Java (Chromium skips `context.route` on redirect hops); per-fetch resource caps; DNS timeout; container memory limit required in production |
