from fastapi import FastAPI
from pydantic import Field

from app.extract import CamelModel, ExtractionResult, extract
from app.settings import settings

app = FastAPI(title="JobFit AI service", version="0.1.0")


@app.get("/health")
def health() -> dict[str, str]:
    return {"status": "ok", "service": settings.service_name}


class ExtractRequest(CamelModel):
    jd_text: str = Field(min_length=1)


@app.post("/extract")
def extract_jd(request: ExtractRequest) -> ExtractionResult:
    """Phase 6. Java calls this per job (after its own Redis cache-by-jd_hash check misses) and is responsible
    for persisting the result — this service holds no database connection."""
    return extract(request.jd_text)
