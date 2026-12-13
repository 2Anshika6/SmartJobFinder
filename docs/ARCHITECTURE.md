# JobFit architecture and engineering review

Reviewed on 2026-12-12 against repository revision `4065a34`. This document describes the running design represented by the source tree. [PLAN.md](PLAN.md) records the original design and [DEPLOY.md](DEPLOY.md) records the initial VPS runbook. The review covers repository code, migrations, tests and deployment configuration. Live vendor boards, cloud resources and provider accounts were outside the verification scope.

## Remediation update

The sections below preserve the architecture and findings at the reviewed revision. The follow-up implementation changes the following behaviors.

- Resume variant metadata, scans, downloads and application attachments check ownership. Application attachments also check the job. Catalog writes require a database-provisioned operator. The frontend clears its query cache on session changes and separates credential errors from session expiry.
- Production uses per-service environment variables and authenticates Spring-to-FastAPI requests. FastAPI accepts signed URLs for its configured S3 origin and caps downloads. Java validates the exact addresses supplied to its public-web connection resolver.
- A Flyway callback saves V9 history before V10 runs. A later migration restores history with an attributable owner. Unattributed rows remain available for verified operator reconciliation. Rows already deleted by V10 require a backup. [Deployment runbook](DEPLOY.md)
- Tailoring rejects PDF masters before queueing, exposes signed DOCX downloads, and moves exhausted requests to FAILED. Processing locks the variant and skips terminal replays. The skill check uses confirmed profile skills and validates source passages for proposed edits.
- Manual imports write their extraction events transactionally. Scraped postings use source-scoped identity. Complete board snapshots close missing postings, and incomplete snapshots leave earlier postings open. Extraction caches degraded results briefly and durably schedules another attempt.
- ATS comparisons carry the master and JD revision. Match summaries select current scores for open jobs. Upload reservations support cleanup after failed parsing or crashes. The outbox claims the earliest event per topic and key, and pipeline workers renew leases and reconcile abandoned runs.

The remediation passed all 81 backend tests, 33 AI-service tests and 3 frontend tests. Ruff, mypy, frontend lint and the production frontend build also passed. The production Redis service reached healthy in an isolated Compose project using a password with spaces. The temporary Docker resources were removed after the check. Provider calls in the application tests used fixtures.

## System overview

JobFit builds a shared catalog of engineering jobs, extracts requirements from job descriptions, and gives each user private fit scores, resume workflows and application tracking. Users submit applications manually. Java owns orchestration, persistence and scoring. Python handles document parsing and model calls. The browser calls Spring Boot over a same-origin REST API.

```mermaid
flowchart LR
    User[Browser and React SPA] --> Edge[Caddy in production or Vite proxy in development]
    Edge --> API[Spring Boot API, workers and scheduler]
    API --> PG[(PostgreSQL)]
    API --> Redis[(Redis cache, leases and throttling)]
    PG -->|Outbox relay in Spring Boot| Kafka[(Kafka)]
    Kafka -->|Spring Boot listeners| API
    API -->|Portal discovery and job scraping| Boards[Company career sites and ATS feeds]
    API -->|Upload and presign| S3[(S3 or LocalStack)]
    API -->|Internal HTTP| AI[FastAPI]
    AI -->|Presigned GET| S3
    AI --> Anthropic[Anthropic extraction]
    AI --> Gemini[Gemini tailoring]
```

| Component | Responsibilities and implementation |
| --- | --- |
| Frontend | React 19, TypeScript, Vite 8, React Router and TanStack Query. Pages cover jobs, job detail, companies, skill gaps, applications, runs and profile. `AuthContext` stores the local session. `api/client.ts` attaches bearer tokens and handles API errors. `api/hooks.ts` defines caching, polling and mutation invalidation. |
| Backend | Java 21 and Spring Boot 3.3.5 in one Maven application. Controllers expose JSON and multipart APIs. Domain packages own workflow logic. JPA manages most persistence, with JDBC used for the job upsert. Flyway applies migrations and Hibernate validates mappings on startup. |
| AI service | Python 3.11+ and FastAPI. `POST /extract` extracts JD requirements. `POST /resume/parse` parses PDF and DOCX. `POST /resume/tailor` rewrites DOCX. `GET /health` reports process health. The service has no database or Kafka consumer. |
| PostgreSQL | Durable system of record for the catalog, profiles, scoring results, applications, file references, workflow runs and outbox. See [Flyway migrations](../backend/src/main/resources/db/migration). |
| Kafka | Asynchronous handoff among Java listeners. The production Compose file uses a single KRaft broker with replication factor one and disables broker-side topic auto-creation. |
| Redis | Company and open-job list caches with a ten-minute default TTL, JD extraction cache with a 30-day TTL, fixed-duration scrape and portal-resolution leases, and per-host rate limiting via Lua. Redis availability affects workflows that consult leases, rate limits and caches. |
| S3 | Master resume and passed tailored DOCX bytes. PostgreSQL stores keys, object version IDs where available, hashes and parsed metadata. Java uploads and signs reads. Python retrieves files using signed URLs. LocalStack provides the development S3 profile. |

## Domain and ownership

| Data | Relationships and current constraints |
| --- | --- |
| `company`, `career_source` | A company has multiple sources. Company names are unique case-insensitively and source URLs are unique within a company. Source records carry vendor, strategy, approval status, confidence and scrape health. |
| `job`, `job_tech` | A company has multiple jobs. Uniqueness uses company ID and normalized JD hash. External IDs are indexed. Each job has one row per extracted skill with requirement level, confidence and evidence. |
| `user_profile`, `user_skill`, `job_match` | The profile is the account. V9 added nullable password hashes for legacy rows. Skills are unique per user and skill name. Matches are unique per job, user and scorer version. |
| `resume_master`, `resume_variant` | Masters belong to a user and deduplicate by content SHA-256 within that user. Variants link to one master and one job. Master ownership determines variant ownership. |
| `ats_scan`, `application` | V10 added user ownership. Applications are unique per job and user and can reference a variant. ATS scans are time-stamped history and may reference a variant. A BEFORE scan has no master ID column. |
| `pipeline_run`, `outbox` | Runs track producer-side progress and outcome. Outbox rows store typed JSON envelopes, target topic, record key, event ID, publish metadata and an optional run ID. |

### Authentication and access

Registration creates a profile and hashes the password with BCrypt. Login returns a stateless JWT whose subject carries the user ID. The backend requires authentication except for the auth routes and actuator health. The frontend persists the profile and token in browser local storage. There is no refresh-token flow. Profile, skills, master resume, matches, application list and ATS history use the authenticated user. Variant lookup, variant scanning and application attachment currently have ownership gaps described below.

Companies, career sources, jobs and pipeline runs are shared. The current security configuration gives all authenticated accounts the same access to shared mutations, including tracker ingest, source review and scrape initiation. Production may also use Cloudflare Access as described in the runbook. Spring Security still governs the backend routes behind it. [Security configuration](../backend/src/main/java/com/jobfinder/auth/SecurityConfig.java)

Resume contents can exist as original files in S3, parsed text and structured data in PostgreSQL, and edit diffs in variant metadata. Java signs object GETs for 15 minutes by default. Anthropic receives job description text for optional extraction. Gemini receives resume and JD content for tailoring. These provider calls are external data flows for deployment and privacy review. [S3 properties](../backend/src/main/java/com/jobfinder/s3/S3Properties.java), [Python extraction](../ai-service/app/extract.py) and [Python tailoring](../ai-service/app/tailor.py)

## Main workflows

### Catalog intake

1. Tracker ingest accepts an uploaded workbook or a configured server-side path. It copies the input to a temporary file before Apache POI parses the company tracker and its hyperlink relationships. The importer upserts company records, records the run and invalidates the company-list cache.
2. Portal resolution discovers possible career sites and ATS feeds. Candidates have a review status and can be approved or rejected. The HTTP client applies Redis throttling, site robots rules, outbound address checks and response limits.
3. A manual trigger or the nightly scheduler starts a scrape. The default schedule is 02:00 in the scheduler's timezone. Scrape and portal discovery use separate two-hour Redis leases. Only approved, non-manual sources with supported adapters can produce scraped jobs. Adapters cover Greenhouse, Lever, Ashby, SmartRecruiters and Workday. Resilience4j circuit breakers limit repeat failures.
4. Scraping writes `jobs.discovered` events to the outbox. The normalizer upserts by company and JD hash, refreshes the last-seen timestamp on a duplicate, and emits `jobs.normalized` on insert. Source identifiers and normalized JD hashes serve different purposes. The hash controls the actual identity today.
5. Manual job entry can preview text from a URL or accept pasted content. Creation commits the job first and invokes extraction in a separate call before returning. Duplicate content returns the existing job. Fit recomputation follows the extraction event asynchronously.

### Extraction and scoring

1. The extraction consumer loads the job and looks up the Redis key `jd:extract:<hash>:<promptVersion>`. On a miss, it calls FastAPI. Python combines deterministic taxonomy rules with Anthropic extraction when configured. The taxonomy path remains available when the model call fails.
2. Java verifies each skill's evidence against the JD, replaces stored skills, updates experience bounds and responsibilities, then emits `jd.extracted` in the same transaction.
3. Extraction triggers matching that job against all profiles. Profile updates trigger recomputation across open jobs for that user. The matching service commits one job and user pair at a time and publishes `match.computed` through the outbox.
4. Fit scorer v1 computes a 0–100 score from required skills (45%), experience (20%), responsibility overlap (15%), domain (10%) and preferred skills (10%). It labels scores of at least 75 strong fit, at least 50 stretch, and lower scores skip. The UI reads matches and aggregates missing skills through the skill-gap API. [Fit scorer](../backend/src/main/java/com/jobfinder/match/FitScorer.java)

### Resumes, ATS and applications

1. A user uploads a master PDF or DOCX. Java deduplicates content per user, uploads the object, calls Python with a signed read URL, and stores parse results including sections, bullets and skill hits. Newly detected skills are seeded with null proficiency for user review.
2. Tailoring selects the latest master, creates a PENDING variant and emits `resume.tailor.requested`. The listener supplies the JD, requirements, master URL and user skills to Python. Gemini proposes edits. The taxonomy-based claim guard checks for added skills and may request another rewrite. Java stores the decision and edit details, uploads a passed DOCX when present, then emits `resume.tailor.completed`. The browser polls the variant metadata.
3. ATS BEFORE scoring uses the stored master parse. ATS AFTER scoring reparses a passed variant from S3. Java runs the deterministic scorer and stores the results. Version 1 weights required keywords (35%), preferred keywords (10%), title (10%), experience (10%), parseability (15%), section completeness (10%) and formatting (10%). The delta endpoint compares the latest BEFORE and AFTER for a job and user when scorer versions agree.
4. Application tracking stores status, optional notes, first applied timestamp and an optional tailored variant. The frontend displays the user's tracked applications.

## Event delivery and operational boundaries

| Topic | Key | Producer → consumer |
| --- | --- | --- |
| `jobs.discovered` | Company ID | Scrape → normalization |
| `jobs.normalized` | Job ID | Normalization → extraction |
| `jd.extracted` | Job ID | Extraction → matching |
| `profile.updated` | User ID | Profile/skill changes → matching |
| `match.computed` | Job ID | Matching → available to subscribers, with no application listener in this revision |
| `resume.tailor.requested` | Variant ID | Tailor API → tailoring worker |
| `resume.tailor.completed` | Variant ID | Tailoring worker → available to subscribers, with the UI polling PostgreSQL through REST |

- The transactional outbox ties database writes to event intent. The relay polls every 500 ms by default, claims up to 100 rows using `FOR UPDATE SKIP LOCKED`, sends the batch, and records successful acknowledgments. A crash between broker acknowledgment and DB commit can cause redelivery. Domain-side idempotency varies by consumer.
- Kafka uses per-record acknowledgment, keyed partitions and a producer with idempotence enabled. The first three catalog pipeline topics have six partitions each, profile updates have one, and match and tailor topics have three each. These topics retain records for seven days. The JSON envelope carries event ID, type, schema version, creation time and payload. Non-blocking retry topics move retryable failures to approximately +5 minutes and +1 hour. Terminal failures are logged through dead-letter handlers. Retry topics and concurrent relay workers make ordering across failures conditional. [Topic definitions](../backend/src/main/java/com/jobfinder/events/KafkaTopicsConfig.java)
- The outbox carries the originating pipeline run ID where available. Kafka consumers restore it to the logging context and Java forwards it to Python as `X-Run-Id`. A successful snapshot of a scrape run describes producer progress, while normalization, extraction and matching can still be queued.
- S3 writes and provider calls sit outside PostgreSQL atomicity even when invoked inside a database transaction. This matters when a handler times out, retries or rolls back after a remote write.

## REST entry points

| Area | Routes |
| --- | --- |
| Account | `POST /api/auth/register`, `POST /api/auth/login` |
| Catalog | `GET/POST /api/companies`, `POST /api/ingest/tracker`, `GET/POST /api/career-sources`, `GET /api/career-sources/coverage`, `POST /api/career-sources/resolve`, `POST /api/career-sources/{id}/approve`, `POST /api/career-sources/{id}/reject` |
| Jobs and runs | `GET/POST /api/jobs`, `GET /api/jobs/{id}`, `POST /api/jobs/fetch-preview`, `POST /api/scrape`, `GET /api/pipeline-runs`, `GET /api/pipeline-runs/{id}` |
| Profile and matching | `GET/PUT /api/profile/me`, `GET /api/profile/me/skills`, `PUT /api/profile/me/skills/{skillId}`, `GET/POST /api/profile/me/resume`, `GET /api/matches`, `GET /api/matches/{jobId}`, `POST /api/matches/recompute`, `GET /api/skill-gap` |
| Resume and ATS | `POST /api/jobs/{jobId}/tailor` returns 202, `GET /api/resume/variants/{id}` returns metadata, `GET/POST /api/jobs/{jobId}/ats-scan`, `POST /api/resume/variants/{variantId}/ats-scan`, `GET /api/jobs/{jobId}/ats-delta` |
| Applications | `GET /api/applications`, `GET/PUT /api/jobs/{jobId}/application` |

Spring MVC validation and the exception handler expose problem details for several error classes. Authentication failures can come directly from Spring Security. The client handles both response shapes.

## Deployment and operations

Development uses Compose for PostgreSQL, Kafka and Redis, with optional Kafka UI and LocalStack. Vite serves the frontend on 5173 and proxies the API to Java on 8080. FastAPI defaults to 8000. Spring and Python can both read `infra/.env`. For host-run development with the LocalStack profile, set `S3_ENDPOINT=http://localhost:4566` so Java uploads to LocalStack and signs URLs Python can reach. Production runs six containers on one VPS. Caddy is the only externally published service, serves the built SPA with route fallback and proxies the API and actuator paths. Java and Python reach external providers and production resume storage is Amazon S3.

The GitHub workflow runs Java tests, Python tests plus Ruff, and frontend lint/build before publishing SHA-tagged Java, Python and Caddy images to GHCR. The deploy step rewrites the server's image tag and updates Compose over SSH. Startup applies Flyway migrations. Runtime setup requires a JWT signing key, database and Redis credentials, and a reachable object store for resume workflows. Anthropic credentials enable model-assisted extraction and Gemini credentials enable tailoring. The topology has one database and one broker, so container restart policies improve process recovery while the host and storage remain common failure points. [Environment example](../infra/.env.example), [production Compose](../infra/docker-compose.prod.yml) and [deployment workflow](../.github/workflows/deploy.yml)

## Bugs and risks in this revision

P0 means resolve before allowing multiple users or exposing the relevant deployment. P1 means core functionality, deployment or data correctness. P2 means a contained reliability, tooling or UX issue. Findings below follow from source and configuration review unless a test or runtime check is identified explicitly.

| Priority | Finding and impact | Recommended resolution and verification |
| --- | --- | --- |
| P0 | **Resume variant ownership is missing at three boundaries.** Variant GET calls an unscoped `findById` and returns edit details that can contain resume text. AFTER ATS scanning accepts a variant ID without owner verification. Application attachment accepts a variant without verifying ownership or that it belongs to the same job. [Variant service](../backend/src/main/java/com/jobfinder/resume/ResumeTailorService.java), [ATS service](../backend/src/main/java/com/jobfinder/ats/AtsScanService.java), [application service](../backend/src/main/java/com/jobfinder/application/ApplicationService.java) | Centralize owner-scoped variant lookup, enforce job consistency when attaching, and check auth before signing an object URL. Add two-account tests across all three paths. |
| P0 | **Shared mutations have no privilege boundary.** An ordinary signed-in account can change the shared catalog, manage source review and trigger infrastructure work. [Security configuration](../backend/src/main/java/com/jobfinder/auth/SecurityConfig.java) | Define operator roles for shared mutations. Keep personal workflow endpoints owner-scoped. Test action permissions for both roles. |
| P0 | **Outbound file fetches and secret distribution need stronger boundaries.** Python follows redirects when downloading a supplied URL without a destination allowlist or an enforced stream-size cap. Java's public-web fetcher validates addresses separately from the connection. Production passes the full shared environment file to Caddy, Java and Python, including credentials those processes may not need. [Python downloader](../ai-service/app/resume_parse.py), [Java fetcher](../backend/src/main/java/com/jobfinder/portal/PoliteHttpClient.java), [production Compose](../infra/docker-compose.prod.yml) | Restrict Python to authenticated backend callers and approved object storage destinations, enforce transfer limits, and use network egress policy for public-site fetching. Inject environment variables per service and isolate storage credentials to Java. |
| P1 | **Redis production healthcheck lacks the container password.** Production interpolates the password into the server command, but unlike dev Compose it does not inject `REDIS_PASSWORD` into Redis's container environment. The healthcheck uses that environment variable and can block backend startup. [Production Redis service](../infra/docker-compose.prod.yml) | Inject the healthcheck credential consistently and require `compose up --wait` to pass in a deployment smoke test. |
| P1 | **Backend tests depend on external JWT configuration.** Multiple Spring contexts failed during startup with an empty signing key in the first Maven run. The workflow does not supply a test JWT secret. [Backend configuration](../backend/src/main/resources/application.yml), [CI workflow](../.github/workflows/deploy.yml) | Supply a dedicated test-only signing key via common test configuration and keep required secret validation for real deployments. |
| P1 | **V10 deletes existing ATS scans and applications.** The migration assumes existing rows are disposable. Any upgraded environment with meaningful history loses it when Flyway runs. [V10 migration](../backend/src/main/resources/db/migration/V10__multi_tenant_application_and_ats_scan.sql) | Audit deployed schema versions and data first. Rehearse backup, ownership mapping and staged migration on a production-like copy. Preserve Flyway history for environments where V10 is already applied. |
| P1 | **Completed resume downloads are missing and PDF masters enter a DOCX-only path.** The API exposes a `downloadable` flag without an artifact endpoint or button. The upload path accepts PDF, but tailoring always opens the selected master as DOCX. [Variant endpoints](../backend/src/main/java/com/jobfinder/resume/ResumeVariantController.java), [Python tailor](../ai-service/app/tailor.py), [job detail UI](../frontend/src/pages/JobDetailPage.tsx) | Deliver a guarded download after fixing ownership. Store and expose supported master format. Reject unsupported tailoring inputs before queueing or implement an explicit PDF workflow. |
| P1 | **Failed tailoring can stay PENDING forever and replay can repeat the work.** The dead-letter handler only logs. Processing lacks a terminal-state check and can call Gemini, write S3 and emit completion again on redelivery. [Tailor listener](../backend/src/main/java/com/jobfinder/resume/ResumeTailorRequestedListener.java), [tailor service](../backend/src/main/java/com/jobfinder/resume/ResumeTailorService.java) | Persist explicit terminal failure with a safe reason and retry action. Make the terminal transition and completion event idempotent. Test timeout, duplicate delivery and a restart before consumer acknowledgment. |
| P1 | **The tailor skill allowlist treats every profile skill as approved.** The Java code sends seeded skills whose proficiency is still null. The Python guard checks taxonomy-detected additions, so its guarantees also exclude arbitrary claims outside that taxonomy. [Skill seeding](../backend/src/main/java/com/jobfinder/profile/UserProfileService.java), [claim guard](../ai-service/app/tailor.py) | Require explicit confirmation for user-approved claims. Preserve per-edit provenance, validate edits applied to the source, and present the guard's scope accurately in the UI. |
| P1 | **Scraping conflates job identity with JD content and never closes missing postings.** Same-company postings with identical text collapse, an edited JD can create a second open row, and rediscovery only refreshes timestamp and open state. [Job normalizer](../backend/src/main/java/com/jobfinder/job/pipeline/JobNormalizer.java), [scrape service](../backend/src/main/java/com/jobfinder/scrape/JobScrapeService.java) | Key scraped postings by source and external ID where stable. Keep the hash for revisions and extraction reuse. Reconcile missing postings only after a complete successful source snapshot. |
| P1 | **Manual job extraction can be lost after a partial failure.** Creation commits before extraction. A repeated request for the same JD returns the existing row and skips extraction, leaving a failed import unprocessed. [Job controller](../backend/src/main/java/com/jobfinder/job/JobController.java) | Write the extraction event in the job creation transaction. Track extraction progress and test recovery after AI downtime. |
| P1 | **ATS delta can compare unrelated master revisions or JD versions.** The service selects the newest scan for each phase and only validates the scorer version. A new master upload can change the baseline while the AFTER variant still belongs to an older master. [ATS delta service](../backend/src/main/java/com/jobfinder/ats/AtsScanService.java) | Record master ID and JD revision in scan records, and require an AFTER variant and its matching BEFORE baseline. Preserve historical rows with explicit provenance status. |
| P1 | **Personal query data persists through a same-tab account switch.** The global QueryClient has shared keys for personal results, and logout clears local storage without clearing private query entries. Cached data may briefly appear under a second login. [Auth context](../frontend/src/context/AuthContext.tsx), [query configuration](../frontend/src/main.tsx), [hooks](../frontend/src/api/hooks.ts) | Cancel and remove private queries on session change and scope private query keys to the active user. Exercise logout, rapid relogin and in-flight requests in a browser test. |
| P2 | **Authentication endpoints lack app-level throttling and password byte validation.** The login path invokes BCrypt with no account or client attempt limit in Spring. Registration's character-count constraint does not enforce its documented BCrypt byte limit for non-ASCII passwords. [Security configuration](../backend/src/main/java/com/jobfinder/auth/SecurityConfig.java), [auth validation](../backend/src/main/java/com/jobfinder/auth/AuthDtos.java) | Apply layered throttling and test password length at UTF-8 byte boundaries, or adopt a password encoder with an explicit migration path. |
| P2 | **401 handling leaves stale profile state and hides wrong-password errors.** The API client clears the token while leaving the stored profile used by the route guard. It also translates login failures into session expiry. [API client](../frontend/src/api/client.ts), [auth context](../frontend/src/context/AuthContext.tsx) | Centralize session invalidation and preserve credential errors on auth endpoints. Handle rejected form mutation promises while showing their errors. |
| P2 | **Email lookup and uniqueness use different rules.** Registration checks case-insensitively, while the DB constraint is case-sensitive and registration uses a check-then-insert. Concurrent requests can bypass the intended duplicate handling. Legacy rows with null password hashes also need an account-claim or reset path. [Auth service](../backend/src/main/java/com/jobfinder/auth/AuthService.java), [profile schema](../backend/src/main/resources/db/migration/V2__profile_and_matching.sql) | Enforce canonical email uniqueness in PostgreSQL after checking for conflicts, map duplicate-key races to 409, and define a verified reset or account-claim flow. |
| P2 | **Outbox ordering and failure progress differ from the relay comments.** All sends start before acknowledgement checks stop at a failure. Later rows may already be delivered and then resent, and multiple relay workers can claim adjacent same-key rows. A repeatedly failing head row can stall publication bookkeeping for the batch. [Outbox relay](../backend/src/main/java/com/jobfinder/outbox/OutboxRelay.java), [claim query](../backend/src/main/java/com/jobfinder/outbox/OutboxEventRepository.java) | Measure outbox backlog age, make consumers replay-safe, and adopt per-key ordering or version-aware updates where sequencing matters. Test partial acknowledgments and parallel relay workers. |
| P2 | **A crashed worker can leave runs marked RUNNING.** The run row is created before executor submission and leases have expiration without heartbeat or reconciliation. [Scrape service](../backend/src/main/java/com/jobfinder/scrape/JobScrapeService.java), [portal resolution](../backend/src/main/java/com/jobfinder/portal/PortalResolutionService.java) | Handle executor rejection, attach a renewable lease or heartbeat and reconcile abandoned runs on startup. |
| P2 | **Fallback extraction can outlive a transient outage.** The Python taxonomy-only result is returned normally after provider errors and Java can cache it for 30 days. Scraped JDs that have already normalized also have no routine re-enqueue on unchanged content. [Python extraction](../ai-service/app/extract.py), [Java extraction](../backend/src/main/java/com/jobfinder/extract/JdExtractionService.java) | Record extraction provenance and use a short TTL for degraded results. Add targeted reprocessing by model and prompt version. |
| P2 | **Match summaries can mix scoring versions.** The list endpoint returns all versions while the detail endpoint requires the active version. The jobs page reduces the list to one row per job, which can substitute a historical score after a scorer upgrade. The skill-gap endpoint also lacks an open-job filter. [Match controller](../backend/src/main/java/com/jobfinder/match/MatchController.java), [jobs page](../frontend/src/pages/JobsPage.tsx) | Use the active scorer and open-job status for summary views. Make historical scores explicitly queryable and verify a job with multiple scorer versions. |
| P2 | **Resume uploads can leave orphan objects.** S3 upload occurs before parsing and database persistence. Parser failure or DB rollback can leave a resume object without a database record. Duplicate uploads can also race before the content uniqueness constraint. [Resume upload](../backend/src/main/java/com/jobfinder/resume/ResumeService.java) | Use a durable upload reservation and reconcile or expire unreferenced staging objects. Test parser failure and concurrent upload of the same file. |
| P2 | **Existing static checks need cleanup.** Mypy reports four errors in the Gemini response handling and FastAPI middleware typing. Frontend lint reports three warnings, including the profile form's state reset pattern. [Tailor code](../ai-service/app/tailor.py), [FastAPI middleware](../ai-service/app/main.py), [profile UI](../frontend/src/pages/ProfilePage.tsx) | Narrow and validate the SDK response, type the middleware, add mypy to CI and verify edits survive a profile-query refresh. |

## Enhancement order

1. **Close access and rollout gaps.** Deliver owner-scoped variant access, operator permissions, per-container secrets and egress controls. Fix production Redis startup and rehearse the data migration. Add an authenticated scrape identity for Prometheus if external monitoring is in use. The current Cloudflare service-token instructions alone do not satisfy Spring's JWT check for metrics.
2. **Finish the resume workflow.** Offer an authenticated download, show eligible variants for the current job in the ATS panel, and expose terminal processing failures with retry. Persist provenance so ATS comparisons survive new uploads and JD changes. Add a browser test that follows upload → BEFORE → tailor → download → AFTER.
3. **Improve catalog and queue recovery.** Adopt stable posting identity and source snapshot reconciliation. Track extraction and matching progress independently of producer runs. Add outbox/backlog age, DLQ depth or arrival counters, abandoned runs and provider error metrics. Define safe replay procedures and retention for outbox and file artifacts.
4. **Make growth measurable.** Paginate catalog, matches and application lists before data volume grows. Profile the job-to-user matching fan-out and corpus rebuilds before splitting services. Code-split page routes and chart imports. The current frontend build emits a JavaScript entry chunk of about 693 kB before gzip.
5. **Update the operating docs.** Make the README point here for implemented behavior and add the required JWT setup. Refresh the deployment runbook for application auth, metrics access, Gemini configuration, production health verification, database and S3 restore testing, and staged rollout. Keep the plan as design history.

## Baseline verification

| Check | Result |
| --- | --- |
| AI-service pytest | 29 passed with one Starlette/AnyIO deprecation warning using the repository virtual environment. Tests did not validate live provider credentials or models. |
| AI-service Ruff | Passed for `app` and `tests`. |
| AI-service mypy | Four errors across `app/tailor.py` and `app/main.py` using the repository virtual environment. |
| Frontend lint and production build | Lint completed with three warnings. TypeScript and Vite production build passed with a chunk size warning. |
| Production Compose rendering | Confirmed the Redis healthcheck reads a variable absent from the Redis service environment. Rendering also showed database credentials assigned to Caddy and the AI service. This check used configuration rendering without starting the production stack. |
| Backend authentication rerun | All five `AuthApiTest` cases passed when Maven was given a dedicated test-only JWT key. |
| Full backend Maven and Testcontainers | Maven reported 69 tests, 28 passed and 41 errors. The failing Spring contexts reported an empty JWT signing key or skipped reinitialization after a context startup error. The full suite with a configured key remains unverified. |
