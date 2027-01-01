from datetime import UTC, datetime, timedelta

import pytest

from sportspilot_research.football_data import MatchResult
from sportspilot_research.recency_weighted_poisson import predict_1x2_recency_weighted


AS_OF = datetime(2026, 12, 31, 12, tzinfo=UTC)


def match(match_id: int, days_ago: int, home: int, away: int, hg: int | None, ag: int | None,
          status: str = "FINISHED") -> MatchResult:
    return MatchResult(
        match_id, AS_OF - timedelta(days=days_ago), status, None,
        home, f"Team {home}", away, f"Team {away}", hg, ag, None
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


def test_recency_weighted_poisson_is_normalized_and_exposes_effective_sample_size():
    prediction = predict_1x2_recency_weighted(history(), 1, 2, AS_OF)
    assert sum(prediction.probabilities) == pytest.approx(1.0, abs=1e-12)
    assert all(0.0 < probability < 1.0 for probability in prediction.probabilities)
    assert prediction.training_matches == 8
    assert prediction.home_venue_matches == 2
    assert prediction.away_venue_matches == 3
    assert 0.0 < prediction.home_effective_sample_size <= 2.0
    assert 0.0 < prediction.away_effective_sample_size <= 3.0
    assert prediction.model_id == "poisson_venue_recency_challenger_v1:PD"
    assert prediction.competition_code == "PD"


def test_recency_weights_are_sensitive_to_half_life():
    short = predict_1x2_recency_weighted(history(), 1, 2, AS_OF, half_life_days=2.0)
    long = predict_1x2_recency_weighted(history(), 1, 2, AS_OF, half_life_days=180.0)
    assert short.probabilities != pytest.approx(long.probabilities, abs=1e-8)


def test_future_unfinished_and_out_of_horizon_matches_are_excluded():
    rows = history() + [
        match(9, 0, 1, 2, 9, 0),
        match(10, 1, 1, 2, None, None, "SCHEDULED"),
        match(11, 500, 1, 2, 0, 9),
    ]
    prediction = predict_1x2_recency_weighted(rows, 1, 2, AS_OF)
    assert prediction.training_matches == 8


def test_recency_model_rejects_missing_venue_history_and_invalid_parameters():
    with pytest.raises(ValueError, match="insufficient venue-specific history"):
        predict_1x2_recency_weighted(history(), 1, 99, AS_OF)
    with pytest.raises(ValueError, match="half_life_days"):
        predict_1x2_recency_weighted(history(), 1, 2, AS_OF, half_life_days=0.0)
    with pytest.raises(ValueError, match="timezone-aware"):
        predict_1x2_recency_weighted(history(), 1, 2, datetime(2026, 12, 31, 12))


def test_model_identity_isolated_by_competition_code():
    pl_history = [
        MatchResult(
            row.match_id, row.utc_date, row.status, row.matchday,
            row.home_team_id, row.home_team, row.away_team_id, row.away_team,
            row.home_goals, row.away_goals, row.last_updated, "PL"
        )
        for row in history()
    ]
    prediction = predict_1x2_recency_weighted(pl_history, 1, 2, AS_OF, competition_code="PL")
    assert prediction.competition_code == "PL"
    assert prediction.model_id == "poisson_venue_recency_challenger_v1:PL"



def test_recency_model_rejects_invalid_competition_code():
    with pytest.raises(ValueError, match="competition_code"):
        predict_1x2_recency_weighted(history(), 1, 2, AS_OF, competition_code="../PL")


def test_recency_model_does_not_pool_other_competition_history():
    mixed = history() + [
        MatchResult(
            row.match_id + 100,
            row.utc_date,
            row.status,
            row.matchday,
            row.home_team_id,
            row.home_team,
            row.away_team_id,
            row.away_team,
            row.home_goals,
            row.away_goals,
            row.last_updated,
            "PL",
        )
        for row in history()
    ]
    pd_prediction = predict_1x2_recency_weighted(mixed, 1, 2, AS_OF, competition_code="PD")
    pl_prediction = predict_1x2_recency_weighted(mixed, 1, 2, AS_OF, competition_code="PL")
    assert pd_prediction.training_matches == pl_prediction.training_matches == 8
    assert pd_prediction.probabilities == pytest.approx(pl_prediction.probabilities)
