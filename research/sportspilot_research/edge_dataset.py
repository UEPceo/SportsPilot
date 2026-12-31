from __future__ import annotations

import json
from collections.abc import Mapping
from datetime import datetime
from pathlib import Path
from typing import Any

from sportspilot_research.edge_benchmark import EdgeObservation1X2


_REQUIRED_FIELDS = {
    "event_id",
    "decision_at",
    "model_probabilities",
    "market_probabilities",
    "outcome",
    "model_trained_until",
    "market_observed_at",
    "market_source_count",
    "market_max_age_seconds",
    "segments",
}


def _reject_duplicate_keys(pairs: list[tuple[str, Any]]) -> dict[str, Any]:
    result: dict[str, Any] = {}
    for key, value in pairs:
        if key in result:
            raise ValueError(f"duplicate JSON field: {key}")
        result[key] = value
    return result


def _timestamp(value: Any, field: str) -> datetime:
    if not isinstance(value, str) or not value.strip():
        raise ValueError(f"{field} must be a non-empty ISO-8601 string")
    try:
        parsed = datetime.fromisoformat(value.replace("Z", "+00:00"))
    except ValueError as exc:
        raise ValueError(f"{field} is not a valid ISO-8601 timestamp") from exc
    if parsed.tzinfo is None or parsed.utcoffset() is None:
        raise ValueError(f"{field} must include a timezone offset")
    return parsed


def _probabilities(value: Any, field: str) -> tuple[float, float, float]:
    if not isinstance(value, list) or len(value) != 3:
        raise ValueError(f"{field} must be a JSON array with three values [home, draw, away]")
    if any(isinstance(item, bool) or not isinstance(item, (int, float)) for item in value):
        raise ValueError(f"{field} must contain only numeric probabilities")
    return (float(value[0]), float(value[1]), float(value[2]))


def _parse_record(record: Any) -> tuple[EdgeObservation1X2, dict[str, str]]:
    if not isinstance(record, dict):
        raise ValueError("each JSONL record must be a JSON object")
    missing = _REQUIRED_FIELDS - record.keys()
    extra = record.keys() - _REQUIRED_FIELDS
    if missing:
        raise ValueError(f"missing required fields: {', '.join(sorted(missing))}")
    if extra:
        raise ValueError(f"unknown fields: {', '.join(sorted(extra))}")

    event_id = record["event_id"]
    if not isinstance(event_id, str) or not event_id.strip():
        raise ValueError("event_id must be a non-empty string")
    outcome = record["outcome"]
    if isinstance(outcome, bool) or not isinstance(outcome, int):
        raise ValueError("outcome must be integer 0 (home), 1 (draw), or 2 (away)")
    source_count = record["market_source_count"]
    if isinstance(source_count, bool) or not isinstance(source_count, int):
        raise ValueError("market_source_count must be an integer")
    max_age = record["market_max_age_seconds"]
    if isinstance(max_age, bool) or not isinstance(max_age, (int, float)):
        raise ValueError("market_max_age_seconds must be numeric")

    segments = record["segments"]
    if not isinstance(segments, dict) or not segments:
        raise ValueError("segments must be a non-empty object")
    normalized_segments: dict[str, str] = {}
    for dimension, value in segments.items():
        if not isinstance(dimension, str) or not dimension.strip():
            raise ValueError("segment dimension names must be non-empty strings")
        if not isinstance(value, str) or not value.strip():
            raise ValueError(f"segment {dimension!r} must have a non-empty string value")
        normalized_segments[dimension] = value

    observation = EdgeObservation1X2(
        event_id=event_id,
        decision_at=_timestamp(record["decision_at"], "decision_at"),
        model_probabilities=_probabilities(record["model_probabilities"], "model_probabilities"),
        market_probabilities=_probabilities(record["market_probabilities"], "market_probabilities"),
        outcome=outcome,
        model_trained_until=_timestamp(record["model_trained_until"], "model_trained_until"),
        market_observed_at=_timestamp(record["market_observed_at"], "market_observed_at"),
        market_source_count=source_count,
        market_max_age_seconds=float(max_age),
    )
    return observation, normalized_segments


def load_edge_dataset(
    path: str | Path,
) -> tuple[tuple[EdgeObservation1X2, ...], dict[str, dict[str, str]]]:
    """Load strict one-event-per-line JSONL and validate all temporal evidence."""
    observations: list[EdgeObservation1X2] = []
    labels: dict[str, dict[str, str]] = {}
    with Path(path).open("r", encoding="utf-8") as source:
        for line_number, raw_line in enumerate(source, start=1):
            if not raw_line.strip():
                continue
            try:
                record = json.loads(raw_line, object_pairs_hook=_reject_duplicate_keys)
                observation, segments = _parse_record(record)
                if observation.event_id in labels:
                    raise ValueError(f"duplicate event_id: {observation.event_id}")
                observations.append(observation)
                labels[observation.event_id] = segments
            except (json.JSONDecodeError, ValueError, TypeError) as exc:
                raise ValueError(f"{path}:{line_number}: {exc}") from exc
    if not observations:
        raise ValueError(f"{path}: dataset contains no event records")
    return tuple(observations), labels
