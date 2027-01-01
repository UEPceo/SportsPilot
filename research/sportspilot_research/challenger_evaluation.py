from __future__ import annotations

from collections.abc import Sequence
from dataclasses import asdict, dataclass, replace
from datetime import UTC, datetime, timedelta
from typing import Any

import numpy as np

from .competitions import get_free_competition
from .football_data import MatchResult
from .poisson_baseline import predict_1x2_poisson_baseline
from .recency_weighted_poisson import predict_1x2_recency_weighted


@dataclass(frozen=True)
class ModelMetrics:
    sample_size: int
    multiclass_brier: float
    log_loss: float
    accuracy: float
    top_label_ece: float


@dataclass(frozen=True)
class PairedDelta:
    challenger_minus_baseline_mean: float
    lower_95: float
    upper_95: float
    bootstrap_iterations: int


@dataclass(frozen=True)
class ChallengerComparison:
    competition_code: str
    baseline_model_id: str
    challenger_model_id: str
    total_common_predictions: int
    holdout_sample_size: int
    holdout_start: datetime
    baseline: ModelMetrics
    challenger: ModelMetrics
    brier_delta: PairedDelta
    log_loss_delta: PairedDelta
    accuracy_delta: PairedDelta
    excluded_missing_availability: int
    excluded_insufficient_history: int
    validation_status: str


def _metrics(probabilities: np.ndarray, outcomes: np.ndarray, bins: int = 10) -> ModelMetrics:
    if probabilities.ndim != 2 or probabilities.shape[1] != 3:
        raise ValueError("probabilities must be an N x 3 matrix")
    if len(probabilities) != len(outcomes) or len(outcomes) == 0:
        raise ValueError("metrics require non-empty aligned data")
    if not np.isfinite(probabilities).all() or not np.allclose(
        probabilities.sum(axis=1), 1.0, atol=1e-6
    ):
        raise ValueError("probabilities must be finite and normalized")
    one_hot = np.eye(3)[outcomes]
    confidence = probabilities.max(axis=1)
    correct = (probabilities.argmax(axis=1) == outcomes).astype(float)
    edges = np.linspace(0.0, 1.0, bins + 1)
    ece = 0.0
    for index in range(bins):
        mask = (confidence >= edges[index]) & (
            confidence <= edges[index + 1]
            if index == bins - 1
            else confidence < edges[index + 1]
        )
        if mask.any():
            ece += float(mask.mean()) * abs(float(confidence[mask].mean() - correct[mask].mean()))
    return ModelMetrics(
        sample_size=len(outcomes),
        multiclass_brier=float(np.mean(np.sum((probabilities - one_hot) ** 2, axis=1))),
        log_loss=float(
            -np.mean(np.log(np.clip(probabilities[np.arange(len(outcomes)), outcomes], 1e-15, 1.0)))
        ),
        accuracy=float(np.mean(probabilities.argmax(axis=1) == outcomes)),
        top_label_ece=ece,
    )


def _paired_delta(
    baseline_losses: np.ndarray,
    challenger_losses: np.ndarray,
    *,
    bootstrap_iterations: int,
    seed: int,
) -> PairedDelta:
    if baseline_losses.shape != challenger_losses.shape or baseline_losses.ndim != 1:
        raise ValueError("paired losses must be aligned vectors")
    if len(baseline_losses) == 0 or bootstrap_iterations < 200:
        raise ValueError("paired bootstrap requires data and at least 200 iterations")
    differences = challenger_losses - baseline_losses
    rng = np.random.default_rng(seed)
    sampled = rng.integers(0, len(differences), size=(bootstrap_iterations, len(differences)))
    means = differences[sampled].mean(axis=1)
    lower, upper = np.quantile(means, [0.025, 0.975])
    return PairedDelta(
        challenger_minus_baseline_mean=float(differences.mean()),
        lower_95=float(lower),
        upper_95=float(upper),
        bootstrap_iterations=bootstrap_iterations,
    )


def compare_poisson_challengers(
    matches: Sequence[MatchResult],
    *,
    minimum_holdout_sample: int = 100,
    holdout_fraction: float = 0.3,
    half_life_days: float = 120.0,
    prior_strength_matches: float = 5.0,
    maximum_history_days: int = 365,
    bootstrap_iterations: int = 2_000,
    seed: int = 23,
    competition_code: str = "PD",
) -> ChallengerComparison:
    """Compare baseline and recency challenger on an identical chronological holdout.

    Each forecast uses only completed matches whose provider lastUpdated timestamp
    is no later than the target kickoff. Hyperparameters must be fixed before
    evaluating the holdout; this function does not tune or approve either model.
    """
    if not competition_code.isalnum() or not 2 <= len(competition_code) <= 5:
        raise ValueError("competition_code must be a 2-5 character alphanumeric code")
    competition_code = get_free_competition(competition_code).code
    if minimum_holdout_sample < 30:
        raise ValueError("minimum_holdout_sample must be at least 30")
    if not 0.1 <= holdout_fraction <= 0.5:
        raise ValueError("holdout_fraction must be between 0.1 and 0.5")
    if bootstrap_iterations < 200:
        raise ValueError("bootstrap_iterations must be at least 200")

    ordered = sorted(matches, key=lambda row: (row.utc_date, row.match_id))
    common: list[tuple[datetime, tuple[float, float, float], tuple[float, float, float], int]] = []
    missing = 0
    insufficient = 0
    for target in ordered:
        if target.competition_code != competition_code:
            continue
        if not target.finished:
            continue
        if target.home_team_id is None or target.away_team_id is None:
            continue
        if target.last_updated is None or target.last_updated <= target.utc_date:
            missing += 1
            continue
        history = [
            row for row in ordered
            if row.match_id != target.match_id
            and row.competition_code == competition_code
            and row.finished
            and row.utc_date < target.utc_date
            and row.last_updated is not None
            and row.last_updated <= target.utc_date
        ]
        try:
            baseline = predict_1x2_poisson_baseline(
                history, target.home_team_id, target.away_team_id, target.utc_date,
                competition_code=competition_code,
            )
            challenger = predict_1x2_recency_weighted(
                history,
                target.home_team_id,
                target.away_team_id,
                target.utc_date,
                half_life_days=half_life_days,
                prior_strength_matches=prior_strength_matches,
                maximum_history_days=maximum_history_days,
                competition_code=competition_code,
            )
        except ValueError:
            insufficient += 1
            continue
        outcome = (
            0 if target.home_goals > target.away_goals
            else 1 if target.home_goals == target.away_goals
            else 2
        )
        common.append((
            target.utc_date.astimezone(UTC),
            baseline.probabilities,
            challenger.probabilities,
            outcome,
        ))

    holdout_size = int(len(common) * holdout_fraction)
    if holdout_size < minimum_holdout_sample:
        raise ValueError(
            f"insufficient common holdout predictions: {holdout_size} "
            f"< required {minimum_holdout_sample}"
        )
    holdout = common[-holdout_size:]
    baseline_p = np.asarray([row[1] for row in holdout], dtype=float)
    challenger_p = np.asarray([row[2] for row in holdout], dtype=float)
    outcomes = np.asarray([row[3] for row in holdout], dtype=int)
    one_hot = np.eye(3)[outcomes]
    baseline_brier = np.sum((baseline_p - one_hot) ** 2, axis=1)
    challenger_brier = np.sum((challenger_p - one_hot) ** 2, axis=1)
    baseline_log = -np.log(np.clip(baseline_p[np.arange(len(outcomes)), outcomes], 1e-15, 1.0))
    challenger_log = -np.log(
        np.clip(challenger_p[np.arange(len(outcomes)), outcomes], 1e-15, 1.0)
    )
    baseline_accuracy = (baseline_p.argmax(axis=1) == outcomes).astype(float)
    challenger_accuracy = (challenger_p.argmax(axis=1) == outcomes).astype(float)

    return ChallengerComparison(
        competition_code=competition_code,
        baseline_model_id=f"poisson_venue_baseline_v1:{competition_code}",
        challenger_model_id=f"poisson_venue_recency_challenger_v1:{competition_code}",
        total_common_predictions=len(common),
        holdout_sample_size=holdout_size,
        holdout_start=holdout[0][0],
        baseline=_metrics(baseline_p, outcomes),
        challenger=_metrics(challenger_p, outcomes),
        brier_delta=_paired_delta(
            baseline_brier, challenger_brier, bootstrap_iterations=bootstrap_iterations, seed=seed
        ),
        log_loss_delta=_paired_delta(
            baseline_log, challenger_log, bootstrap_iterations=bootstrap_iterations, seed=seed + 1
        ),
        accuracy_delta=_paired_delta(
            baseline_accuracy, challenger_accuracy,
            bootstrap_iterations=bootstrap_iterations, seed=seed + 2
        ),
        excluded_missing_availability=missing,
        excluded_insufficient_history=insufficient,
        validation_status="chronological_probability_holdout_only_not_market_edge_or_profit",
    )



@dataclass(frozen=True)
class RetrospectiveComparison:
    comparison: ChallengerComparison
    availability_embargo_hours: int
    availability_policy: str
    caveat: str


def compare_poisson_challengers_retrospective(
    matches: Sequence[MatchResult],
    *,
    availability_embargo_hours: int = 48,
    minimum_holdout_sample: int = 100,
    holdout_fraction: float = 0.3,
    half_life_days: float = 120.0,
    prior_strength_matches: float = 5.0,
    maximum_history_days: int = 365,
    bootstrap_iterations: int = 2_000,
    seed: int = 23,
    competition_code: str = "PD",
) -> RetrospectiveComparison:
    """Run a retrospective diagnostic with an explicitly assumed result embargo.

    The archive has no result-publication timestamps. Each historical result is
    therefore treated as unavailable until kickoff + embargo. This is a
    conservative timing proxy, not evidence of actual provider availability.
    It must never be labelled strict point-in-time or used to approve a model.
    """
    if isinstance(availability_embargo_hours, bool) or availability_embargo_hours < 24:
        raise ValueError("retrospective availability embargo must be at least 24 hours")
    if availability_embargo_hours > 168:
        raise ValueError("retrospective availability embargo must not exceed 168 hours")
    assumed = [
        replace(match, last_updated=match.utc_date + timedelta(hours=availability_embargo_hours))
        for match in matches
    ]
    report = compare_poisson_challengers(
        assumed,
        minimum_holdout_sample=minimum_holdout_sample,
        holdout_fraction=holdout_fraction,
        half_life_days=half_life_days,
        prior_strength_matches=prior_strength_matches,
        maximum_history_days=maximum_history_days,
        bootstrap_iterations=bootstrap_iterations,
        seed=seed,
        competition_code=competition_code,
    )
    report = replace(
        report,
        validation_status="retrospective_embargo_proxy_probability_diagnostic_not_point_in_time",
    )
    return RetrospectiveComparison(
        comparison=report,
        availability_embargo_hours=availability_embargo_hours,
        availability_policy="assumed_result_available_at_match_kickoff_plus_embargo",
        caveat=(
            "OpenFootball does not provide result-publication timestamps. "
            "The embargo is an explicit assumption, not observed availability; "
            "this diagnostic is not strict point-in-time validation, market edge, "
            "CLV, profitability evidence, or model approval."
        ),
    )


def comparison_to_dict(report: ChallengerComparison | RetrospectiveComparison) -> dict[str, Any]:
    if isinstance(report, RetrospectiveComparison):
        payload = asdict(report)
        payload["comparison"]["holdout_start"] = report.comparison.holdout_start.isoformat()
        return payload
    payload = asdict(report)
    payload["holdout_start"] = report.holdout_start.isoformat()
    return payload
