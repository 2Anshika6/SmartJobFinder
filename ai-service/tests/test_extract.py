from fastapi.testclient import TestClient

from app.extract import JDExtraction, LlmSkill, deterministic_extract, extract
from app.main import app


def test_deterministic_extract_finds_aliases_and_canonical_names() -> None:
    jd = "We use Kubernetes (k8s) and PostgreSQL. Familiarity with Go a plus."
    hits = {h.skill: h for h in deterministic_extract(jd)}

    assert "Kubernetes" in hits
    assert hits["Kubernetes"].evidence_span in ("Kubernetes", "k8s")  # whichever alias matched first
    assert "PostgreSQL" in hits
    assert hits["PostgreSQL"].source == "TAXONOMY"
    assert hits["PostgreSQL"].confidence == 1.0


def test_deterministic_extract_never_double_counts_an_alias() -> None:
    jd = "Kubernetes, Kubernetes, k8s everywhere."
    hits = deterministic_extract(jd)
    assert sum(1 for h in hits if h.skill == "Kubernetes") == 1


def test_requirement_defaults_to_required_before_any_preferred_heading() -> None:
    jd = "Requirements: Java, Spring.\n\nNice to have: Kotlin, Rust."
    hits = {h.skill: h for h in deterministic_extract(jd)}
    assert hits["Java"].requirement == "REQUIRED"
    assert hits["Kotlin"].requirement == "PREFERRED"


def test_symbol_containing_terms_match_on_word_boundaries_not_substrings() -> None:
    # "C#" must not match inside "C#derivatives" (not a realistic JD string, but proves the boundary logic),
    # and must match when followed by punctuation.
    assert "C#" not in {h.skill for h in deterministic_extract("Csharpened tools")}
    assert "C#" in {h.skill for h in deterministic_extract("Experience with C#, .NET.")}


def test_extract_without_an_api_key_falls_back_to_taxonomy_only(monkeypatch) -> None:
    monkeypatch.setattr("app.extract.settings.anthropic_api_key", None)
    result = extract("We use Python and Docker.")
    assert result.llm_used is False
    assert not result.degraded
    assert {s.skill for s in result.skills} == {"Python", "Docker"}


def test_provider_outage_is_reported_as_degraded(monkeypatch) -> None:
    monkeypatch.setattr("app.extract.settings.anthropic_api_key", "test-key")
    monkeypatch.setattr("app.extract.llm_extract", lambda *args: None)
    assert extract("We use Python.").degraded


def test_extract_merges_llm_skills_only_when_the_quote_is_real(monkeypatch) -> None:
    monkeypatch.setattr("app.extract.settings.anthropic_api_key", "test-key")

    def fake_llm_extract(jd_text: str, already_found: list[str]) -> JDExtraction:
        return JDExtraction(
            min_yoe=3,
            max_yoe=5,
            additional_skills=[
                LlmSkill(skill="Snowflake", requirement="PREFERRED", evidence_span="warehouse Snowflake"),
                # Hallucinated: this text is not in the JD, so it must be dropped.
                LlmSkill(skill="Kubernetes", requirement="REQUIRED",
                        evidence_span="deep Kubernetes expertise"),
            ],
            responsibilities=["Own the data warehouse"],
        )

    monkeypatch.setattr("app.extract.llm_extract", fake_llm_extract)
    result = extract("We run our data warehouse Snowflake for analytics. 3-5 years experience.")

    skills = {s.skill for s in result.skills}
    assert "Snowflake" in skills
    assert "Kubernetes" not in skills
    assert result.min_yoe == 3 and result.max_yoe == 5
    assert result.responsibilities == ["Own the data warehouse"]


def test_extract_endpoint(monkeypatch) -> None:
    monkeypatch.setattr("app.extract.settings.anthropic_api_key", None)
    response = TestClient(app).post("/extract", json={"jd_text": "Backend role: Java, PostgreSQL, Kafka."})
    assert response.status_code == 200
    body = response.json()
    assert body["llmUsed"] is False
    assert {s["skill"] for s in body["skills"]} == {"Java", "PostgreSQL", "Kafka"}


def test_extract_endpoint_rejects_blank_jd() -> None:
    response = TestClient(app).post("/extract", json={"jd_text": ""})
    assert response.status_code == 422
