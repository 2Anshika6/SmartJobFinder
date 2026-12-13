from hmac import compare_digest

import httpx
from fastapi import FastAPI, HTTPException, Request
from fastapi.responses import JSONResponse, Response
from pydantic import Field
from starlette.middleware.base import RequestResponseEndpoint

from app.extract import CamelModel, ExtractionResult, extract
from app.logging_config import bind_run_id, configure_logging
from app.resume_parse import ParsedResume, ParseUrlRequest, download, parse_resume
from app.settings import settings
from app.tailor import TailorRequest, TailorResult, tailor_resume

configure_logging()

app = FastAPI(title="JobFit AI service", version="0.1.0")


@app.middleware("http")
async def bind_run_id_middleware(request: Request, call_next: RequestResponseEndpoint) -> Response:
    """Phase 12: X-Run-Id is the Java side's pipeline_run id (see AiServiceClient), forwarded so this
    service's logs for the request correlate with the Kafka event chain that triggered it."""
    bind_run_id(request.headers.get("x-run-id"))
    try:
        if settings.ai_service_token and request.url.path != "/health":
            supplied = request.headers.get("x-jobfit-service-token", "")
            if not compare_digest(supplied.encode(), settings.ai_service_token.encode()):
                return JSONResponse({"detail": "Missing or invalid service credential"}, status_code=401)
        return await call_next(request)
    finally:
        bind_run_id(None)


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


@app.post("/resume/parse")
def parse_resume_from_url(request: ParseUrlRequest) -> ParsedResume:
    """Phase 7. `request.url` is a presigned S3 GET URL Java generated — this service never holds an AWS
    credential. Java persists the result and seeds user_skill from it; nothing is stored here."""
    try:
        data, downloaded_content_type = download(request.url)
        content_type = request.content_type or downloaded_content_type
        return parse_resume(data, content_type=content_type, filename=request.filename)
    except ValueError as e:
        raise HTTPException(status_code=422, detail=str(e)) from e
    except httpx.HTTPError as e:
        raise HTTPException(status_code=502, detail="Resume download failed") from e


@app.post("/resume/tailor")
def tailor(request: TailorRequest) -> TailorResult:
    """Phase 9. `request.resume_url` is a presigned S3 GET for the master .docx. Returns PASSED with the
    tailored file (base64) or REJECTED with the claim-guard violations and no file — Java never persists or
    offers a rejected variant for download."""
    try:
        return tailor_resume(request)
    except ValueError as e:
        raise HTTPException(status_code=422, detail=str(e)) from e
    except httpx.HTTPError as e:
        raise HTTPException(status_code=502, detail="Resume download failed") from e
    except RuntimeError as e:
        raise HTTPException(status_code=503, detail=str(e)) from e
