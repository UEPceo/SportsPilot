from datetime import UTC, datetime, timedelta

import pytest

from sportspilot_research.football_data import MatchResult
from sportspilot_research.poisson_baseline import (
    derive_venue_rates,
    predict_1x2_poisson_baseline,
)


AS_OF = datetime(2026, 12, 31, 12, tzinfo=UTC)


def match(
    match_id: int, day: int, home: int, away: int, home_goals: int | None,
    away_goals: int | None, status: str = "FINISHED",
) -> MatchResult:
    return MatchResult(
        match_id, AS_OF - timedelta(days=day), status, day, home, f"Team {home}",
        away, f"Team {away}", home_goals, away_goals, None,
    )


def history() -> list[MatchResult]:
    return [
        match(1, 1, 1, 2, 3, 0),
        match(2, 2, 3, 1, 0, 2),
        match(3, 3, 1, 4, 2, 1),
        match(4, 4, 2, 1, 1, 1),
        match(5, 5, 4, 2, 2, 0),
        match(6, 6, 3, 2, 1, 2),
        match(7, 7, 2, 3, 0, 1),
        match(8, 8, 4, 1, 0, 2),
    ]


def test_venue_rates_use_only_completed_matches_before_cutoff():
    rows = history() + [
        match(9, 0, 1, 2, 8, 0),
        match(10, 9, 1, 2, None, None, "SCHEDULED"),
    ]
    rates = {row.team_id: row for row in derive_venue_rates(rows, AS_OF)}
    assert rates[1].home_matches == 2
    assert rates[1].home_goals_for == 5
    assert rates[1].away_matches == 3
    assert rates[1].away_goals_for == 5


def test_poisson_baseline_returns_normalized_probabilities_and_provenance():
    prediction = predict_1x2_poisson_baseline(history(), 1, 2, AS_OF)
    assert sum(prediction.probabilities) == pytest.approx(1.0, abs=1e-12)
    assert all(0.0 < probability < 1.0 for probability in prediction.probabilities)
    assert prediction.training_matches == 8
    assert prediction.home_history_matches == 2
    assert prediction.away_history_matches == 3
    assert prediction.model_id == "poisson_venue_baseline_v1:PD"
    assert prediction.competition_code == "PD"


def test_baseline_rejects_missing_venue_history_and_future_information():
    with pytest.raises(ValueError, match="insufficient venue-specific history"):
        predict_1x2_poisson_baseline(history(), 1, 99, AS_OF)
    future_only = [match(11, 0, 1, 2, 4, 0)]
    with pytest.raises(ValueError, match="no completed pre-decision"):
        predict_1x2_poisson_baseline(future_only, 1, 2, AS_OF)


def test_baseline_rejects_invalid_decision_and_team_identity():
    with pytest.raises(ValueError, match="must differ"):
        predict_1x2_poisson_baseline(history(), 1, 1, AS_OF)
    with pytest.raises(ValueError, match="timezone-aware"):
        derive_venue_rates(history(), datetime(2026, 12, 31, 12))


def test_baseline_prediction_isolated_by_competition():
    mixed = history() + [
        MatchResult(
            match.match_id + 100,
            match.utc_date,
            match.status,
            match.matchday,
            match.home_team_id,
            match.home_team,
            match.away_team_id,
            match.away_team,
            match.home_goals,
            match.away_goals,
            match.last_updated,
            "PL",
        )
        for match in history()
    ]
    prediction = predict_1x2_poisson_baseline(
        mixed, 1, 2, AS_OF, competition_code="PL"
    )
    assert prediction.competition_code == "PL"
    assert prediction.model_id == "poisson_venue_baseline_v1:PL"
    assert prediction.training_matches == 8
