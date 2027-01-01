from datetime import UTC, datetime, timedelta

import pytest

from sportspilot_research.challenger_evaluation import (
    compare_poisson_challengers,
    compare_poisson_challengers_retrospective,
)
from sportspilot_research.football_data import MatchResult


def season_matches(count: int = 420) -> list[MatchResult]:
    start = datetime(2024, 8, 1, 15, tzinfo=UTC)
    rows = []
    for index in range(count):
        kickoff = start + timedelta(days=2 * index)
        home, away = (1, 2) if index % 2 == 0 else (2, 1)
        home_goals, away_goals = (
            (2, 0) if index % 3 == 0 else (1, 1) if index % 3 == 1 else (0, 1)
        )
        rows.append(
            MatchResult(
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
            )
        )
    return rows


def test_challenger_comparison_uses_identical_chronological_holdout():
    report = compare_poisson_challengers(
        season_matches(),
        minimum_holdout_sample=50,
        holdout_fraction=0.3,
        bootstrap_iterations=300,
        seed=7,
    )
    assert report.competition_code == "PD"
    assert report.baseline_model_id.endswith(":PD")
    assert report.challenger_model_id.endswith(":PD")
    assert report.holdout_sample_size >= 50
    assert report.total_common_predictions >= report.holdout_sample_size
    assert report.baseline.sample_size == report.challenger.sample_size
    assert report.baseline.multiclass_brier >= 0.0
    assert report.challenger.log_loss > 0.0
    assert report.brier_delta.lower_95 <= report.brier_delta.upper_95
    assert report.log_loss_delta.lower_95 <= report.log_loss_delta.upper_95
    assert report.accuracy_delta.lower_95 <= report.accuracy_delta.upper_95
    assert report.validation_status == (
        "chronological_probability_holdout_only_not_market_edge_or_profit"
    )


def test_challenger_comparison_fails_closed_on_small_holdout():
    with pytest.raises(ValueError, match="insufficient common holdout"):
        compare_poisson_challengers(
            season_matches(30),
            minimum_holdout_sample=50,
            bootstrap_iterations=200,
        )


def test_challenger_comparison_excludes_results_without_availability_time():
    rows = season_matches()
    first = rows[0]
    rows[0] = MatchResult(
        match_id=first.match_id,
        utc_date=first.utc_date,
        status=first.status,
        matchday=first.matchday,
        home_team_id=first.home_team_id,
        home_team=first.home_team,
        away_team_id=first.away_team_id,
        away_team=first.away_team,
        home_goals=first.home_goals,
        away_goals=first.away_goals,
        last_updated=None,
    )
    report = compare_poisson_challengers(
        rows, minimum_holdout_sample=50, bootstrap_iterations=200
    )
    assert report.excluded_missing_availability >= 1



def test_retrospective_comparison_labels_assumed_embargo_and_never_claims_point_in_time():
    report = compare_poisson_challengers_retrospective(
        season_matches(),
        availability_embargo_hours=48,
        minimum_holdout_sample=50,
        holdout_fraction=0.3,
        bootstrap_iterations=300,
        seed=11,
    )
    assert report.availability_embargo_hours == 48
    assert report.availability_policy == "assumed_result_available_at_match_kickoff_plus_embargo"
    assert report.comparison.holdout_sample_size >= 50
    assert report.comparison.validation_status == (
        "retrospective_embargo_proxy_probability_diagnostic_not_point_in_time"
    )
    assert "not strict point-in-time" in report.caveat


def test_retrospective_comparison_rejects_unreasonably_short_embargo():
    with pytest.raises(ValueError, match="at least 24 hours"):
        compare_poisson_challengers_retrospective(
            season_matches(), availability_embargo_hours=12, bootstrap_iterations=200
        )


def test_challenger_evaluation_never_mixes_competition_histories():
    rows = season_matches()
    foreign = [
        MatchResult(
            match_id=row.match_id + 10_000,
            utc_date=row.utc_date,
            status=row.status,
            matchday=row.matchday,
            home_team_id=row.home_team_id,
            home_team=row.home_team,
            away_team_id=row.away_team_id,
            away_team=row.away_team,
            home_goals=row.home_goals,
            away_goals=row.away_goals,
            last_updated=row.last_updated,
            competition_code="PL",
        )
        for row in rows
    ]
    report_pd = compare_poisson_challengers(
        rows + foreign, competition_code="PD", minimum_holdout_sample=50, bootstrap_iterations=200
    )
    report_pl = compare_poisson_challengers(
        rows + foreign, competition_code="PL", minimum_holdout_sample=50, bootstrap_iterations=200
    )
    assert report_pd.competition_code == "PD"
    assert report_pl.competition_code == "PL"
    assert report_pd.total_common_predictions == report_pl.total_common_predictions
    assert report_pl.challenger_model_id.endswith(":PL")


def test_challenger_rejects_unknown_competition_code():
    with pytest.raises(ValueError, match="competition_code"):
        compare_poisson_challengers(
            season_matches(), competition_code="../PL", bootstrap_iterations=200
        )
