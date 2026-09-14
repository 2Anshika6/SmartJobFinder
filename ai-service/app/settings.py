from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    # Reads the shared infra/.env in local dev; real env vars take precedence.
    # This service never receives AWS credentials — only presigned URLs from the backend.
    model_config = SettingsConfigDict(env_file=("../infra/.env", ".env"), extra="ignore")

    service_name: str = "jobfit-ai-service"
    redis_port: int = 6379
    kafka_bootstrap_servers: str = "localhost:9092"

    # Unset in dev until the user adds it to infra/.env. Extraction then falls back to taxonomy-only rather
    # than failing — see app/extract.py.
    anthropic_api_key: str | None = None
    extraction_model: str = "claude-opus-5"


settings = Settings()
