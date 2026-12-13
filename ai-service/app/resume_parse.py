"""Phase 7: resume parsing.

Java hands this service a presigned S3 GET URL (15-minute expiry) — this service never sees an AWS
credential, only the URL, per the rule that Java holds the only AWS credentials (docs/PLAN.md §1). The file is
downloaded once, parsed into sections/bullets/contact/skills, and none of it is persisted here: Java stores
the result and seeds user_skill from it.

Skill extraction reuses Phase 6's taxonomy pass (`app.extract.deterministic_extract`) rather than a second,
diverging skill matcher — one taxonomy, two callers.
"""

from __future__ import annotations

import io
import re
from datetime import date
from typing import Literal

import httpx
from pydantic import Field

from app.extract import CamelModel, deterministic_extract
from app.settings import settings

MAX_RESUME_BYTES = 5 * 1024 * 1024

CANONICAL_SECTIONS: dict[str, list[str]] = {
    "Summary": ["summary", "objective", "profile", "about"],
    "Skills": ["skills", "technical skills", "core competencies", "technologies"],
    "Experience": ["experience", "work experience", "professional experience", "employment history"],
    "Education": ["education", "academic background"],
    # "Contact" has no heading of its own on most resumes — it's inferred from the presence of an email/phone
    # in the first few lines, not from a section heading (see `parse_resume`).
}

_EMAIL_RE = re.compile(r"[\w.+-]+@[\w-]+\.[A-Za-z]{2,}")
_PHONE_RE = re.compile(r"(\+?\d[\d\-\s()]{8,}\d)")
_LINKEDIN_RE = re.compile(r"linkedin\.com/in/[\w-]+", re.IGNORECASE)
_GITHUB_RE = re.compile(r"github\.com/[\w-]+", re.IGNORECASE)
_BULLET_RE = re.compile(r"^\s*[•\-*‣▪]\s+(.*)$")
_YEAR_RANGE_RE = re.compile(
    r"\b((?:19|20)\d{2})\b\s*(?:-|–|—|to)\s*(?:\b((?:19|20)\d{2})\b|present|current|now)\b", re.IGNORECASE)


class Contact(CamelModel):
    email: str | None = None
    phone: str | None = None
    linkedin: str | None = None
    github: str | None = None


class ParsedSkill(CamelModel):
    skill: str
    category: str | None = None
    evidence_span: str


class ParsedResume(CamelModel):
    contact: Contact
    sections: dict[str, str]
    bullets: list[str]
    skills: list[ParsedSkill]
    raw_text: str
    estimated_total_yoe: int | None = None


class ParseUrlRequest(CamelModel):
    url: str = Field(min_length=1)
    content_type: str | None = None
    filename: str | None = None


def download(url: str) -> tuple[bytes, str | None]:
    """Fetch a signed object from the configured storage origin within the resume size limit."""
    try:
        target = httpx.URL(url)
    except httpx.InvalidURL as e:
        raise ValueError("Invalid resume URL") from e
    if settings.s3_endpoint:
        origin = httpx.URL(settings.s3_endpoint)
        path_prefix = f"{origin.path.rstrip('/')}/{settings.s3_bucket}/"
    else:
        s3_host = f"s3.{settings.aws_region}.amazonaws.com"
        hosts = {s3_host, "s3.amazonaws.com"} if settings.aws_region == "us-east-1" else {s3_host}
        if target.host in hosts:
            origin = httpx.URL(f"https://{target.host}")
            path_prefix = f"/{settings.s3_bucket}/"
        else:
            origin = httpx.URL(f"https://{settings.s3_bucket}.{s3_host}")
            if settings.aws_region == "us-east-1" and target.host == f"{settings.s3_bucket}.s3.amazonaws.com":
                origin = httpx.URL(f"https://{target.host}")
            path_prefix = "/"
    if (
        (target.scheme, target.host, target.port) != (origin.scheme, origin.host, origin.port)
        or target.userinfo
        or not target.path.startswith(path_prefix)
        or not target.params.get("X-Amz-Signature")
    ):
        raise ValueError("Resume URL must be a signed URL for the configured object store")
    data = bytearray()
    with httpx.stream("GET", target, timeout=30.0, follow_redirects=False, trust_env=False) as response:
        response.raise_for_status()
        for chunk in response.iter_bytes(chunk_size=64 * 1024):
            if len(data) + len(chunk) > MAX_RESUME_BYTES:
                raise ValueError("Resume exceeds the maximum download size")
            data.extend(chunk)
        return bytes(data), response.headers.get("content-type")


def extract_text_from_pdf(data: bytes) -> str:
    import pdfplumber

    with pdfplumber.open(io.BytesIO(data)) as pdf:
        return "\n".join(page.extract_text() or "" for page in pdf.pages)


def extract_text_from_docx(data: bytes) -> str:
    import docx

    document = docx.Document(io.BytesIO(data))
    return "\n".join(p.text for p in document.paragraphs)


Kind = Literal["pdf", "docx"]


def detect_kind(content_type: str | None, filename: str | None) -> Kind:
    hint = f"{content_type or ''} {filename or ''}".lower()
    if "pdf" in hint:
        return "pdf"
    if "wordprocessingml" in hint or "docx" in hint or hint.strip().endswith(".doc"):
        return "docx"
    raise ValueError(f"Cannot determine resume file type from {content_type=!r} {filename=!r}")


def extract_contact(text: str) -> Contact:
    email = _EMAIL_RE.search(text)
    phone = _PHONE_RE.search(text)
    linkedin = _LINKEDIN_RE.search(text)
    github = _GITHUB_RE.search(text)
    return Contact(
        email=email.group(0) if email else None,
        phone=phone.group(0).strip() if phone else None,
        linkedin=linkedin.group(0) if linkedin else None,
        github=github.group(0) if github else None,
    )


def extract_bullets(text: str) -> list[str]:
    return [m.group(1).strip() for line in text.splitlines() if (m := _BULLET_RE.match(line))]


def estimate_total_yoe(text: str, as_of_year: int | None = None) -> int | None:
    """Span from the earliest year in a "2019 - 2022" / "2019 - Present" style range to the latest — the same
    kind of date range an Experience section lists. A heuristic, not a claim: Phase 8b treats this as the
    resume's *stated* span, one experience-match signal among several, never as verified fact. None when the
    resume states no such range (never a fabricated zero)."""
    current_year = as_of_year or date.today().year
    years: list[int] = []
    for m in _YEAR_RANGE_RE.finditer(text):
        years.append(int(m.group(1)))
        years.append(int(m.group(2)) if m.group(2) else current_year)
    if not years:
        return None
    span = max(years) - min(years)
    return span if 0 <= span <= 50 else None


def parse_sections(text: str) -> dict[str, str]:
    lines = text.splitlines()
    heading_at: list[tuple[int, str]] = []
    for i, line in enumerate(lines):
        cleaned = line.strip().rstrip(":").lower()
        if not cleaned or len(cleaned) > 40:
            continue
        for canonical, synonyms in CANONICAL_SECTIONS.items():
            if cleaned in synonyms:
                heading_at.append((i, canonical))
                break

    sections: dict[str, str] = {}
    for idx, (line_no, canonical) in enumerate(heading_at):
        end = heading_at[idx + 1][0] if idx + 1 < len(heading_at) else len(lines)
        body = "\n".join(lines[line_no + 1:end]).strip()
        if body:
            sections[canonical] = body
    return sections


def parse_resume(data: bytes, content_type: str | None = None, filename: str | None = None) -> ParsedResume:
    kind = detect_kind(content_type, filename)
    text = extract_text_from_pdf(data) if kind == "pdf" else extract_text_from_docx(data)

    contact = extract_contact(text)
    sections = parse_sections(text)
    if contact.email or contact.phone:
        # Not heading-delimited, but its presence is what Phase 8b's "section completeness" checks for.
        sections.setdefault("Contact", "\n".join(v for v in [contact.email, contact.phone] if v))

    skills = [ParsedSkill(skill=h.skill, category=h.category, evidence_span=h.evidence_span)
              for h in deterministic_extract(text)]

    return ParsedResume(contact=contact, sections=sections, bullets=extract_bullets(text), skills=skills,
                        raw_text=text, estimated_total_yoe=estimate_total_yoe(text))
