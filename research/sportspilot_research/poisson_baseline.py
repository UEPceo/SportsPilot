from __future__ import annotations

from collections import defaultdict
from collections.abc import Sequence
from dataclasses import dataclass
from datetime import UTC, datetime
from math import exp

from .competitions import get_free_competition
from .football_data import MatchResult


@dataclass(frozen=True)
class TeamVenueRates:
    team_id: int
    home_matches: int
    home_goals_for: int
    home_goals_against: int
    away_matches: int
    away_goals_for: int
    away_goals_against: int


@dataclass(frozen=True)
class BaselinePrediction1X2:
    home_team_id: int
    away_team_id: int
    decision_at: datetime
    home_probability: float
    draw_probability: float
    away_probability: float
    expected_home_goals: float
    expected_away_goals: float
    home_history_matches: int
    away_history_matches: int
    training_matches: int
    prior_strength_matches: float
    competition_code: str
    model_id: str

    @property
    def probabilities(self) -> tuple[float, float, float]:
        return self.home_probability, self.draw_probability, self.away_probability


def _poisson_pmf(rate: float, maximum_goals: int) -> tuple[float, ...]:
    values = [exp(-rate)]
    for goals in range(1, maximum_goals + 1):
        values.append(values[-1] * rate / goals)
    return tuple(values)


def derive_venue_rates(
    matches: Sequence[MatchResult],
    as_of: datetime,
    *,
    competition_code: str = "PD",
) -> tuple[TeamVenueRates, ...]:
    """Build venue-specific team rates using completed matches strictly before as_of."""
    if as_of.tzinfo is None or as_of.utcoffset() is None:
        raise ValueError("as_of must be timezone-aware")
    if not competition_code.isalnum() or not 2 <= len(competition_code) <= 5:
        raise ValueError("competition_code must be a 2-5 character alphanumeric code")
    competition_code = get_free_competition(competition_code).code
    totals: dict[int, list[int]] = defaultdict(lambda: [0, 0, 0, 0, 0, 0])
    for match in matches:
        if match.competition_code != competition_code:
            continue
        if not match.finished or match.utc_date >= as_of:
            continue
        if None in (match.home_team_id, match.away_team_id, match.home_goals, match.away_goals):
            continue
        home_id = match.home_team_id
        away_id = match.away_team_id
        home_goals = match.home_goals
        away_goals = match.away_goals
        assert home_id is not None and away_id is not None
        assert home_goals is not None and away_goals is not None
        home = totals[home_id]
        home[0] += 1
        home[1] += home_goals
        home[2] += away_goals
        away = totals[away_id]
        away[3] += 1
        away[4] += away_goals
        away[5] += home_goals
    return tuple(
        TeamVenueRates(team_id=team_id, home_matches=row[0], home_goals_for=row[1],
                       home_goals_against=row[2], away_matches=row[3],
                       away_goals_for=row[4], away_goals_against=row[5])
        for team_id, row in sorted(totals.items())
    )


def predict_1x2_poisson_baseline(
    matches: Sequence[MatchResult],
    home_team_id: int,
    away_team_id: int,
    decision_at: datetime,
    *,
    prior_strength_matches: float = 5.0,
    maximum_goals: int = 15,
    competition_code: str = "PD",
) -> BaselinePrediction1X2:
    """Estimate 1X2 with venue rates shrunk to league scoring priors.

    This is an interpretable research baseline, not a production-approved model.
    Only completed matches with kickoff strictly before decision_at are used.
    """
    if decision_at.tzinfo is None or decision_at.utcoffset() is None:
        raise ValueError("decision_at must be timezone-aware")
    if not competition_code.isalnum() or not 2 <= len(competition_code) <= 5:
        raise ValueError("competition_code must be a 2-5 character alphanumeric code")
    competition_code = get_free_competition(competition_code).code
    if home_team_id == away_team_id:
        raise ValueError("home and away team must differ")
    if prior_strength_matches <= 0:
        raise ValueError("prior_strength_matches must be positive")
    if maximum_goals < 5 or maximum_goals > 20:
        raise ValueError("maximum_goals must be between 5 and 20")

    history = [
        match for match in matches
        if match.competition_code == competition_code
        and match.finished and match.utc_date < decision_at
        and match.home_team_id is not None and match.away_team_id is not None
        and match.home_goals is not None and match.away_goals is not None
    ]
    if not history:
        raise ValueError("no completed pre-decision matches available")

    league_home_goals = sum(match.home_goals for match in history) / len(history)
    league_away_goals = sum(match.away_goals for match in history) / len(history)
    if league_home_goals <= 0 or league_away_goals <= 0:
        raise ValueError("league scoring priors must be positive")

    rates = {row.team_id: row for row in derive_venue_rates(history, decision_at, competition_code=competition_code)}
    home = rates.get(home_team_id)
    away = rates.get(away_team_id)
    if home is None or away is None or home.home_matches == 0 or away.away_matches == 0:
        raise ValueError("insufficient venue-specific history for both teams")

    def shrink(goals: int, count: int, prior: float) -> float:
        return (goals + prior_strength_matches * prior) / (count + prior_strength_matches)

    home_attack = shrink(home.home_goals_for, home.home_matches, league_home_goals) / league_home_goals
    away_defence = shrink(away.away_goals_against, away.away_matches, league_home_goals) / league_home_goals
    away_attack = shrink(away.away_goals_for, away.away_matches, league_away_goals) / league_away_goals
    home_defence = shrink(home.home_goals_against, home.home_matches, league_away_goals) / league_away_goals

    expected_home = league_home_goals * home_attack * away_defence
    expected_away = league_away_goals * away_attack * home_defence
    home_pmf = _poisson_pmf(expected_home, maximum_goals)
    away_pmf = _poisson_pmf(expected_away, maximum_goals)

    home_win = draw = away_win = 0.0
    for home_goals, p_home in enumerate(home_pmf):
        for away_goals, p_away in enumerate(away_pmf):
            probability = p_home * p_away
            if home_goals > away_goals:
                home_win += probability
            elif home_goals == away_goals:
                draw += probability
            else:
                away_win += probability
    total = home_win + draw + away_win
    if not 0.999999 <= total <= 1.000001:
        raise ValueError("goal-grid probability mass is incomplete; increase maximum_goals")
    return BaselinePrediction1X2(
        home_team_id=home_team_id, away_team_id=away_team_id,
        decision_at=decision_at.astimezone(UTC),
        home_probability=home_win / total, draw_probability=draw / total,
        away_probability=away_win / total, expected_home_goals=expected_home,
        expected_away_goals=expected_away, home_history_matches=home.home_matches,
        away_history_matches=away.away_matches, training_matches=len(history),
        prior_strength_matches=prior_strength_matches,
        competition_code=competition_code,
        model_id=f"poisson_venue_baseline_v1:{competition_code}",
    )
