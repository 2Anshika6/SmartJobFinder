# JobFit

A job intelligence engine. It reads a tracker of target companies, collects their engineering openings, extracts
the skills each job description requires, and scores your resume against them, with an ATS check before and after
tailoring. It never invents skills. The full design is in [docs/PLAN.md](docs/PLAN.md).

## Repository layout

```
backend/     Spring Boot 3.3 · Java 21 · Maven        REST API, pipeline, scoring
ai-service/  Python 3.11 · FastAPI                    JD extraction, resume parsing, ATS scan
frontend/    React 19 · TypeScript · Vite             UI
infra/       dev: Postgres 16, Kafka (KRaft), Redis 7, LocalStack, Kafka UI
             prod: docker-compose.prod.yml + Dockerfiles + Caddyfile (see docs/DEPLOY.md)
docs/        PLAN.md (design), DEPLOY.md (Phase 13 runbook)
```

## Prerequisites

JDK 21, Maven 3.9+, Python 3.11+, Node 20.19+, Docker Desktop.

## Getting started

### 1. Infrastructure

```bash
cp infra/.env.example infra/.env        # then set DB_PASSWORD and REDIS_PASSWORD
cd infra
docker compose up -d                    # postgres + kafka + redis
docker compose --profile tools up -d    # + Kafka UI on http://localhost:8081
docker compose --profile s3 up -d       # + LocalStack S3 on :4566
```

All ports bind to `127.0.0.1`. `infra/.env` is gitignored, and the backend and AI service both read it, so each
credential is set in exactly one place. Real environment variables take precedence over it.

### 2. Backend (port 8080)

```bash
cd backend
mvn spring-boot:run
mvn test                 # Testcontainers spins up real Postgres/Kafka/LocalStack; needs Docker running
```

### 3. AI service (port 8000)

```bash
cd ai-service
py -3.11 -m venv .venv
.venv\Scripts\activate                  # macOS/Linux: source .venv/bin/activate
pip install -e ".[dev]"
uvicorn app.main:app --reload
pytest && ruff check . && mypy app
```

### 4. Frontend (port 5173)

```bash
cd frontend
npm install
npm run dev              # /api is proxied to the backend on :8080
npm run build
```

## API

| Method | Path                                  | Description                                                      |
|--------|---------------------------------------|------------------------------------------------------------------|
| POST   | `/api/ingest/tracker`                 | Import companies from the tracker (configured path or upload)    |
| GET    | `/api/companies`                      | List companies                                                   |
| POST   | `/api/companies`                      | Add a company by hand                                            |
| POST   | `/api/career-sources/resolve`         | Start portal resolution in the background (202 + run id)         |
| GET    | `/api/career-sources?status=PENDING`  | Candidates awaiting review                                       |
| POST   | `/api/career-sources/{id}/approve`    | Approve a candidate (optionally override `scrapeStrategy`)       |
| POST   | `/api/career-sources/{id}/reject`     | Reject a candidate                                               |
| POST   | `/api/career-sources`                 | Add an approved source by hand                                   |
| GET    | `/api/career-sources/coverage`        | Companies with approved, pending-only, or no source              |
| GET    | `/api/pipeline-runs/{id}`             | Status and stats of a background run                             |
| GET    | `/api/jobs`                           | List open jobs                                                   |
| GET    | `/api/jobs/{id}`                      | Job detail with extracted skills                                 |
| POST   | `/api/jobs`                           | Add a job by hand (idempotent on JD content)                     |

## Deployment

One VPS, the same six containers dev already runs (plus the frontend and a reverse proxy) — see
[docs/DEPLOY.md](docs/DEPLOY.md) for the full runbook and [docs/PLAN.md](docs/PLAN.md#11-deployment-phase-13-2-days)
for the sizing and cost reasoning behind it.
