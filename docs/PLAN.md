# JobFit — AI Job Intelligence Platform · Implementation Plan

**Status:** design. Nothing built beyond a Spring Boot CRUD skeleton.
**Stack (fixed by requirement):** Java 21 · Spring Boot · **Kafka** · **Redis** · **PostgreSQL** · React + TypeScript · Python AI service.

**Scope:** Excel tracker → resolve career portals → scrape jobs → extract requirements → fit score + skill gap
→ tailor resume from S3 → ATS scan before/after → application package. Submission stays manual.

**Positioning:** not "it applies for me." It is *"it tells me which jobs are worth applying to, explains why,
and prepares the best application package for each."* Everything the system asserts — a match, a score, a
missing skill — traces back to a span of source text. That traceability is the difference between this and
an LLM wrapper.

---

## 0. What is actually on disk today (verified, not assumed)

| Thing | Reality |
|---|---|
| Tracker | `C:\Users\Anshika\Desktop\job_search_tracker.xlsx`, 4 sheets |
| Target sheet | `Company Tracker` — header row **5**, data rows **6–55** (exactly 50 companies) |
| Columns | A `#`, B `Company`, C `Tier`, D `HQ / Location`, E `Why Target`, F `LinkedIn People Search`, G `Careers Page`, H `Priority`, I `Status`, J `People Found`, K `Emails Sent`, L `Notes` |
| Link storage | Cells F/G show the literal text `LinkedIn Search` / `Careers`. The URL is **not in the cell value** — it is a worksheet hyperlink relationship. Read via POI `cell.getHyperlink().getAddress()`, never `getStringCellValue()`. |
| Backend | Spring Boot 3.3.5, Java 21, Postgres, Lombok, Maven. One `Job` entity + CRUD. Tests on H2. |
| Toolchain present | JDK 21.0.12, Maven 3.9.16, Python 3.13.2, Node **18.16.1**, git 2.35 |
| Toolchain missing | Docker, AWS CLI, Node 20+ |

### Three blockers found up front

**B1 — The "Careers Page" links are not career portals.** All 50 rows resolve to
`google.com/search?q=<Company>%20careers%20page`, with no exceptions. The real ATS URLs do not exist in the
file and must be produced by a one-time resolution phase (Phase 4a).

**B2 — Node 18 is too old.** Vite 7 / React 19 require Node ≥ 20.19.

**B3 — The workbook is open in Excel** (`~$job_search_tracker.xlsx` lock file present). Ingestion copies to a
temp path and reads the copy. Never write back — the spreadsheet is an input, not a database.

---

## 1. Architecture

```
                          ┌──────────────────────────┐
                          │  React + TypeScript      │
                          │  dashboard / job detail  │
                          └────────────┬─────────────┘
                                       │ REST
                          ┌────────────▼─────────────┐
                          │   Spring Boot API        │──────┐
                          │   + Scheduler            │      │ @Cacheable
                          └────────────┬─────────────┘      │
                                       │ outbox relay        │
   ┌───────────────────────────────────▼──────────────────┐  │
   │                      KAFKA                            │  │
   │  jobs.discovered → jobs.normalized → jd.extracted     │  │
   │                                    → match.computed   │  │
   └───┬──────────────┬──────────────┬──────────────┬──────┘  │
       │              │              │              │         │
  ┌────▼────┐   ┌─────▼─────┐  ┌─────▼─────┐  ┌─────▼─────┐   │
  │ Scraper │   │Normalizer │  │ Extractor │  │  Matcher  │   │
  │ workers │   │  + dedup  │  │  (LLM)    │  │ (scoring) │   │
  └────┬────┘   └─────┬─────┘  └─────┬─────┘  └─────┬─────┘   │
       │              │              │              │         │
       └──────────────┴──────┬───────┴──────────────┘         │
                             │                                │
              ┌──────────────▼──────────┐   ┌─────────────────▼──┐
              │        REDIS            │   │    POSTGRESQL      │
              │ rate limits · dedup set │   │  system of record  │
              │ LLM cache · idempotency │   │  + outbox table    │
              │ locks · read cache      │   └────────────────────┘
              └─────────────────────────┘
                             │
                  ┌──────────▼──────────┐        ┌──────────┐
                  │  Python ai-service  │───────►│  Claude  │
                  │  scrape · extract   │        │   API    │
                  │  parse · score · tailor │    └──────────┘
                  └──────────┬──────────┘
                             │
                       ┌─────▼─────┐
                       │    S3     │  master resume + tailored variants
                       └───────────┘
```

**Spring Boot** owns the system of record, the API, the scheduler, and every Kafka producer/consumer.
**Python `ai-service`** is stateless HTTP compute — scraping adapters, JD extraction, resume parsing, both
scorers, resume rewriting. It holds no DB connection and no AWS credentials; Java hands it presigned URLs.

**Why Python at all:** `pdfplumber`/`PyMuPDF`, `python-docx`, `spaCy`, `rapidfuzz`, `playwright` have no
equal-quality JVM counterparts, and resume parsing quality is the whole product. Consumers stay in Java so
the Kafka story is a Java story.

---

## 2. Event backbone (Kafka)

This is the section an interviewer will drill into, so it is specified properly.

### Why a broker here, honestly

The pipeline stages have wildly different latency and failure profiles: scraping is I/O-bound and fails when
portals go down; LLM extraction takes seconds, is rate-limited, costs money, and 429s; scoring is fast CPU;
tailoring is slow and user-triggered. Run that synchronously and one Workday timeout stalls the entire
nightly run, while an LLM 429 silently loses work. Decoupling the stages means each retries on its own
schedule and scales independently — and one `JobNormalized` event genuinely fans out to three consumers.

### Topics

| Topic | Key | Partitions | Produced by | Consumed by |
|---|---|---:|---|---|
| `jobs.discovered` | `company_id` | 6 | Scraper workers | Normalizer |
| `jobs.normalized` | `job_id` | 6 | Normalizer | Extractor, Indexer |
| `jd.extracted` | `job_id` | 6 | Extractor | Matcher |
| `profile.updated` | `user_id` | 1 | API | Matcher (triggers full recompute) |
| `match.computed` | `job_id` | 3 | Matcher | Notifier |
| `resume.tailor.requested` | `variant_id` | 3 | API | Tailor worker |
| `resume.tailor.completed` | `variant_id` | 3 | Tailor worker | Notifier |
| `*.retry.5m`, `*.retry.1h` | — | 3 | Error handler | Same consumer group, delayed |
| `*.dlq` | — | 1 | Error handler | Manual / Runs screen |

**Partition key = `company_id` on `jobs.discovered`** so all jobs from one company land on one partition,
consumed by one consumer in the group. Per-company ordering is free, and per-domain scrape politeness
becomes a natural property of the partitioning rather than something bolted on.

### Delivery semantics — the questions you will actually be asked

- **At-least-once, with idempotent consumers.** Kafka redelivers on rebalance or retry, so every consumer is
  idempotent: `jobs.normalized` carries `jd_hash`, and the DB has `UNIQUE(company_id, jd_hash)`. A duplicate
  is an upsert no-op, not a duplicate row. *Exactly-once is not attempted* — idempotency is cheaper and
  simpler than transactional producers, and this workload does not need EOS.
- **Manual offset commit after the DB transaction commits.** `enable.auto.commit=false`,
  `AckMode.MANUAL_IMMEDIATE`. Auto-commit can advance the offset before your write lands and silently drop a
  record on crash.
- **Transactional outbox for the dual-write problem.** The API cannot atomically write Postgres *and* publish
  to Kafka. So it writes both the row and an `outbox` row in one transaction; a relay polls `outbox` and
  publishes. This is the single best design detail in the project — know why it exists.
- **Non-blocking retry, then DLQ.** Spring Kafka `@RetryableTopic` with exponential backoff onto
  `.retry.5m` / `.retry.1h`, terminating in `.dlq`. A poison message must never block a partition. DLQ depth
  is surfaced on the Runs screen.
- **Consumer lag** exported via Micrometer, visible on the dashboard.
- **Schema:** JSON with an explicit `schemaVersion` field; consumers tolerate unknown fields. Avro + Schema
  Registry is the "at scale" answer — know it, don't build it.

---

## 3. Redis — what each key actually does

Kafka creates the condition that makes Redis necessary: multiple consumer instances mean in-process state no
longer works.

| Use | Key shape | Why Redis specifically |
|---|---|---|
| **Per-domain scrape rate limit** | `rl:domain:{host}` | Token bucket via a Lua script (atomic check-and-decrement). Multiple scraper consumers share one budget; an in-process limiter cannot. |
| **Global LLM rate limit** | `rl:anthropic:tokens` | Same reason — the Anthropic quota is per account, not per pod. |
| **Dedup pre-filter** | `seen:job:{jd_hash}` (SETNX, 30d TTL) | ~95% of jobs are unchanged since yesterday. A Redis hit skips the Postgres round trip entirely. Postgres remains the source of truth; Redis is a cheap first check. |
| **LLM response cache** | `jd:extract:{jd_hash}:{promptVersion}` (30d) | The largest cost lever in the system. A re-scraped unchanged JD costs zero. |
| **Consumer idempotency** | `processed:{topic}:{eventId}` (SETNX, 7d) | Cheap guard for non-DB side effects (notifications) where a unique index cannot help. |
| **Scheduler lock** | `lock:nightly-run` (SET NX PX) | Only one instance triggers the nightly pipeline. |
| **Dashboard read cache** | Spring `@Cacheable` on job lists + fit scores | Cheap, visible win on the UI. |
| **Session store** | Spring Session | Only if/when Spring Security multi-user lands. |

Rule: **Redis is never the source of truth.** Every key is either a cache, a lock, or a counter. Any of them
can be flushed and the system still produces correct results — only slower and more expensively.

---

## 4. Data model (PostgreSQL, Flyway-managed)

```
company           id, name, tier, hq_location, why_target, priority, status,
                  linkedin_search_url, tracker_careers_url, source_row, notes
career_source     id, company_id, ats_vendor(enum), portal_url, api_endpoint,
                  scrape_strategy(API | JSON_POST | HTML | HEADLESS | MANUAL),
                  verified_at, last_ok_at, consecutive_failures
job               id, company_id, external_id, title, location, remote_type,
                  employment_type, posted_at, apply_url, jd_raw, jd_hash,
                  min_yoe, max_yoe, role_family, first_seen_at, last_seen_at, is_open
                  UNIQUE(company_id, jd_hash)          ← consumer idempotency
job_tech          job_id, skill, category, requirement(REQUIRED|PREFERRED),
                  confidence, evidence_span
user_profile      id, name, email, total_yoe, target_roles[], target_locations[]
user_skill        user_id, skill, category, proficiency(1-5), years, last_used_at,
                  evidence_resume_bullet_id
job_match         id, job_id, user_id, fit_score, subscores_json, matched_skills[],
                  partial_skills[], missing_skills[], recommendation, scorer_version
resume_master     id, s3_bucket, s3_key, s3_version_id, filename, content_sha256,
                  parsed_text, parsed_json, uploaded_at
resume_variant    id, master_id, job_id, s3_key, s3_version_id, model, prompt_version,
                  diff_json, claim_guard_status, created_at
ats_scan          id, job_id, resume_ref(MASTER|VARIANT), variant_id,
                  phase(BEFORE|AFTER), total_score, subscores_json,
                  missing_keywords, warnings, scorer_version
application       id, job_id, variant_id, status, applied_at, notes
outbox            id, aggregate_type, aggregate_id, topic, payload_json,
                  created_at, published_at            ← dual-write fix
pipeline_run      id, kind, started_at, finished_at, status, stats_json, error
```

---

## 5. Design decisions

**D1 — Scorers are deterministic code, never an LLM.**
The LLM extracts *structure*; Java computes the *percentage*. An LLM-generated score varies run to run, which
destroys the before/after comparison and makes the number unexplainable. Fixed weights, versioned,
golden-file tested. The LLM writes; the scorer judges; never the same component.

**D2 — Tailoring may re-emphasize, never invent.**
Extract the claim set from the master resume, extract it again from the tailored output, reject if the
tailored set is not a subset of master ∪ approved additions. A gate, not a prompt instruction.

**D3 — The system never submits an application.** No stored portal credentials, no CAPTCHA circumvention.

**D4 — Polite scraping, aggressive caching.** `robots.txt` respected, jitter, per-domain concurrency 1
(enforced in Redis), `jd_hash` cache.

**D5 — Two scores, not one.**

| | Fit score (Phase 8a) | ATS score (Phase 8b) |
|---|---|---|
| Compares | user profile ↔ JD | resume *document* ↔ JD |
| Answers | "should I apply?" | "will an ATS parse and rank this?" |
| Changes when tailoring? | No — profile is fixed | Yes — that is the point |
| Drives | triage across hundreds of jobs | the before/after delta |

**D6 — Kafka and Redis are in scope by requirement, and are designed to earn it.**
The workload alone (50 companies, low thousands of rows, nightly) would not demand a broker. The stated
requirement is learning and demonstrating event-driven architecture, which is legitimate — so the bar is that
every piece must survive interview questioning. That means: a real fan-out, a real partition-key rationale,
idempotent consumers with a named idempotency key, manual offset commits, the outbox pattern for dual writes,
non-blocking retry into a DLQ, and Redis holding only caches/locks/counters. All specified in §2 and §3.
Volume is the one thing not to claim as the justification.

---

## 6. Phases

### Phase 0 — Environment (1 day)
Install §9. `docker compose up` brings up Postgres 16, **Kafka in KRaft mode** (no ZooKeeper), Redis 7,
LocalStack, and a Kafka UI. Upgrade Node to 20 LTS. Python 3.12 venv.
**Done when:** all five containers healthy, `mvn test` green, a test message round-trips through Kafka.

### Phase 1 — Repo restructure (½ day)
```
jobfinder/
  backend/     pom.xml, src/           (existing, moved)
  ai-service/  pyproject.toml, app/
  frontend/    package.json, src/
  infra/       docker-compose.yml, localstack/, kafka/
  docs/
```
Gitignore `target/`, `.venv/`, `node_modules/`, `.env`, and **`.idea/`** — currently tracked, including
`workspace.xml`, which will churn on every commit.

### Phase 2 — Schema + migrations (1 day)
Flyway for §4. Flip `ddl-auto: update` → `validate`. Entities, repositories, Testcontainers test.

### Phase 2b — Event backbone (2 days) ← *new, and the spine of the project*
Topic definitions as `NewTopic` beans. Producer config (`acks=all`, `idempotence=true`). Consumer config
(manual ack, `isolation.level=read_committed`). `@RetryableTopic` with backoff → DLQ. Outbox table + relay
(`@Scheduled` poller, or Debezium if you want the CDC talking point). `spring-kafka-test` +
Testcontainers Kafka integration tests. Redis config: Lettuce, `@Cacheable`, Lua token-bucket script.
**Done when:** a synthetic event flows producer → consumer → DB, a deliberately poisoned message lands in the
DLQ without blocking its partition, and a duplicate delivery produces exactly one row.

### Phase 3 — Excel ingestion (1 day)
Apache POI. Copy to temp before opening (B3). URLs from `cell.getHyperlink().getAddress()` (B1). Upsert
`company` on normalized name; idempotent. `POST /api/ingest/tracker`.
**Done when:** one call yields exactly 50 companies; a second call is a no-op.

### Phase 4a — Career portal resolution (2 days) ← *blocks everything downstream*
Turn the 50 Google-search URLs into real portal descriptors, once: resolve the URL, fingerprint the ATS
vendor, persist to `career_source`, human-review all 50 before any scraping.

Tier predicts difficulty — **backwards** from where you'd instinctively start:

| Tier | Rows | Examples | Likely portal | Difficulty |
|---|---|---|---|---|
| 1 Big Tech | 1–10 | Google, Microsoft, Amazon, Meta, Apple | bespoke / enterprise suites | hardest |
| 2 Indian unicorns | 11–25 | Flipkart, Swiggy, Razorpay, CRED, Postman | mixed Lever/Greenhouse/Darwinbox | mixed |
| 3 Mid-size product | 26–35 | Atlassian, ServiceNow, Nutanix, Intuit, Cisco | heavily Workday | medium |
| 4 Funded startups | 36–45 | Sarvam AI, Whatfix, CleverTap, Chargebee, Hasura | mostly Greenhouse/Lever | easy |
| 5 Remote globals | 46–50 | GitLab, Automattic, Stripe, HashiCorp, Cloudflare | almost all Greenhouse | easy |

Vendor guesses are hypotheses for 4a to confirm, not facts to code against — which is exactly why
`career_source` is a DB row with `verified_at` and not a constant.

### Phase 4b — Scraper adapters + producers (3 days)
One interface: `JobSourceAdapter.fetch(CareerSource) → List<RawJob>`, selected at runtime from
`career_source.ats_vendor`. No `if (company.equals("Google"))` anywhere — company #51 is a DB row, vendor #7
is one new class. Adapters publish to `jobs.discovered`; the normalizer consumer dedups via Redis + `jd_hash`
and republishes to `jobs.normalized`.

Build **bottom-up through the tiers**: rows 46–50 (Greenhouse) → 36–45 (Greenhouse/Lever) → Workday → bespoke.
~6 adapters reach ~30 of 50; the manual-paste form absorbs the long tail and ships early so the pipeline is
usable before the scrapers are finished.

### Phase 5 — Filtering (1 day)
Pure SQL. Role family by title regex (`engineer|developer|sdet|sre|architect`) **minus** the false-positive
list (`sales engineer`, `solutions engineer`, `customer engineer`, `field engineer`) — that exclusion is the
difference between a useful feed and noise. Experience filter `min_yoe <= user_yoe + 1`; the `+1` is
deliberate, JD minimums are aspirational.

### Phase 6 — JD extraction consumer (2 days)
Extractor consumes `jobs.normalized`. Redis cache check first (`jd:extract:{hash}`), then:
1. **Deterministic pass** — ~400-entry skill taxonomy via `rapidfuzz` + alias table (`k8s`→Kubernetes).
   Catches ~80% at zero cost.
2. **LLM pass** — `claude-opus-5` via `client.messages.parse()` with a Pydantic `JDExtraction` schema
   (`min_yoe`, `max_yoe`, `required_skills[]`, `preferred_skills[]`, `responsibilities[]`, `ats_keywords[]`).
   The taxonomy prefix is byte-identical across all companies — mark it `cache_control` for prompt caching.
   Bulk backfills go through the Batch API at 50% cost.
3. Merge, keep `evidence_span`, publish `jd.extracted`.

429s hit the retry topics, not a blocking sleep. **Done when:** on 20 hand-labeled JDs, required-skill recall
≥ 0.85 and YoE exact on ≥18.

### Phase 7 — Resume + profile from S3 (1.5 days)
Bucket: versioning on, SSE-KMS, public access blocked, 90-day lifecycle on `variants/`. Java holds the only
AWS credentials and hands Python a 15-minute presigned GET. `POST /resume/parse` → sections, bullets, dates,
contact block, skills. Seed `user_skill` from the parse; user confirms proficiency in the UI.

### Phase 8a — Fit scorer + skill gap (1.5 days)
Matcher consumes `jd.extracted` and `profile.updated`, writes `job_match`, publishes `match.computed`.

| Sub-score | Weight |
|---|---:|
| Required-skill coverage (weighted by proficiency × recency) | 45 |
| Experience match vs `min_yoe` | 20 |
| Responsibility overlap (TF-IDF over your bullets) | 15 |
| Domain match | 10 |
| Preferred-skill coverage | 10 |

Output is the score **plus the explanation** — matched / partial / missing skills and a recommendation band.
The explanation is the feature; a bare percentage is not actionable. Roll missing skills up across all open
jobs, **ranked by how many target jobs each one unlocks** — that view is the most genuinely useful output in
the system.

### Phase 8b — ATS scorer (2 days) — *build before the rewriter*

| Sub-score | Weight | Measures |
|---|---:|---|
| Hard-skill coverage | 35 | required skills present (exact + alias) |
| Preferred-skill coverage | 10 | — |
| Title alignment | 10 | resume titles vs JD title |
| Experience match | 10 | computed YoE vs `min_yoe` |
| Parseability | 15 | text extractable; no multi-column, tables, text boxes, images-as-text, header/footer content |
| Section completeness | 10 | Contact, Summary, Skills, Experience, Education |
| Formatting hygiene | 10 | consistent dates, standard bullets, ≤2 pages, standard fonts |

**Done when:** golden-file tests pass — same input, same score, every run.

### Phase 9 — Resume tailoring (3 days)
Tailor worker consumes `resume.tailor.requested`. Claude returns a **list of targeted edits** (`section`,
`original`, `revised`, `rationale`, `keywords_added`) — not a whole new resume, because edits are reviewable
and diffable. Applied to the source `.docx` via `python-docx` so formatting survives; PDF rendered from the
docx, never edited in place. Then the **claim guard** (D2): one automatic retry naming the violations, then
escalate to the user. Upload to S3, record `version_id`, publish `resume.tailor.completed`.
**Done when:** formatting survives, the diff is reviewable, and a planted "add Kubernetes" is caught.

### Phase 10 — ATS delta (½ day)
Re-run the **same scorer version** on the variant, store `phase=AFTER`, expose
`GET /api/jobs/{id}/ats-delta`. Refuse to compare mismatched `scorer_version`.

### Phase 11 — React frontend (5 days)
**Companies** → **Jobs** (filters, sorted by fit score) → **Job detail** → **Tailor** → **Skill gap** →
**Applications** (kanban) → **Runs** (consumer lag, DLQ depth, per-company scraper failures).

Job detail is the screen that sells the project: "Why you match" per-skill bars from
`job_match.subscores_json`, skill gap, experience match, recommendation band, and the JD with `evidence_span`
highlighting showing exactly where each extracted requirement came from. Every claim traceable to source text.

### Phase 12 — Orchestration + ops (2 days)
Nightly `@Scheduled` run behind the Redis lock, emitting to `jobs.discovered`. Resilience4j circuit breaker
per career source. Actuator + Micrometer + Prometheus: **consumer lag, DLQ depth, LLM tokens and cost per
run**, scrape success rate. Structured JSON logs with `runId` propagated through Kafka headers into the AI
service — distributed tracing across the whole pipeline is another strong talking point.

---

## 7. Build order and estimate

Scope **v1 to 15 companies** (rows 36–50, the Greenhouse/Lever tier). The system is *designed* for 50 from
day one — config-driven adapters, DB-backed companies — it just isn't *loaded* with 50 until the architecture
holds.

| Phase | Days |
|---|---:|
| 0–1 — env (5 containers), restructure | 1.5 |
| 2 — schema + migrations | 1 |
| **2b — event backbone (Kafka + Redis)** | **2** |
| 3 — Excel ingestion | 1 |
| 4a — portal resolution | 2 |
| 4b — adapters + producers | 3 |
| 6 — JD extraction consumer | 2 |
| 5 — filtering | 1 |
| 7 — resume + profile from S3 | 1.5 |
| 8a — fit scorer + skill gap | 1.5 |
| 8b — ATS scorer | 2 |
| 9 — tailoring + claim guard | 3 |
| 10 — ATS delta | 0.5 |
| 11 — frontend | 5 |
| 12 — orchestration + ops | 2 |
| **13 — deploy to the internet** | **2** |
| **Total** | **~31 days ≈ 6.5 working weeks** |

Kafka and Redis cost roughly **+4 days** versus the synchronous design (2 days of backbone, plus friction
spread across every consumer). That is the price of the requirement — worth paying knowingly.

If a hard one-month deadline exists, cut **scope**, not infrastructure: ship 8 companies, one adapter, and
drop the Applications kanban and the skill-gap rollup. Keep the event backbone — it is the thing the project
is for.

---

## 8. Interview defense — rehearse these

Since the stated purpose includes interview signal, these are the questions the design will attract. Weak
answers here are worse than not using Kafka at all.

| Question | Answer |
|---|---|
| "Why Kafka for this volume?" | Don't claim throughput. Stage decoupling: LLM extraction is seconds and rate-limited, scraping is fast and fails differently. Plus real fan-out — one `jobs.normalized` feeds extractor, indexer and dedup. |
| "Kafka is at-least-once. Duplicates?" | Idempotent consumers. `UNIQUE(company_id, jd_hash)` makes redelivery an upsert no-op. Chose idempotency over exactly-once semantics deliberately — cheaper, simpler, sufficient. |
| "How do you avoid losing messages?" | Manual offset commit *after* the DB transaction, `acks=all`, idempotent producer. Auto-commit can advance the offset before the write lands. |
| "You write to Postgres and publish to Kafka — that's a dual write." | Transactional outbox. Row + outbox entry in one transaction; a relay publishes. |
| "What if one message always fails?" | `@RetryableTopic` → `.retry.5m` → `.retry.1h` → DLQ. Non-blocking, so a poison pill never stalls its partition. DLQ depth is on the dashboard. |
| "Why that partition key?" | `company_id`, so one company's jobs stay ordered and land on one consumer — per-domain scrape politeness falls out of the partitioning instead of being bolted on. |
| "Why Redis when you have Postgres?" | Only caches, locks and counters — never truth. The load-bearing one is the distributed token bucket: multiple consumers share one per-domain scrape budget and one Anthropic quota, which in-process limiters cannot do. Flush Redis and results stay correct, just slower. |
| "How do you know the LLM didn't hallucinate a requirement?" | `evidence_span` — every extracted requirement points at the JD text it came from, highlighted in the UI. |
| "Isn't the match score just the LLM's opinion?" | No. The LLM only extracts structure; Java computes the score from fixed weights. That's why the sub-scores are explainable and the before/after delta is meaningful. |
| "What stops it inventing resume experience?" | The claim guard — a set-subset check between master and tailored claims, outside the model. |

---

## 9. Tools to install and configure

### Machine
| Tool | Version | Status |
|---|---|---|
| JDK | 21 LTS | present (21.0.12) |
| Maven | 3.9+ | present (3.9.16) |
| **Node.js** | **20 / 22 LTS** | **missing — have 18.16.1**; use `nvm-windows` |
| **Python** | **3.12.x** | have 3.13.2 — spaCy models and some ML wheels still lag on 3.13 |
| **Docker Desktop** | latest | **missing** — required for Kafka, Redis, Postgres, LocalStack, Testcontainers |
| **AWS CLI** | v2 | **missing** |
| Playwright browsers | — | `playwright install chromium` |

Optional: LibreOffice (headless docx→pdf); Tesseract (image-based PDFs only).

### `infra/docker-compose.yml`
```
postgres:16          system of record
kafka:latest         KRaft mode — no ZooKeeper
redis:7-alpine       cache, locks, rate limits
redpanda-console     or AKHQ / kafbat-ui — browse topics, lag, DLQ
localstack           S3 without an AWS bill during dev
```
Kafka in **KRaft mode**, not ZooKeeper — ZK is deprecated and "why KRaft?" is a free interview point.

### Backend deps (`pom.xml`)
```
spring-kafka                                        producers, consumers, @RetryableTopic
spring-boot-starter-data-redis                      Lettuce, RedisTemplate
spring-boot-starter-cache                           @Cacheable over Redis
org.redisson:redisson-spring-boot-starter           distributed locks (optional, cleaner than SET NX)
spring-boot-starter-actuator                        health, metrics
micrometer-registry-prometheus                      consumer lag, cost counters
flyway-core + flyway-database-postgresql            migrations
org.apache.poi:poi, poi-ooxml (5.3.0)               xlsx + hyperlinks
software.amazon.awssdk:s3 (2.28+)                   S3 + presigned URLs
io.github.resilience4j:resilience4j-spring-boot3    circuit breaker per career source
springdoc-openapi-starter-webmvc-ui                 API docs
org.testcontainers: postgresql, kafka, junit-jupiter
spring-kafka-test                                   embedded broker for unit tests
```
Use the built-in `RestClient` (Spring 6.1) for AI-service calls — no extra HTTP dependency.

### AI service deps (`ai-service/pyproject.toml`)
```
fastapi, uvicorn[standard]           service
pydantic>=2, pydantic-settings       schemas + config
anthropic                            messages.parse, prompt caching, Batch API
redis                                shared token bucket + LLM cache
boto3                                S3 (dev only)
pdfplumber, pymupdf                  PDF text + layout
python-docx                          formatting-preserving docx edits
rapidfuzz                            alias / fuzzy skill matching
spacy + en_core_web_sm               NER, sentence segmentation
scikit-learn                         TF-IDF responsibility overlap
playwright                           headless scraping
httpx, beautifulsoup4, lxml          API / HTML scraping
tenacity, structlog
pytest, pytest-asyncio, ruff, mypy
```

### Frontend deps
```
react 19, react-dom, vite, typescript
@tanstack/react-query        server state
react-router-dom
tailwindcss + shadcn/ui
react-hook-form + zod        filter forms
recharts                     fit bars, ATS before/after, consumer lag
vitest + @testing-library/react
```

### Dev tooling
IntelliJ IDEA · DBeaver · RedisInsight · a Kafka UI (Redpanda Console / AKHQ) · Bruno or Postman ·
GitHub Actions (build all three, run tests, fail on ruff / mypy / spotless).

### Environment variables
```
DB_HOST DB_PORT DB_NAME DB_USERNAME DB_PASSWORD
KAFKA_BOOTSTRAP_SERVERS     localhost:9092
REDIS_HOST REDIS_PORT REDIS_PASSWORD
AWS_REGION AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY S3_BUCKET S3_KMS_KEY_ID
ANTHROPIC_API_KEY
AI_SERVICE_URL              http://localhost:8000
TRACKER_PATH                C:/Users/Anshika/Desktop/job_search_tracker.xlsx
USER_YOE
```
Gitignored `.env`. None of these in `application.yml`.

---

## 10. Risks

| Risk | Mitigation |
|---|---|
| Career portals block scraping | Manual-paste fallback ships in 4b; product stays usable |
| Scrapers break silently | `consecutive_failures` + alert at 3; Runs screen |
| Kafka adds debugging surface | Kafka UI from day one; Testcontainers tests; DLQ depth alerting |
| Redis becomes load-bearing by accident | Rule: caches, locks, counters only. Test suite runs with Redis flushed mid-run. |
| LLM invents skills | Claim guard (D2) — a gate, not a prompt |
| Score delta is noise | Deterministic scorers (D1) + `scorer_version` pinning |
| LLM cost grows with job count | `jd_hash` Redis cache, prompt caching, Batch API, per-run cost metric |
| Resume formatting destroyed | Edit the source docx; never regenerate whole documents |
| Timeline overrun | 4b (scrapers rot) and 9 (prompt iteration) are the two that slip — budget slack there |

---

## 11. Deployment — Phase 13 (2 days)

**Constraint: personal project, single user, ~$20/month ceiling.** The architecture is enterprise-shaped;
the deployment must not be. Managed Kafka alone (AWS MSK, ~$150+/mo) would cost more than everything else
combined and would teach nothing the self-hosted broker doesn't.

### The decision: one VPS, the same `docker-compose` you develop against

Five containers already run together on your laptop. Running those same five on one rented box is the
smallest possible gap between dev and prod, and it is the correct answer at this scale. A PaaS (Railway,
Render, Fly) bills per service — five services means five bills — and none of them make Kafka cheaper.

**Do not** reach for Kubernetes, EKS, MSK, ElastiCache, or RDS here. They are the right answer to a problem
you do not have, and "I ran it on k8s" is a weaker interview answer than "I sized it, and k8s wasn't
justified at one node."

### Machine sizing — this is the part people get wrong

| Container | Steady RSS | Notes |
|---|---:|---|
| Kafka (KRaft) | ~1.0 GB | `KAFKA_HEAP_OPTS=-Xmx512m -Xms512m` — default heap is far too big |
| PostgreSQL 16 | ~512 MB | `shared_buffers=256MB` |
| Redis 7 | ~256 MB | `maxmemory 256mb`, `maxmemory-policy allkeys-lru` — it is a cache, let it evict |
| Spring Boot | ~1.2 GB | `-XX:MaxRAMPercentage=70` inside a 1.5 GB container limit |
| Python ai-service | ~1.0 GB | spaCy `en_core_web_sm` is ~500 MB resident |
| Playwright Chromium | +0.5–1.0 GB | **spike only**, during nightly scrapes |
| Caddy | ~50 MB | |
| OS + Docker daemon | ~800 MB | |
| **Steady / peak** | **~5.2 / ~6.2 GB** | |

**8 GB RAM, 4 vCPU, 80 GB SSD.** 4 GB does not fit — Kafka's JVM plus a headless Chromium will OOM-kill
something, usually Postgres, usually at 3am. Add a **2 GB swap file** as insurance against the Playwright
spike; swap is a shock absorber here, not a memory strategy.

Best value is **Hetzner CX32** (~€7/mo). DigitalOcean/Linode charge roughly 3–4× for the same specs.
Verify current pricing — it moves.

### Tools, and why each one

| Tool | Cost | Why it, specifically |
|---|---|---|
| **Hetzner Cloud VPS** (CX32, Ubuntu 24.04 LTS) | ~€7/mo | Cheapest 8 GB that isn't oversubscribed garbage |
| **Docker + Compose v2** | free | Already your dev environment. `docker-compose.prod.yml` overlays the dev file — same topology, different images, resource limits, no bind mounts |
| **Caddy** (reverse proxy) | free | **Automatic HTTPS.** Caddy obtains and renews Let's Encrypt certs with zero config — nginx + certbot is three moving parts and a cron job to do the same thing. Also terminates TLS and serves the React static build |
| **Cloudflare** (DNS + proxy) | free | Hides the origin IP, absorbs junk traffic, free TLS to the edge |
| **Cloudflare Access** | free ≤50 users | **The single highest-value item on this list.** Puts a Google-login gate in front of the entire app at the edge. Your dashboard has your resume, your salary targets, and your job pipeline on it — this is how it stays yours without you building Spring Security, sessions, and password reset. Also gates the Kafka UI and Actuator endpoints |
| **A domain** | ~$12/yr | Cloudflare Registrar sells at cost |
| **GitHub Actions** | free (public repo) | Builds three images, runs tests, pushes to GHCR, SSHes in and restarts. ~40 lines |
| **GHCR** (GitHub Container Registry) | free | Images live next to the code; no Docker Hub rate limits |
| **AWS S3** (real, not LocalStack) | ~$0.50/mo | Resumes are the one thing that must survive the VPS dying. Versioning + SSE stays on |
| **Backblaze B2** or S3 | ~$0.20/mo | Nightly `pg_dump | gzip` → offsite. **A backup you have not restored is not a backup** — restore it once, on purpose |
| **Uptime Kuma** (self-hosted) or UptimeRobot free | free | Pings `/actuator/health`. Without it you find out the scraper died last Tuesday |
| **Grafana Cloud free tier** | free | Scrapes your Prometheus endpoint. 10k series is far beyond what you'll emit. Gives you consumer lag and DLQ depth on a real dashboard — and keeps working when the VPS doesn't |
| **ufw + fail2ban + unattended-upgrades** | free | SSH keys only, password auth off, ports 80/443 open and nothing else. Postgres/Kafka/Redis bind to the Docker network only — **never** publish 5432, 9092 or 6379 to the host |

**Running cost: ~€7 + ~$1 infra ≈ $10/month, plus the Anthropic API bill** — which is the real variable and
the reason §3's `jd_hash` cache, prompt caching, and the Batch API exist. With caching working, expect
single-digit dollars per month at 50 companies nightly.

### Secrets

`.env` on the server, `chmod 600`, owned by the deploy user, never in git, never in `application.yml`.
Injected via `env_file:` in compose. At this scale that is proportionate — Vault or Secrets Manager is
operational overhead with no benefit for one box. Rotate `ANTHROPIC_API_KEY` and the AWS keys if the VPS is
ever compromised, and scope the IAM user to the single bucket ARN (already specified in Phase 7).

### Deploy steps

1. **Provision + harden** — Ubuntu 24.04, non-root deploy user, SSH keys only, `ufw allow 22,80,443`,
   fail2ban, unattended-upgrades, 2 GB swap.
2. **Install Docker Engine + Compose v2.** Not Docker Desktop — that is a laptop product.
3. **`docker-compose.prod.yml`** — pinned image tags (never `:latest` in prod), `mem_limit` per service,
   `restart: unless-stopped`, named volumes for Postgres and Kafka data, internal network for the
   datastores. Drop the Kafka UI container or put it behind Cloudflare Access.
4. **DNS + Caddy** — point the domain at Cloudflare, Cloudflare at the VPS. A ~10-line `Caddyfile`:
   serve the React build at `/`, reverse-proxy `/api/*` to Spring Boot. Same origin, so **CORS never
   becomes a problem** — that alone justifies not putting the frontend on a separate host.
5. **Cloudflare Access** — one policy: your email only. Applied to the whole zone.
6. **CI/CD** — GitHub Actions: test → build three images → push to GHCR → SSH → `docker compose pull &&
   docker compose up -d`. Flyway runs migrations on Spring Boot startup, so schema changes deploy themselves.
7. **Backups** — nightly `pg_dump` to B2, 14-day retention. Restore it once to prove it works.
8. **Monitoring** — Grafana Cloud agent scraping Actuator; Uptime Kuma on the health endpoint; alert on
   DLQ depth > 0 and consumer lag growth.

### What to cut if it doesn't fit

Cut the **Kafka UI** (run it locally against a tunnel when needed) and **Playwright** (it is the memory hog;
the manual-paste fallback covers those companies). Do not cut backups or Cloudflare Access.

---

## 12. Resume line

> **AI-Powered Job Intelligence & Resume Optimization Platform** — Event-driven Spring Boot platform that
> aggregates postings from multiple ATS providers through a pluggable adapter architecture, extracts
> structured requirements via LLM, and computes explainable fit and ATS-compatibility scores to generate
> job-tailored resume versions. Kafka pipeline with idempotent consumers, transactional outbox, and
> non-blocking retry/DLQ; Redis for distributed rate limiting, deduplication and response caching;
> PostgreSQL for persistence; React dashboard for skill-gap analysis and application tracking.
