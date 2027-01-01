from __future__ import annotations

from collections.abc import Sequence
from dataclasses import dataclass
from math import isfinite

import numpy as np

from .learner import ClosedPrediction, eligible_closed_predictions
from .metrics import BinaryMetrics, binary_metrics


@dataclass(frozen=True)
class QualityPolicy:
    minimum_sample_size: int = 200
    maximum_ece: float = 0.08
    minimum_yield_lower_bound: float = 0.0
    confidence: float = 0.95
    bootstrap_iterations: int = 2_000
    seed: int = 17

    def __post_init__(self) -> None:
        if self.minimum_sample_size < 2 or self.bootstrap_iterations < 100:
            raise ValueError("sample size must be >=2 and bootstrap iterations >=100")
        if not isfinite(self.confidence) or not 0 < self.confidence < 1:
            raise ValueError("confidence must be between zero and one")
        if not isfinite(self.maximum_ece) or self.maximum_ece < 0:
            raise ValueError("maximum_ece must be finite and non-negative")
        if not isfinite(self.minimum_yield_lower_bound):
            raise ValueError("minimum_yield_lower_bound must be finite")


@dataclass(frozen=True)
class QualityReport:
    sample_size: int
    metrics: BinaryMetrics
    yield_rate: float
    yield_interval: tuple[float, float]
    sufficient_sample: bool
    calibration_passed: bool
    yield_passed: bool
    passed: bool


def evaluate_quality(rows: Sequence[ClosedPrediction], policy: QualityPolicy) -> QualityReport:
    accepted = eligible_closed_predictions(rows)
    if not accepted:
        raise ValueError("quality evaluation requires reconciled closed predictions")
    probabilities = np.asarray([row.predicted_probability for row in accepted], dtype=float)
    outcomes = np.asarray([row.outcome for row in accepted], dtype=float)
    profits = np.asarray([row.net_profit for row in accepted], dtype=float)
    stakes = np.asarray([row.stake for row in accepted], dtype=float)
    metrics = binary_metrics(probabilities.tolist(), outcomes.astype(int).tolist())
    yield_rate = float(profits.sum() / stakes.sum())

    rng = np.random.default_rng(policy.seed)
    samples = rng.integers(0, len(accepted), size=(policy.bootstrap_iterations, len(accepted)))
    bootstrap_stakes = stakes[samples].sum(axis=1)
    bootstrap_yields = profits[samples].sum(axis=1) / bootstrap_stakes
    alpha = 1.0 - policy.confidence
    lower, upper = np.quantile(bootstrap_yields, [alpha / 2, 1 - alpha / 2])
    sufficient = len(accepted) >= policy.minimum_sample_size
    calibration = metrics.expected_calibration_error <= policy.maximum_ece
    yield_ok = float(lower) > policy.minimum_yield_lower_bound
    return QualityReport(
        sample_size=len(accepted),
        metrics=metrics,
        yield_rate=yield_rate,
        yield_interval=(float(lower), float(upper)),
        sufficient_sample=sufficient,
        calibration_passed=calibration,
        yield_passed=yield_ok,
        passed=sufficient and calibration and yield_ok,
    )
