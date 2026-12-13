from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    # Reads the shared infra/.env in local dev; real env vars take precedence.
    # This service never receives AWS credentials — only presigned URLs from the backend.
    model_config = SettingsConfigDict(env_file=("../infra/.env", ".env"), extra="ignore")

    service_name: str = "jobfit-ai-service"
    redis_port: int = 6379
    kafka_bootstrap_servers: str = "localhost:9092"
    ai_service_token: str = ""
    s3_bucket: str = "jobfit-resumes-dev"
    aws_region: str = "ap-south-1"
    s3_endpoint: str = ""

    # Unset in dev until the user adds it to infra/.env. Extraction then falls back to taxonomy-only rather
    # than failing — see app/extract.py.
    anthropic_api_key: str | None = None
    extraction_model: str = "claude-opus-5"

    # Free-tier LLM used for resume tailoring (app/tailor.py) — no billing account required, unlike Anthropic.
    # Get one at https://ai.google.dev. Unset in dev raises instead of silently degrading: a tailored resume
    # with no LLM behind it isn't a smaller version of the feature, it's a different feature (see tailor.py).
    gemini_api_key: str | None = None
    tailor_model: str = "gemini-3.8-flash"

    # USD per 1M tokens. 0 (the default) means llm_usage log lines carry token counts but costUsd stays 0.0 —
    # set these to the plan's actual current price to get real dollar figures instead of a guessed constant.
    llm_input_price_per_million: float = 0.0
    llm_output_price_per_million: float = 0.0


settings = Settings()
