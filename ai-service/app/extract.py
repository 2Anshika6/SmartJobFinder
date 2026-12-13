"""Phase 6: JD skill extraction.

Two passes, in order:
1. Deterministic taxonomy match (`deterministic_extract`) — zero cost, catches the common case.
2. LLM pass (`llm_extract`) — finds what the taxonomy missed. Every skill it returns must quote text that is
   actually in the JD, so the caller can verify it (never trust an LLM's word alone — checking the quote is
   what makes "never invent skills" enforceable outside the model).

Requirement level (REQUIRED vs PREFERRED) is decided by which half of the JD a skill's evidence sentence sits
in relative to phrases like "nice to have" — a heuristic for the deterministic pass; the LLM pass decides it
directly, since it sees the whole JD's structure.
"""

from __future__ import annotations

import logging
import re
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field
from pydantic.alias_generators import to_camel

from app.logging_config import log_llm_usage
from app.settings import settings
from app.taxonomy import TAXONOMY

logger = logging.getLogger(__name__)

PROMPT_VERSION = 1

Requirement = Literal["REQUIRED", "PREFERRED"]


class CamelModel(BaseModel):
    """JSON at this service's boundary is camelCase, matching the Java side's Jackson defaults."""

    model_config = ConfigDict(alias_generator=to_camel, populate_by_name=True)

# Sections after one of these headings (case-insensitive) default to PREFERRED unless the sentence itself says
# "required"/"must have".
_PREFERRED_SECTION_HEADINGS = re.compile(
    r"(nice to have|preferred qualifications?|bonus points?|good to have|pluses?)\s*:?",
    re.IGNORECASE,
)
_REQUIRED_HINT = re.compile(r"\b(required|must have|must-have|minimum qualifications?)\b", re.IGNORECASE)


class SkillHit(CamelModel):
    skill: str
    category: str | None = None
    requirement: Requirement
    confidence: float = Field(ge=0, le=1)
    evidence_span: str
    source: Literal["TAXONOMY", "LLM"]


class LlmSkill(CamelModel):
    skill: str
    requirement: Requirement
    evidence_span: str = Field(description="A short quote copied verbatim from the job description.")


class JDExtraction(CamelModel):
    """What the LLM pass returns. Skills the taxonomy found aren't asked for again (see the prompt)."""

    min_yoe: int | None = None
    max_yoe: int | None = None
    additional_skills: list[LlmSkill] = Field(default_factory=list)
    responsibilities: list[str] = Field(default_factory=list)


class ExtractionResult(CamelModel):
    min_yoe: int | None = None
    max_yoe: int | None = None
    skills: list[SkillHit]
    responsibilities: list[str] = Field(default_factory=list)
    llm_used: bool
    degraded: bool = False
    prompt_version: int = PROMPT_VERSION


def _requirement_for(jd_text: str, match_start: int) -> Requirement:
    """PREFERRED once we've passed a "nice to have"-style heading with no closer REQUIRED heading after it."""
    last_preferred = None
    for m in _PREFERRED_SECTION_HEADINGS.finditer(jd_text, 0, match_start):
        last_preferred = m
    if last_preferred is None:
        return "REQUIRED"
    # A "Required" heading between the preferred heading and the match overrides it back.
    between = jd_text[last_preferred.end():match_start]
    return "PREFERRED" if not _REQUIRED_HINT.search(between) else "REQUIRED"


# Catches "5+ years", "5-7 years", "at least 5 years", "minimum of 5 years of experience". Takes the lowest
# number mentioned when a range is given, since that's the actual bar a candidate must clear.
_YOE_PATTERN = re.compile(
    r"(?:minimum\s+of\s+|at\s+least\s+)?(\d{1,2})\s*(?:\+|-\s*\d{1,2})?\s*years?\s+(?:of\s+)?(?:relevant\s+)?experience",
    re.IGNORECASE,
)


def deterministic_min_yoe(jd_text: str) -> int | None:
    """Regex fallback for the one LLM-only field the scorer actually depends on numerically: without a real
    experience-years figure, FitScorer.experienceScore() can't tell a 2-YoE candidate from a senior one, and
    silently defaults to a perfect match. Catching the common phrasing here means that still works even with
    no ANTHROPIC_API_KEY configured, instead of only ever being right when the paid LLM pass ran."""
    match = _YOE_PATTERN.search(jd_text)
    return int(match.group(1)) if match else None


def deterministic_extract(jd_text: str) -> list[SkillHit]:
    hits: dict[str, SkillHit] = {}
    for canonical, (category, aliases) in TAXONOMY.items():
        for term in [canonical, *aliases]:
            pattern = re.compile(
                r"(?<![A-Za-z0-9])" + re.escape(term) + r"(?![A-Za-z0-9])", re.IGNORECASE
            )
            match = pattern.search(jd_text)
            if match is None:
                continue
            key = canonical.lower()
            if key in hits:
                break  # already found this skill via an earlier alias
            hits[key] = SkillHit(
                skill=canonical,
                category=category,
                requirement=_requirement_for(jd_text, match.start()),
                confidence=1.0,
                evidence_span=match.group(0),
                source="TAXONOMY",
            )
            break
    return list(hits.values())


_SYSTEM_PROMPT = """You extract structured requirements from a software job description. Be precise:
- Only report a skill if it is explicitly named in the text. Never infer a skill from context or seniority.
- evidence_span must be an exact, verbatim substring of the job description (copy-paste, not a paraphrase).
- Do not repeat skills already given to you in the "already found" list.
- min_yoe / max_yoe are years of experience the JD explicitly states; omit if not stated.
- responsibilities are short (<15 word) paraphrases of what the role actually does day to day."""


def llm_extract(jd_text: str, already_found: list[str]) -> JDExtraction | None:
    """Returns None (never raises) when no API key is configured, so callers degrade to taxonomy-only."""
    if not settings.anthropic_api_key:
        return None
    import anthropic  # lazy import: the module loads fine without this package for taxonomy-only tests

    client = anthropic.Anthropic(api_key=settings.anthropic_api_key)
    already = ", ".join(already_found) if already_found else "(none)"
    try:
        response = client.messages.parse(
            model=settings.extraction_model,
            max_tokens=2048,
            system=[{"type": "text", "text": _SYSTEM_PROMPT, "cache_control": {"type": "ephemeral"}}],
            messages=[{
                "role": "user",
                "content": f"Already found (do not repeat): {already}\n\nJob description:\n{jd_text}",
            }],
            output_format=JDExtraction,
        )
        log_llm_usage(logger, "jd_extract", getattr(response, "usage", None))
        return response.parsed_output
    except Exception:  # noqa: BLE001 - a flaky/expensive external call must never take the pipeline down
        logger.exception("LLM extraction failed; falling back to taxonomy-only result")
        return None


def extract(jd_text: str) -> ExtractionResult:
    taxonomy_hits = deterministic_extract(jd_text)
    already = [h.skill for h in taxonomy_hits]

    llm_result = llm_extract(jd_text, already)
    skills = list(taxonomy_hits)
    min_yoe = max_yoe = None
    responsibilities: list[str] = []

    if llm_result is not None:
        min_yoe, max_yoe = llm_result.min_yoe, llm_result.max_yoe
        responsibilities = llm_result.responsibilities
        for s in llm_result.additional_skills:
            # The claim guard that matters most: only keep it if the quote is real.
            if s.evidence_span and s.evidence_span.lower() in jd_text.lower():
                skills.append(SkillHit(skill=s.skill, category=None, requirement=s.requirement,
                                        confidence=0.7, evidence_span=s.evidence_span, source="LLM"))
            else:
                logger.warning("Dropping LLM skill %r: evidence_span not found verbatim in the JD", s.skill)

    if min_yoe is None:
        min_yoe = deterministic_min_yoe(jd_text)

    return ExtractionResult(min_yoe=min_yoe, max_yoe=max_yoe, skills=skills,
                            responsibilities=responsibilities, llm_used=llm_result is not None,
                            degraded=bool(settings.anthropic_api_key) and llm_result is None)
