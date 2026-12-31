from datetime import UTC, datetime, timedelta

import pytest

from sportspilot_research.edge_benchmark import EdgeObservation1X2, evaluate_edge_benchmark


def observation(index: int, outcome: int) -> EdgeObservation1X2:
    decision = datetime(2026, 12, 1, tzinfo=UTC) + timedelta(days=index)
    model = (0.8, 0.1, 0.1) if outcome == 0 else (
        (0.1, 0.8, 0.1) if outcome == 1 else (0.1, 0.1, 0.8)
    )
    return EdgeObservation1X2(
        event_id=f"event-{index}",
        decision_at=decision,
        model_probabilities=model,
        market_probabilities=(1 / 3, 1 / 3, 1 / 3),
        outcome=outcome,
        model_trained_until=decision - timedelta(days=1),
        market_observed_at=decision - timedelta(minutes=1),
        market_source_count=2,
        market_max_age_seconds=300,
    )


def test_benchmark_reports_paired_model_market_scores_and_cluster_interval():
    rows = [observation(index, index % 3) for index in range(90)]
    report = evaluate_edge_benchmark(rows, bootstrap_iterations=200, seed=7)
    assert report.sample_size == 90
    assert report.event_clusters == 90
    assert report.model.brier < report.market.brier
    assert report.model.log_loss < report.market.log_loss
    assert report.brier_delta_cluster_interval[1] < 0
    assert report.log_loss_delta_cluster_interval[1] < 0


def test_rejects_training_cutoff_at_or_after_decision():
    row = observation(0, 0)
    with pytest.raises(ValueError, match="training cutoff"):
        EdgeObservation1X2(
            **{**row.__dict__, "model_trained_until": row.decision_at}
        )


def test_rejects_stale_or_future_market_reference():
    row = observation(0, 0)
    with pytest.raises(ValueError, match="stale"):
        EdgeObservation1X2(
            **{**row.__dict__, "market_observed_at": row.decision_at - timedelta(hours=1)}
        )
    with pytest.raises(ValueError, match="after decision"):
        EdgeObservation1X2(
            **{**row.__dict__, "market_observed_at": row.decision_at + timedelta(seconds=1)}
        )


def test_requires_independent_market_sources_and_unique_events():
    row = observation(0, 0)
    with pytest.raises(ValueError, match="two independent"):
        EdgeObservation1X2(**{**row.__dict__, "market_source_count": 1})
    with pytest.raises(ValueError, match="duplicate event_id"):
        evaluate_edge_benchmark([row, row], bootstrap_iterations=100)


def test_rejects_non_normalized_probabilities():
    row = observation(0, 0)
    with pytest.raises(ValueError, match="sum to one"):
        EdgeObservation1X2(**{**row.__dict__, "model_probabilities": (0.7, 0.2, 0.2)})


def test_segment_report_groups_by_season_and_matchday_and_marks_small_samples():
    rows = [observation(index, index % 3) for index in range(60)]
    labels = {
        row.event_id: {
            "season": "2026-27",
            "matchday": str(index // 10 + 1),
        }
        for index, row in enumerate(rows)
    }
    from sportspilot_research.edge_benchmark import evaluate_edge_segments

    reports = evaluate_edge_segments(rows, labels, minimum_segment_size=20)
    season = next(row for row in reports if row.dimension == "season")
    matchday = next(row for row in reports if row.dimension == "matchday")
    assert season.sample_size == 60
    assert season.minimum_sample_met
    assert matchday.sample_size == 10
    assert not matchday.minimum_sample_met
    assert season.model.brier < season.market.brier


def test_segment_report_rejects_missing_or_extra_event_labels():
    rows = [observation(0, 0), observation(1, 1)]
    with pytest.raises(ValueError, match="cover exactly"):
        from sportspilot_research.edge_benchmark import evaluate_edge_segments
        evaluate_edge_segments(rows, {"event-0": {"season": "2026-27"}})
