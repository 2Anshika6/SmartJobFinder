"""Phase 12: structured JSON logs, correlated by run_id across the whole pipeline.

Java sets the X-Run-Id header (AiServiceClient) from the same pipeline_run id it already tags its own Kafka
event chain with via MDC (RunIdPropagationConfig). RunIdMiddleware in main.py binds that header to the
contextvar below for the life of the request, so every log line emitted while handling it — including the
LLM token-usage lines from extract.py/tailor.py — carries the same id Java's logs do.
"""

from __future__ import annotations

import logging
from contextvars import ContextVar

_run_id: ContextVar[str | None] = ContextVar("run_id", default=None)

# Attributes every LogRecord already has; anything else on it came from a caller's `extra={...}` and belongs
# in the JSON payload.
_STANDARD_ATTRS = set(logging.makeLogRecord({}).__dict__.keys()) | {"message", "asctime", "run_id"}


def bind_run_id(run_id: str | None) -> None:
    _run_id.set(run_id)


class _RunIdFilter(logging.Filter):
    def filter(self, record: logging.LogRecord) -> bool:
        record.run_id = _run_id.get()
        return True


class _JsonFormatter(logging.Formatter):
    def format(self, record: logging.LogRecord) -> str:
        import json

        payload: dict[str, object] = {
            "timestamp": self.formatTime(record, "%Y-%m-%dT%H:%M:%S%z"),
            "level": record.levelname,
            "logger": record.name,
            "message": record.getMessage(),
        }
        run_id = getattr(record, "run_id", None)
        if run_id:
            payload["runId"] = run_id
        for key, value in record.__dict__.items():
            if key not in _STANDARD_ATTRS and not key.startswith("_"):
                payload[key] = value
        if record.exc_info:
            payload["exception"] = self.formatException(record.exc_info)
        return json.dumps(payload, default=str)


def configure_logging(level: int = logging.INFO) -> None:
    handler = logging.StreamHandler()
    handler.setFormatter(_JsonFormatter())
    # A handler-level filter, not a logger-level one: a logger-level filter only runs for records logged
    # directly on that logger, never for child loggers (app.extract, app.tailor, ...) propagating up to it.
    # A handler's filter runs for every record that reaches it regardless of which logger originated it.
    handler.addFilter(_RunIdFilter())
    root = logging.getLogger()
    root.handlers = [handler]
    root.setLevel(level)


def log_llm_usage(logger: logging.Logger, operation: str, usage: object) -> None:
    """Logs input/output token counts (and, if a price is configured, an estimated cost) for one LLM call.

    `settings.llm_*_price_per_million` default to 0 rather than a hardcoded guess at Anthropic's current
    price list — costUsd comes out as 0.0 until the deployer sets real rates, instead of silently being wrong.
    """
    if usage is None:
        return
    from app.settings import settings

    input_tokens = getattr(usage, "input_tokens", None)
    output_tokens = getattr(usage, "output_tokens", None)
    cost_usd = None
    if input_tokens is not None and output_tokens is not None:
        cost_usd = round(
            (input_tokens * settings.llm_input_price_per_million
             + output_tokens * settings.llm_output_price_per_million) / 1_000_000,
            6,
        )
    logger.info(
        "llm_usage",
        extra={
            "llmOperation": operation,
            "llmInputTokens": input_tokens,
            "llmOutputTokens": output_tokens,
            "llmCostUsd": cost_usd,
        },
    )
