import json
from datetime import UTC, datetime, timedelta

import pytest

from sportspilot_research.edge_dataset import load_edge_dataset


def record(event_id: str = "event-1") -> dict[str, object]:
    decision = datetime(2026, 12, 20, 12, tzinfo=UTC)
    return {
        "event_id": event_id,
        "decision_at": decision.isoformat(),
        "model_probabilities": [0.5, 0.25, 0.25],
        "market_probabilities": [0.4, 0.3, 0.3],
        "outcome": 0,
        "model_trained_until": (decision - timedelta(days=1)).isoformat(),
        "market_observed_at": (decision - timedelta(seconds=30)).isoformat(),
        "market_source_count": 3,
        "market_max_age_seconds": 120,
        "segments": {"season": "2026-27", "matchday": "18"},
    }


def write_jsonl(path, *records):
    path.write_text("".join(json.dumps(item) + "\n" for item in records), encoding="utf-8")


def test_loads_normalized_records_and_segment_labels(tmp_path):
    path = tmp_path / "events.jsonl"
    write_jsonl(path, record("event-1"), record("event-2"))
    observations, labels = load_edge_dataset(path)
    assert [item.event_id for item in observations] == ["event-1", "event-2"]
    assert labels["event-1"] == {"season": "2026-27", "matchday": "18"}


def test_reports_line_number_for_invalid_json(tmp_path):
    path = tmp_path / "events.jsonl"
    path.write_text(json.dumps(record()) + "\n{invalid}\n", encoding="utf-8")
    with pytest.raises(ValueError, match=r"events.jsonl:2:"):
        load_edge_dataset(path)


@pytest.mark.parametrize(
    ("field", "value", "message"),
    [
        ("decision_at", "2026-12-20T12:00:00", "timezone"),
        ("model_trained_until", "2026-12-21T12:00:00+00:00", "training cutoff"),
        ("market_observed_at", "2026-12-20T10:00:00+00:00", "stale"),
        ("market_source_count", 1, "two independent"),
        ("segments", {}, "non-empty"),
        ("model_probabilities", [0.5, 0.3], "three values"),
    ],
)
def test_rejects_invalid_temporal_or_schema_evidence(tmp_path, field, value, message):
    item = record()
    item[field] = value
    path = tmp_path / "events.jsonl"
    write_jsonl(path, item)
    with pytest.raises(ValueError, match=message):
        load_edge_dataset(path)


def test_rejects_duplicate_event_and_duplicate_json_fields(tmp_path):
    path = tmp_path / "events.jsonl"
    write_jsonl(path, record("same"), record("same"))
    with pytest.raises(ValueError, match="duplicate event_id"):
        load_edge_dataset(path)

    path.write_text('{"event_id":"a","event_id":"b"}\n', encoding="utf-8")
    with pytest.raises(ValueError, match="duplicate JSON field"):
        load_edge_dataset(path)


def test_rejects_empty_dataset(tmp_path):
    path = tmp_path / "empty.jsonl"
    path.write_text("\n  \n", encoding="utf-8")
    with pytest.raises(ValueError, match="no event records"):
        load_edge_dataset(path)
