"""Phase 9: resume tailoring.

The LLM proposes targeted bullet edits — not a whole new resume, so each one stays reviewable and diffable
(docs/PLAN.md, D2). The claim guard then checks the tailored bullets never assert a skill the master resume
and the user's approved skills don't already cover: it re-runs Phase 6's deterministic taxonomy match (the
same "only report what's literally there" logic) over the *edits*, not the model's word for it. One retry
naming the violations; if it still fails, the variant is rejected and never offered for download.

Formatting: edits are applied paragraph-by-paragraph in the source .docx (never a from-scratch regeneration),
but only at the "whole paragraph text" level, not per-run — a bullet that mixes bold and plain runs collapses
to the formatting of its first run after being edited. Good enough for the common "one run per bullet" case
a plain-text resume produces; a known gap for a resume built to use inline emphasis. PDF rendering from the
tailored .docx (the plan's "PDF rendered from the docx, never edited in place") needs a docx->pdf converter —
LibreOffice headless in production — which is out of scope here; only the tailored .docx is produced.
"""

from __future__ import annotations

import base64
import io
import logging

from pydantic import Field

from app.extract import CamelModel, deterministic_extract
from app.logging_config import log_llm_usage
from app.resume_parse import download, extract_text_from_docx
from app.settings import settings

logger = logging.getLogger(__name__)

MODEL_NAME = settings.tailor_model
PROMPT_VERSION = 1


class TailorEdit(CamelModel):
    section: str = Field(description="Which resume section this bullet belongs to, e.g. 'Experience'.")
    original: str = Field(description="The exact bullet text as it appears in the master resume.")
    revised: str = Field(description="The rewritten bullet.")
    rationale: str = Field(description="One sentence: why this makes the resume a better match for the JD.")
    keywords_added: list[str] = Field(default_factory=list)


class LlmTailorEdits(CamelModel):
    edits: list[TailorEdit] = Field(default_factory=list)


class TailorRequest(CamelModel):
    jd_text: str = Field(min_length=1)
    resume_url: str = Field(min_length=1, description="Presigned S3 GET for the master .docx.")
    required_skills: list[str] = Field(default_factory=list)
    preferred_skills: list[str] = Field(default_factory=list)
    approved_skills: list[str] = Field(default_factory=list, description="The user's confirmed skill ceiling")


class TailorResult(CamelModel):
    edits: list[TailorEdit]
    claim_guard_status: str  # "PASSED" | "REJECTED"
    violations: list[str] = Field(default_factory=list)
    tailored_docx_base64: str | None = None
    model: str = MODEL_NAME
    prompt_version: int = PROMPT_VERSION


_SYSTEM_PROMPT = """You tailor resume bullets to a target job description. Rules, strictly:
- Only rewrite bullets that already exist in the master resume text given to you.
- Never introduce a skill, tool, technology, metric, or achievement that isn't already implied by the master
  resume or explicitly listed as one of the user's approved skills.
- Re-emphasize and rephrase toward the JD's language; do not invent.
- Propose 3 to 6 edits, the ones with the highest impact on matching the required and preferred skills listed.
- Each "original" must be an exact, verbatim substring of the master resume text."""


def _claim_set(text: str) -> set[str]:
    return {hit.skill.lower() for hit in deterministic_extract(text)}


def _propose_edits(master_text: str, jd_text: str, required: list[str], preferred: list[str],
                   retry_note: str | None = None) -> list[TailorEdit]:
    from google import genai

    client = genai.Client(api_key=settings.gemini_api_key)
    user_content = (
        f"Required skills: {', '.join(required) or '(none extracted)'}\n"
        f"Preferred skills: {', '.join(preferred) or '(none extracted)'}\n\n"
        f"Job description:\n{jd_text}\n\nMaster resume:\n{master_text}"
    )
    if retry_note:
        user_content += f"\n\n{retry_note}"
    interaction = client.interactions.create(
        model=MODEL_NAME,
        stream=False,
        system_instruction=_SYSTEM_PROMPT,
        input=user_content,
        response_format={
            "type": "text",
            "mime_type": "application/json",
            "schema": LlmTailorEdits.model_json_schema(),
        },
    )
    log_llm_usage(logger, "resume_tailor", getattr(interaction, "usage", None))
    output = getattr(interaction, "output_text", None)
    if not isinstance(output, str) or not output.strip():
        raise RuntimeError("Tailoring provider returned no edits")
    parsed = LlmTailorEdits.model_validate_json(output)
    return parsed.edits


def _violations(edits: list[TailorEdit], allowed: set[str], master_text: str) -> list[str]:
    claimed: set[str] = set()
    originals: list[str] = []
    invalid_source = False
    for edit in edits:
        claimed |= _claim_set(edit.revised)
        claimed |= {skill.strip().lower() for skill in edit.keywords_added if skill.strip()}
        if (
            not edit.original.strip()
            or "\n" in edit.original
            or master_text.count(edit.original) != 1
            or any(edit.original in prev or prev in edit.original for prev in originals)
        ):
            invalid_source = True
        originals.append(edit.original)
    violations = sorted(claimed - allowed)
    if invalid_source:
        violations.append("An edit does not identify a unique, non-overlapping source passage")
    return violations


def _apply_edits(docx_bytes: bytes, edits: list[TailorEdit]) -> bytes:
    import docx

    document = docx.Document(io.BytesIO(docx_bytes))
    for paragraph in document.paragraphs:
        text = paragraph.text
        for edit in edits:
            if edit.original and edit.original in text:
                text = text.replace(edit.original, edit.revised, 1)
        if text != paragraph.text and paragraph.runs:
            paragraph.runs[0].text = text
            for run in paragraph.runs[1:]:
                run.text = ""
    buf = io.BytesIO()
    document.save(buf)
    return buf.getvalue()


def tailor_resume(request: TailorRequest) -> TailorResult:
    if not settings.gemini_api_key:
        raise RuntimeError("GEMINI_API_KEY is not configured; tailoring requires the LLM")

    docx_bytes, _ = download(request.resume_url)
    master_text = extract_text_from_docx(docx_bytes)
    allowed = _claim_set(master_text) | {s.lower() for s in request.approved_skills}

    edits = _propose_edits(master_text, request.jd_text, request.required_skills, request.preferred_skills)
    violations = _violations(edits, allowed, master_text)

    if violations:
        logger.warning("Claim guard violations on first pass: %s — retrying once", violations)
        retry_note = ("Your previous edits claimed skills not present in the master resume or approved list: "
                      f"{', '.join(violations)}. Remove or rephrase those bullets so they claim nothing "
                      "beyond what the master resume or the approved skill list already supports.")
        edits = _propose_edits(master_text, request.jd_text, request.required_skills,
                               request.preferred_skills, retry_note=retry_note)
        violations = _violations(edits, allowed, master_text)

    if violations:
        return TailorResult(edits=edits, claim_guard_status="REJECTED", violations=violations)

    tailored_docx = _apply_edits(docx_bytes, edits)
    return TailorResult(edits=edits, claim_guard_status="PASSED",
                        tailored_docx_base64=base64.b64encode(tailored_docx).decode("ascii"))
