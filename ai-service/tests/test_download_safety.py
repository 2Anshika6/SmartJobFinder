from contextlib import contextmanager

import httpx
import pytest
from fastapi.testclient import TestClient

from app.main import app
from app.resume_parse import download
from app.settings import settings


def test_download_enforces_configured_origin_signature_and_size(monkeypatch) -> None:
    monkeypatch.setattr(settings, "s3_endpoint", "http://storage.test:4566")
    monkeypatch.setattr(settings, "s3_bucket", "resumes")
    monkeypatch.setattr("app.resume_parse.MAX_RESUME_BYTES", 3)
    target = "http://storage.test:4566/resumes/document?X-Amz-Signature=test"
    payload = b"abc"

    @contextmanager
    def stream(method, url, **options):
        assert str(url) == target
        assert options["follow_redirects"] is False
        assert options["trust_env"] is False
        yield httpx.Response(200, content=payload, request=httpx.Request(method, url))

    monkeypatch.setattr("app.resume_parse.httpx.stream", stream)
    assert download(target)[0] == b"abc"
    for invalid in (target.replace("storage.test", "other.test"),
                    target.replace("/resumes/", "/other/"), target.split("?")[0]):
        with pytest.raises(ValueError, match="configured object store"):
            download(invalid)
    payload = b"abcd"
    with pytest.raises(ValueError, match="maximum download size"):
        download(target)


def test_internal_service_token_is_required_when_configured(monkeypatch) -> None:
    monkeypatch.setattr(settings, "ai_service_token", "test-service-token")
    monkeypatch.setattr(settings, "anthropic_api_key", None)
    client = TestClient(app)
    assert client.get("/health").status_code == 200
    assert client.post("/extract", json={"jdText": "Python"}).status_code == 401
    assert client.post("/extract", json={"jdText": "Python"},
                       headers={"X-JobFit-Service-Token": "test-service-token"}).status_code == 200
