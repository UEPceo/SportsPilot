import json
from datetime import UTC, datetime, timedelta

from sportspilot_research.edge_report import build_report, main


def record(index: int) -> dict[str, object]:
    decision = datetime(2026, 12, 1, tzinfo=UTC) + timedelta(days=index)
    outcome = index % 3
    probabilities = [(0.8, 0.1, 0.1), (0.1, 0.8, 0.1), (0.1, 0.1, 0.8)][outcome]
    return {
        "event_id": f"event-{index}",
        "decision_at": decision.isoformat(),
        "model_probabilities": list(probabilities),
        "market_probabilities": [1 / 3, 1 / 3, 1 / 3],
        "outcome": outcome,
        "model_trained_until": (decision - timedelta(days=1)).isoformat(),
        "market_observed_at": (decision - timedelta(minutes=1)).isoformat(),
        "market_source_count": 2,
        "market_max_age_seconds": 300,
        "segments": {"season": "2026-27", "matchday": str(index // 10)},
    }


def test_build_report_is_reproducible_and_contains_segment_diagnostics(tmp_path):
    source = tmp_path / "events.jsonl"
    source.write_text("".join(json.dumps(record(i)) + "\n" for i in range(60)), encoding="utf-8")
    first = build_report(source, bootstrap_iterations=200, seed=13, minimum_segment_size=20)
    second = build_report(source, bootstrap_iterations=200, seed=13, minimum_segment_size=20)
    assert first == second
    assert first["aggregate"]["sample_size"] == 60
    assert any(not item["minimum_sample_met"] for item in first["segments"])


def test_cli_writes_atomic_json_report(tmp_path):
    source = tmp_path / "events.jsonl"
    output = tmp_path / "reports" / "edge.json"
    source.write_text("".join(json.dumps(record(i)) + "\n" for i in range(60)), encoding="utf-8")
    assert main([
        "--input", str(source),
        "--output", str(output),
        "--bootstrap-iterations", "100",
        "--minimum-segment-size", "10",
    ]) == 0
    report = json.loads(output.read_text(encoding="utf-8"))
    assert report["schema_version"] == 1
    assert report["aggregate"]["sample_size"] == 60
