from __future__ import annotations

from collections.abc import Sequence
from dataclasses import dataclass

import numpy as np


@dataclass(frozen=True)
class CalibrationBin:
    lower: float
    upper: float
    count: int
    mean_probability: float | None
    observed_rate: float | None


@dataclass(frozen=True)
class BinaryMetrics:
    sample_size: int
    brier: float
    log_loss: float
    expected_calibration_error: float


def _validated_arrays(
    probabilities: Sequence[float], outcomes: Sequence[int]
) -> tuple[np.ndarray, np.ndarray]:
    p = np.asarray(probabilities, dtype=float)
    y = np.asarray(outcomes, dtype=float)
    if p.ndim != 1 or y.ndim != 1 or len(p) == 0 or len(p) != len(y):
        raise ValueError("probabilities and outcomes must be non-empty 1D arrays of equal length")
    if not np.isfinite(p).all() or ((p < 0) | (p > 1)).any():
        raise ValueError("probabilities must be finite and in [0, 1]")
    if not np.isin(y, [0, 1]).all():
        raise ValueError("outcomes must be binary")
    return p, y


def brier_score(probabilities: Sequence[float], outcomes: Sequence[int]) -> float:
    p, y = _validated_arrays(probabilities, outcomes)
    return float(np.mean((p - y) ** 2))


def log_loss(probabilities: Sequence[float], outcomes: Sequence[int], epsilon: float = 1e-15) -> float:
    if not 0 < epsilon < 0.5:
        raise ValueError("epsilon must be between zero and one half")
    p, y = _validated_arrays(probabilities, outcomes)
    clipped = np.clip(p, epsilon, 1.0 - epsilon)
    return float(-np.mean(y * np.log(clipped) + (1.0 - y) * np.log1p(-clipped)))


def calibration_bins(
    probabilities: Sequence[float], outcomes: Sequence[int], n_bins: int = 10
) -> tuple[CalibrationBin, ...]:
    if n_bins < 2:
        raise ValueError("n_bins must be at least two")
    p, y = _validated_arrays(probabilities, outcomes)
    edges = np.linspace(0.0, 1.0, n_bins + 1)
    result: list[CalibrationBin] = []
    for index in range(n_bins):
        mask = (p >= edges[index]) & (
            (p <= edges[index + 1]) if index == n_bins - 1 else (p < edges[index + 1])
        )
        count = int(mask.sum())
        result.append(
            CalibrationBin(
                lower=float(edges[index]),
                upper=float(edges[index + 1]),
                count=count,
                mean_probability=float(p[mask].mean()) if count else None,
                observed_rate=float(y[mask].mean()) if count else None,
            )
        )
    return tuple(result)


def expected_calibration_error(
    probabilities: Sequence[float], outcomes: Sequence[int], n_bins: int = 10
) -> float:
    bins = calibration_bins(probabilities, outcomes, n_bins)
    total = sum(item.count for item in bins)
    return float(
        sum(
            item.count / total * abs(item.mean_probability - item.observed_rate)
            for item in bins
            if item.count and item.mean_probability is not None and item.observed_rate is not None
        )
    )


def binary_metrics(
    probabilities: Sequence[float], outcomes: Sequence[int], n_bins: int = 10
) -> BinaryMetrics:
    p, y = _validated_arrays(probabilities, outcomes)
    return BinaryMetrics(
        sample_size=len(p),
        brier=brier_score(p, y),
        log_loss=log_loss(p, y),
        expected_calibration_error=expected_calibration_error(p, y, n_bins),
    )
