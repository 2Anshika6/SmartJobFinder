import json
import logging
from types import SimpleNamespace

from fastapi.testclient import TestClient

from app.logging_config import _JsonFormatter, _RunIdFilter, bind_run_id, log_llm_usage
from app.main import app


def _make_record(**extra: object) -> logging.LogRecord:
    record = logging.LogRecord(
        name="app.extract", level=logging.INFO, pathname=__file__, lineno=1,
        msg="a message", args=(), exc_info=None,
    )
    for key, value in extra.items():
        setattr(record, key, value)
    return record


def test_run_id_filter_stamps_the_bound_run_id() -> None:
    bind_run_id("run-123")
    try:
        record = _make_record()
        assert _RunIdFilter().filter(record) is True
        assert record.run_id == "run-123"
    finally:
        bind_run_id(None)


def test_run_id_filter_stamps_none_when_nothing_bound() -> None:
    bind_run_id(None)
    record = _make_record()
    _RunIdFilter().filter(record)
    assert record.run_id is None


def test_json_formatter_includes_run_id_and_extra_fields_but_not_when_absent() -> None:
    with_run_id = _make_record(run_id="run-123", llmInputTokens=42)
    payload = json.loads(_JsonFormatter().format(with_run_id))
    assert payload["runId"] == "run-123"
    assert payload["llmInputTokens"] == 42
    assert payload["message"] == "a message"

    without_run_id = _make_record(run_id=None)
    payload_no_run = json.loads(_JsonFormatter().format(without_run_id))
    assert "runId" not in payload_no_run


def test_log_llm_usage_computes_cost_from_configured_price(monkeypatch, caplog) -> None:
    monkeypatch.setattr("app.settings.settings.llm_input_price_per_million", 3.0)
    monkeypatch.setattr("app.settings.settings.llm_output_price_per_million", 15.0)
    logger = logging.getLogger("test.llm_usage")
    usage = SimpleNamespace(input_tokens=1000, output_tokens=500)

    with caplog.at_level(logging.INFO, logger="test.llm_usage"):
        log_llm_usage(logger, "jd_extract", usage)

    record = caplog.records[-1]
    assert record.llmOperation == "jd_extract"
    assert record.llmInputTokens == 1000
    assert record.llmOutputTokens == 500
    # (1000 * 3.0 + 500 * 15.0) / 1_000_000
    assert record.llmCostUsd == 0.0105


def test_log_llm_usage_is_a_noop_without_usage(caplog) -> None:
    logger = logging.getLogger("test.llm_usage")
    with caplog.at_level(logging.INFO, logger="test.llm_usage"):
        log_llm_usage(logger, "jd_extract", None)
    assert caplog.records == []


def test_health_endpoint_accepts_run_id_header_without_error() -> None:
    """The middleware shouldn't change response behavior; it only binds context for logging."""
    response = TestClient(app).get("/health", headers={"X-Run-Id": "run-456"})
    assert response.status_code == 200
