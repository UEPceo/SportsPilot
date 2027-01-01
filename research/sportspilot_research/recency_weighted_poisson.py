from __future__ import annotations

from collections import defaultdict
from collections.abc import Sequence
from dataclasses import dataclass
from datetime import UTC, datetime
from math import exp, isfinite, log

from .competitions import get_free_competition
from .football_data import MatchResult


@dataclass(frozen=True)
class RecencyWeightedPrediction1X2:
    home_team_id: int
    away_team_id: int
    decision_at: datetime
    home_probability: float
    draw_probability: float
    away_probability: float
    expected_home_goals: float
    expected_away_goals: float
    training_matches: int
    home_venue_matches: int
    away_venue_matches: int
    home_effective_sample_size: float
    away_effective_sample_size: float
    half_life_days: float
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
    total = sum(values)
    if not 0.999 <= total <= 1.000001:
        raise ValueError("goal-grid probability mass is incomplete; increase maximum_goals")
    return tuple(value / total for value in values)


def _effective_sample_size(weights: Sequence[float]) -> float:
    total = sum(weights)
    squares = sum(weight * weight for weight in weights)
    return total * total / squares if squares > 0.0 else 0.0


def predict_1x2_recency_weighted(
    matches: Sequence[MatchResult],
    home_team_id: int,
    away_team_id: int,
    decision_at: datetime,
    *,
    half_life_days: float = 120.0,
    prior_strength_matches: float = 5.0,
    maximum_history_days: int = 365,
    maximum_goals: int = 15,
    competition_code: str = "PD",
) -> RecencyWeightedPrediction1X2:
    """Research challenger with exponential time decay and venue-specific shrinkage.

    All weights are computed from kickoff strictly before decision_at. The half-life,
    history horizon and prior strength are hyperparameters that must be selected only
    inside chronological training folds; this function does not approve or promote it.
    """
    if decision_at.tzinfo is None or decision_at.utcoffset() is None:
        raise ValueError("decision_at must be timezone-aware")
    if home_team_id == away_team_id:
        raise ValueError("home and away team must differ")
    if not competition_code.isalnum() or not 2 <= len(competition_code) <= 5:
        raise ValueError("competition_code must be a 2-5 character alphanumeric code")
    competition_code = get_free_competition(competition_code).code
    if not isfinite(half_life_days) or half_life_days <= 0.0:
        raise ValueError("half_life_days must be positive")
    if not isfinite(prior_strength_matches) or prior_strength_matches <= 0.0:
        raise ValueError("prior_strength_matches must be positive")
    if maximum_history_days <= 0:
        raise ValueError("maximum_history_days must be positive")
    if maximum_goals < 5 or maximum_goals > 20:
        raise ValueError("maximum_goals must be between 5 and 20")

    cutoff = decision_at.astimezone(UTC)
    history: list[tuple[MatchResult, float]] = []
    for match in matches:
        if match.competition_code != competition_code:
            continue
        if not match.finished or match.utc_date >= cutoff:
            continue
        if None in (match.home_team_id, match.away_team_id, match.home_goals, match.away_goals):
            continue
        age_days = (cutoff - match.utc_date).total_seconds() / 86_400.0
        if age_days < 0.0 or age_days > maximum_history_days:
            continue
        weight = exp(-log(2.0) * age_days / half_life_days)
        if weight > 0.0:
            history.append((match, weight))
    if not history:
        raise ValueError("no completed pre-decision matches available")

    league_weight = sum(weight for _, weight in history)
    league_home = sum(match.home_goals * weight for match, weight in history) / league_weight
    league_away = sum(match.away_goals * weight for match, weight in history) / league_weight
    if league_home <= 0.0 or league_away <= 0.0:
        raise ValueError("league scoring priors must be positive")

    # [sum weights, weighted goals for, weighted goals against, sum squared weights]
    venue: dict[int, dict[str, list[float]]] = defaultdict(
        lambda: {"home": [0.0, 0.0, 0.0, 0.0], "away": [0.0, 0.0, 0.0, 0.0]}
    )
    for match, weight in history:
        home_id = match.home_team_id
        away_id = match.away_team_id
        home_goals = match.home_goals
        away_goals = match.away_goals
        assert home_id is not None and away_id is not None
        assert home_goals is not None and away_goals is not None
        home = venue[home_id]["home"]
        home[0] += weight
        home[1] += weight * home_goals
        home[2] += weight * away_goals
        home[3] += weight * weight
        away = venue[away_id]["away"]
        away[0] += weight
        away[1] += weight * away_goals
        away[2] += weight * home_goals
        away[3] += weight * weight

    home = venue.get(home_team_id, {}).get("home")
    away = venue.get(away_team_id, {}).get("away")
    if home is None or away is None or home[0] <= 0.0 or away[0] <= 0.0:
        raise ValueError("insufficient venue-specific history for both teams")

    def shrink(weighted_goals: float, weight_sum: float, prior: float) -> float:
        return (weighted_goals + prior_strength_matches * prior) / (
            weight_sum + prior_strength_matches
        )

    home_attack = shrink(home[1], home[0], league_home) / league_home
    away_defence = shrink(away[2], away[0], league_home) / league_home
    away_attack = shrink(away[1], away[0], league_away) / league_away
    home_defence = shrink(home[2], home[0], league_away) / league_away
    expected_home = league_home * home_attack * away_defence
    expected_away = league_away * away_attack * home_defence
    if not (0.0 < expected_home <= 10.0 and 0.0 < expected_away <= 10.0):
        raise ValueError("invalid expected goal rate")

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
        raise ValueError("1X2 probability mass is not normalized")

    return RecencyWeightedPrediction1X2(
        home_team_id=home_team_id,
        away_team_id=away_team_id,
        decision_at=cutoff,
        home_probability=home_win / total,
        draw_probability=draw / total,
        away_probability=away_win / total,
        expected_home_goals=expected_home,
        expected_away_goals=expected_away,
        training_matches=len(history),
        home_venue_matches=sum(match.home_team_id == home_team_id for match, _ in history),
        away_venue_matches=sum(match.away_team_id == away_team_id for match, _ in history),
        home_effective_sample_size=home[0] * home[0] / home[3],
        away_effective_sample_size=away[0] * away[0] / away[3],
        half_life_days=half_life_days,
        prior_strength_matches=prior_strength_matches,
        competition_code=competition_code,
        model_id=f"poisson_venue_recency_challenger_v1:{competition_code}",
    )
