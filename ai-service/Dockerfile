# Phase 13. Build context is ai-service/ (see infra/docker-compose.prod.yml).

FROM python:3.12-slim
WORKDIR /app

# pyproject.toml first so `docker build` caches installed deps across source-only changes.
COPY pyproject.toml .
COPY app ./app
RUN pip install --no-cache-dir .

RUN useradd -r -s /usr/sbin/nologin jobfit
USER jobfit

EXPOSE 8000
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000"]
