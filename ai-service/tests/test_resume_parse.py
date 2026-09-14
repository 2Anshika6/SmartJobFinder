import io

import docx
import pytest
from fastapi.testclient import TestClient

from app.main import app
from app.resume_parse import (
    detect_kind,
    estimate_total_yoe,
    extract_bullets,
    extract_contact,
    parse_resume,
    parse_sections,
)


def _sample_docx_bytes() -> bytes:
    document = docx.Document()
    document.add_paragraph("Jane Doe")
    document.add_paragraph("jane.doe@example.com | +1 415-555-0100")
    document.add_paragraph("linkedin.com/in/janedoe | github.com/janedoe")
    document.add_paragraph("Summary")
    document.add_paragraph("Backend engineer with 5 years building distributed systems.")
    document.add_paragraph("Skills")
    document.add_paragraph("Java, Python, Kafka, PostgreSQL, Docker")
    document.add_paragraph("Experience")
    document.add_paragraph("• Built a Kafka-based event pipeline processing 1M events/day")
    document.add_paragraph("• Migrated the API from Java 8 to Java 21")
    document.add_paragraph("Education")
    document.add_paragraph("B.Tech in Computer Science")
    buf = io.BytesIO()
    document.save(buf)
    return buf.getvalue()


def test_detect_kind_from_content_type_and_filename() -> None:
    assert detect_kind("application/pdf", None) == "pdf"
    assert detect_kind(None, "resume.docx") == "docx"
    docx_mime = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    assert detect_kind(docx_mime, None) == "docx"
    with pytest.raises(ValueError):
        detect_kind(None, None)


def test_extract_contact_finds_email_phone_and_profiles() -> None:
    text = "Jane Doe\njane.doe@example.com | +1 415-555-0100\nlinkedin.com/in/janedoe"
    contact = extract_contact(text)
    assert contact.email == "jane.doe@example.com"
    assert contact.linkedin == "linkedin.com/in/janedoe"
    assert "415" in (contact.phone or "")


def test_extract_bullets_finds_common_bullet_markers() -> None:
    text = "Intro\n• First bullet\n- Second bullet\n* Third bullet\nNot a bullet"
    bullets = extract_bullets(text)
    assert bullets == ["First bullet", "Second bullet", "Third bullet"]


def test_parse_sections_splits_on_canonical_headings() -> None:
    text = "Name\nSummary\nDid things.\nSkills\nJava, Python\nEducation\nB.Tech"
    sections = parse_sections(text)
    assert sections["Summary"] == "Did things."
    assert sections["Skills"] == "Java, Python"
    assert sections["Education"] == "B.Tech"


def test_estimate_total_yoe_spans_earliest_start_to_latest_end() -> None:
    text = "Senior Engineer, Acme (2019 - Present)\nEngineer, Beta Corp (2015-2018)"
    assert estimate_total_yoe(text, as_of_year=2026) == 2026 - 2015


def test_estimate_total_yoe_is_none_without_a_date_range() -> None:
    assert estimate_total_yoe("No dates mentioned here at all.") is None


def test_parse_resume_end_to_end_on_a_real_docx() -> None:
    result = parse_resume(_sample_docx_bytes(), filename="resume.docx")

    assert result.contact.email == "jane.doe@example.com"
    assert result.contact.linkedin == "linkedin.com/in/janedoe"
    assert result.contact.github == "github.com/janedoe"
    assert set(result.sections) >= {"Summary", "Skills", "Experience", "Education", "Contact"}
    assert len(result.bullets) == 2
    skills = {s.skill for s in result.skills}
    assert {"Java", "Python", "Kafka", "PostgreSQL", "Docker"} <= skills


def test_parse_resume_endpoint(monkeypatch) -> None:
    monkeypatch.setattr("app.main.download", lambda url: (_sample_docx_bytes(), None))
    body = {"url": "https://example.com/x", "filename": "r.docx"}
    response = TestClient(app).post("/resume/parse", json=body)
    assert response.status_code == 200
    body = response.json()
    assert body["contact"]["email"] == "jane.doe@example.com"
    assert "Skills" in body["sections"]


def test_parse_resume_endpoint_rejects_undetectable_file_type(monkeypatch) -> None:
    monkeypatch.setattr("app.main.download", lambda url: (b"not a resume", None))
    response = TestClient(app).post("/resume/parse", json={"url": "https://example.com/x"})
    assert response.status_code == 422
