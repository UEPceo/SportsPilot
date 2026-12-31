from datetime import UTC, datetime, timedelta

import pytest

from sportspilot_research.football_data import MatchResult
from sportspilot_research.walk_forward import (
    build_walk_forward_predictions,
    evaluate_walk_forward,
    report_to_dict,
)


def season_matches(count: int = 420) -> list[MatchResult]:
    start = datetime(2024, 8, 1, 15, tzinfo=UTC)
    rows = []
    for index in range(count):
        kickoff = start + timedelta(days=2 * index)
        home, away = (1, 2) if index % 2 == 0 else (2, 1)
        home_goals, away_goals = ((2, 0) if index % 3 == 0 else
                                  (1, 1) if index % 3 == 1 else (0, 1))
        rows.append(MatchResult(
            match_id=index + 1,
            utc_date=kickoff,
            status="FINISHED",
            matchday=index + 1,
            home_team_id=home,
            home_team=f"Team {home}",
            away_team_id=away,
            away_team=f"Team {away}",
            home_goals=home_goals,
            away_goals=away_goals,
            last_updated=kickoff + timedelta(hours=3),
        ))
    return rows


def test_walk_forward_uses_only_results_available_before_each_decision():
    rows = season_matches(30)
    predictions, missing, insufficient = build_walk_forward_predictions(rows)
    assert missing == 0
    assert insufficient > 0
    assert predictions
    for prediction in predictions:
        assert prediction.result_available_at > prediction.decision_at
        assert prediction.training_matches > 0


def test_walk_forward_calibration_and_holdout_are_chronological():
    report = evaluate_walk_forward(
        season_matches(),
        minimum_calibration_sample=100,
        minimum_test_sample=50,
        calibration_fraction=0.4,
    )
    assert report.calibration_sample_size >= 100
    assert report.test_sample_size >= 50
    assert report.raw_test.sample_size == report.test_sample_size
    assert report.calibrated_test.sample_size == report.test_sample_size
    assert 0.05 <= report.temperature <= 20.0
    assert sum(row.sample_size for row in report.calibration_bins) == report.test_sample_size
    assert report.validation_status == (
        "probability_holdout_only_not_market_edge_or_profit_validation"
    )
    assert report_to_dict(report)["calibration_cutoff"].endswith("+00:00")


def test_walk_forward_excludes_results_without_availability_timestamp():
    rows = season_matches(30)
    rows[0] = MatchResult(
        match_id=rows[0].match_id,
        utc_date=rows[0].utc_date,
        status=rows[0].status,
        matchday=rows[0].matchday,
        home_team_id=rows[0].home_team_id,
        home_team=rows[0].home_team,
        away_team_id=rows[0].away_team_id,
        away_team=rows[0].away_team,
        home_goals=rows[0].home_goals,
        away_goals=rows[0].away_goals,
        last_updated=None,
    )
    _, missing, _ = build_walk_forward_predictions(rows)
    assert missing == 1


def test_walk_forward_fails_closed_without_enough_real_predictions():
    with pytest.raises(ValueError, match="insufficient walk-forward predictions"):
        evaluate_walk_forward(
            season_matches(30),
            minimum_calibration_sample=100,
            minimum_test_sample=50,
        )
