import base64
import io

import docx
import pytest
from fastapi.testclient import TestClient

from app.main import app
from app.tailor import TailorEdit, TailorRequest, tailor_resume


def _sample_docx_bytes() -> bytes:
    document = docx.Document()
    document.add_paragraph("Jane Doe")
    document.add_paragraph("Experience")
    document.add_paragraph("Built a Python service using Docker.")
    buf = io.BytesIO()
    document.save(buf)
    return buf.getvalue()


def _request() -> TailorRequest:
    return TailorRequest(jdText="Looking for a Kubernetes expert.", resumeUrl="https://example.com/resume.docx",
                         requiredSkills=["Kubernetes"], preferredSkills=[], approvedSkills=["Kubernetes"])


def test_tailor_resume_without_api_key_raises(monkeypatch) -> None:
    monkeypatch.setattr("app.tailor.settings.gemini_api_key", None)
    with pytest.raises(RuntimeError):
        tailor_resume(_request())


def test_tailor_endpoint_returns_503_without_api_key(monkeypatch) -> None:
    monkeypatch.setattr("app.tailor.settings.gemini_api_key", None)
    response = TestClient(app).post("/resume/tailor", json={
        "jdText": "x", "resumeUrl": "https://example.com/r.docx",
    })
    assert response.status_code == 503


def test_tailor_resume_applies_edits_when_claim_guard_passes(monkeypatch) -> None:
    monkeypatch.setattr("app.tailor.settings.gemini_api_key", "test-key")
    monkeypatch.setattr("app.tailor.download", lambda url: (_sample_docx_bytes(), None))
    # "Kubernetes" is in the approved skill list, so this edit is allowed.
    edit = TailorEdit(section="Experience", original="Built a Python service using Docker.",
                      revised="Built a Python service on Kubernetes using Docker.", rationale="Match the JD.",
                      keywordsAdded=["Kubernetes"])
    monkeypatch.setattr("app.tailor._propose_edits", lambda *a, **k: [edit])

    result = tailor_resume(_request())

    assert result.claim_guard_status == "PASSED"
    assert result.tailored_docx_base64 is not None
    tailored_bytes = base64.b64decode(result.tailored_docx_base64)
    tailored_text = "\n".join(p.text for p in docx.Document(io.BytesIO(tailored_bytes)).paragraphs)
    assert "Built a Python service on Kubernetes using Docker." in tailored_text


def test_tailor_resume_rejects_and_never_produces_a_file_when_a_claim_is_hallucinated(monkeypatch) -> None:
    monkeypatch.setattr("app.tailor.settings.gemini_api_key", "test-key")
    monkeypatch.setattr("app.tailor.download", lambda url: (_sample_docx_bytes(), None))
    # "Rust" is neither in the master resume nor in the approved skill list: a hallucination on both attempts.
    hallucinated = TailorEdit(section="Experience", original="Built a Python service using Docker.",
                              revised="Built a high-performance Rust service using Docker.",
                              rationale="Match the JD.", keywordsAdded=["Rust"])
    monkeypatch.setattr("app.tailor._propose_edits", lambda *a, **k: [hallucinated])

    result = tailor_resume(_request())

    assert result.claim_guard_status == "REJECTED"
    assert result.violations == ["rust"]
    assert result.tailored_docx_base64 is None


def test_tailor_resume_recovers_after_one_retry(monkeypatch) -> None:
    monkeypatch.setattr("app.tailor.settings.gemini_api_key", "test-key")
    monkeypatch.setattr("app.tailor.download", lambda url: (_sample_docx_bytes(), None))
    hallucinated = TailorEdit(section="Experience", original="Built a Python service using Docker.",
                              revised="Built a Rust service using Docker.", rationale="x",
                              keywordsAdded=["Rust"])
    corrected = TailorEdit(section="Experience", original="Built a Python service using Docker.",
                           revised="Built a Python service on Kubernetes using Docker.", rationale="x",
                           keywordsAdded=["Kubernetes"])
    calls = [[hallucinated], [corrected]]
    monkeypatch.setattr("app.tailor._propose_edits", lambda *a, **k: calls.pop(0))

    result = tailor_resume(_request())

    assert result.claim_guard_status == "PASSED"
    assert result.tailored_docx_base64 is not None


def test_tailor_rejects_source_text_that_cannot_be_applied(monkeypatch) -> None:
    monkeypatch.setattr("app.tailor.settings.gemini_api_key", "test-key")
    monkeypatch.setattr("app.tailor.download", lambda url: (_sample_docx_bytes(), None))
    missing = TailorEdit(section="Experience", original="Nonexistent source text.",
                         revised="Built a Python service.", rationale="Test")
    monkeypatch.setattr("app.tailor._propose_edits", lambda *args, **kwargs: [missing])
    result = tailor_resume(_request())
    assert result.claim_guard_status == "REJECTED"
    assert result.tailored_docx_base64 is None
