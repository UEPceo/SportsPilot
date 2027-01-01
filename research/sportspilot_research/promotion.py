from __future__ import annotations

from dataclasses import dataclass
from math import isfinite

import numpy as np

from .metrics import binary_metrics


@dataclass(frozen=True)
class ModelEvaluation:
    event_ids: tuple[str, ...]
    probabilities: tuple[float, ...]
    outcomes: tuple[int, ...]
    net_profits: tuple[float, ...]
    stakes: tuple[float, ...]

    def __post_init__(self) -> None:
        lengths = {len(self.event_ids), len(self.probabilities), len(self.outcomes), len(self.net_profits), len(self.stakes)}
        if len(lengths) != 1 or not self.event_ids:
            raise ValueError("model evaluation arrays must have equal non-zero lengths")
        if len(set(self.event_ids)) != len(self.event_ids) or any(not item.strip() for item in self.event_ids):
            raise ValueError("event_ids must be unique and non-empty")
        if any(outcome not in (0, 1) for outcome in self.outcomes):
            raise ValueError("outcomes must be binary")
        if any(not isfinite(value) or not 0 <= value <= 1 for value in self.probabilities):
            raise ValueError("probabilities must be finite and in [0, 1]")
        if any(not isfinite(value) for value in self.net_profits):
            raise ValueError("net profits must be finite")
        if any(not isfinite(value) or value <= 0 for value in self.stakes):
            raise ValueError("stakes must be finite and positive")


@dataclass(frozen=True)
class PromotionPolicy:
    minimum_sample_size: int = 300
    minimum_brier_improvement: float = 0.002
    minimum_log_loss_improvement: float = 0.002
    maximum_yield_regression: float = 0.01
    confidence: float = 0.95
    bootstrap_iterations: int = 2_000
    seed: int = 23

    def __post_init__(self) -> None:
        thresholds = (
            self.minimum_brier_improvement,
            self.minimum_log_loss_improvement,
            self.maximum_yield_regression,
        )
        if self.minimum_sample_size < 2 or self.bootstrap_iterations < 100:
            raise ValueError("sample size must be >=2 and bootstrap iterations >=100")
        if not isfinite(self.confidence) or not 0 < self.confidence < 1:
            raise ValueError("confidence must be between zero and one")
        if any(not isfinite(value) or value < 0 for value in thresholds):
            raise ValueError("promotion thresholds must be finite and non-negative")


@dataclass(frozen=True)
class PromotionReport:
    sample_size: int
    brier_improvement: float
    log_loss_improvement: float
    yield_improvement: float
    yield_improvement_interval: tuple[float, float]
    same_outcomes: bool
    sufficient_sample: bool
    passed: bool
    reasons: tuple[str, ...]


def compare_models(
    incumbent: ModelEvaluation, challenger: ModelEvaluation, policy: PromotionPolicy
) -> PromotionReport:
    if set(incumbent.event_ids) != set(challenger.event_ids):
        raise ValueError("incumbent and challenger must use the same OOS event cohort")
    incumbent_by_id = {event: index for index, event in enumerate(incumbent.event_ids)}
    challenger_by_id = {event: index for index, event in enumerate(challenger.event_ids)}
    ordered = sorted(incumbent.event_ids)
    i_idx = np.asarray([incumbent_by_id[event] for event in ordered])
    c_idx = np.asarray([challenger_by_id[event] for event in ordered])
    i_y = np.asarray(incumbent.outcomes)[i_idx]
    c_y = np.asarray(challenger.outcomes)[c_idx]
    same_outcomes = bool(np.array_equal(i_y, c_y))
    if not same_outcomes:
        raise ValueError("model outcomes must be identical for paired OOS comparison")

    i_p = np.asarray(incumbent.probabilities, dtype=float)[i_idx]
    c_p = np.asarray(challenger.probabilities, dtype=float)[c_idx]
    i_profit = np.asarray(incumbent.net_profits, dtype=float)[i_idx]
    c_profit = np.asarray(challenger.net_profits, dtype=float)[c_idx]
    i_stake = np.asarray(incumbent.stakes, dtype=float)[i_idx]
    c_stake = np.asarray(challenger.stakes, dtype=float)[c_idx]
    y = i_y.astype(int)
    i_metrics = binary_metrics(i_p.tolist(), y.tolist())
    c_metrics = binary_metrics(c_p.tolist(), y.tolist())
    brier_gain = i_metrics.brier - c_metrics.brier
    log_loss_gain = i_metrics.log_loss - c_metrics.log_loss
    yield_gain = float(c_profit.sum() / c_stake.sum() - i_profit.sum() / i_stake.sum())

    rng = np.random.default_rng(policy.seed)
    sample = rng.integers(0, len(ordered), size=(policy.bootstrap_iterations, len(ordered)))
    i_yield = i_profit[sample].sum(axis=1) / i_stake[sample].sum(axis=1)
    c_yield = c_profit[sample].sum(axis=1) / c_stake[sample].sum(axis=1)
    differences = c_yield - i_yield
    alpha = 1 - policy.confidence
    interval = tuple(float(v) for v in np.quantile(differences, [alpha / 2, 1 - alpha / 2]))

    reasons: list[str] = []
    sufficient = len(ordered) >= policy.minimum_sample_size
    if not sufficient:
        reasons.append("insufficient_oos_sample")
    if brier_gain < policy.minimum_brier_improvement:
        reasons.append("brier_improvement_below_threshold")
    if log_loss_gain < policy.minimum_log_loss_improvement:
        reasons.append("log_loss_improvement_below_threshold")
    if interval[0] < -policy.maximum_yield_regression:
        reasons.append("yield_regression_not_bounded")
    return PromotionReport(
        sample_size=len(ordered),
        brier_improvement=brier_gain,
        log_loss_improvement=log_loss_gain,
        yield_improvement=yield_gain,
        yield_improvement_interval=interval,
        same_outcomes=same_outcomes,
        sufficient_sample=sufficient,
        passed=not reasons,
        reasons=tuple(reasons),
    )
