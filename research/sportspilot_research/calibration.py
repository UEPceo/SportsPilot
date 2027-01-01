from __future__ import annotations

from collections.abc import Sequence
from dataclasses import dataclass
from datetime import datetime
from math import isfinite, log

import numpy as np
from sklearn.linear_model import LogisticRegression


@dataclass(frozen=True)
class PlattCalibrator:
    intercept: float
    slope: float
    trained_until: datetime
    sample_size: int

    def predict(self, probability: float, decision_at: datetime) -> float:
        if decision_at.tzinfo is None or decision_at.utcoffset() is None:
            raise ValueError("decision_at must be timezone-aware")
        if decision_at <= self.trained_until:
            raise ValueError("prediction time must be after calibration cutoff")
        if not isfinite(probability) or not 0 < probability < 1:
            raise ValueError("probability must be finite and strictly between zero and one")
        logit = log(probability / (1.0 - probability))
        score = self.intercept + self.slope * logit
        if score >= 0:
            return 1.0 / (1.0 + np.exp(-score))
        exp_score = np.exp(score)
        return float(exp_score / (1.0 + exp_score))


def fit_platt_calibrator(
    probabilities: Sequence[float], outcomes: Sequence[int], timestamps: Sequence[datetime],
    *, trained_until: datetime, minimum_sample_size: int = 200, regularization_c: float = 1.0,
) -> PlattCalibrator:
    if trained_until.tzinfo is None or trained_until.utcoffset() is None:
        raise ValueError("trained_until must be timezone-aware")
    p = np.asarray(probabilities, dtype=float)
    y = np.asarray(outcomes, dtype=int)
    if p.ndim != 1 or y.ndim != 1 or len(p) != len(y) or len(p) != len(timestamps):
        raise ValueError("probabilities, outcomes and timestamps must have equal lengths")
    if len(p) < minimum_sample_size or minimum_sample_size < 20:
        raise ValueError("insufficient calibration sample")
    if not np.isfinite(p).all() or np.any((p <= 0) | (p >= 1)):
        raise ValueError("probabilities must be finite and strictly between zero and one")
    if not np.isin(y, [0, 1]).all() or len(np.unique(y)) != 2:
        raise ValueError("calibration outcomes must contain both binary classes")
    if not isfinite(regularization_c) or regularization_c <= 0:
        raise ValueError("regularization_c must be finite and positive")
    if any(t.tzinfo is None or t.utcoffset() is None for t in timestamps):
        raise ValueError("calibration timestamps must be timezone-aware")
    if any(t > trained_until for t in timestamps):
        raise ValueError("calibration sample contains observations after cutoff")
    logits = np.log(p / (1.0 - p)).reshape(-1, 1)
    model = LogisticRegression(C=regularization_c, solver="lbfgs", max_iter=2_000)
    model.fit(logits, y)
    return PlattCalibrator(
        intercept=float(model.intercept_[0]), slope=float(model.coef_[0, 0]),
        trained_until=trained_until, sample_size=len(p),
    )


@dataclass(frozen=True)
class MulticlassTemperatureCalibrator:
    """Single-parameter probability calibration for mutually exclusive outcomes."""

    temperature: float
    trained_until: datetime
    sample_size: int

    def predict(self, probabilities: Sequence[float], decision_at: datetime) -> tuple[float, ...]:
        if decision_at.tzinfo is None or decision_at.utcoffset() is None:
            raise ValueError("decision_at must be timezone-aware")
        if decision_at <= self.trained_until:
            raise ValueError("prediction time must be after calibration cutoff")
        p = np.asarray(probabilities, dtype=float)
        if p.ndim != 1 or len(p) < 2:
            raise ValueError("probabilities must contain at least two outcomes")
        if not np.isfinite(p).all() or np.any((p <= 0) | (p > 1)):
            raise ValueError("probabilities must be finite and in (0, 1]")
        if not np.isclose(float(p.sum()), 1.0, atol=1e-6):
            raise ValueError("multiclass probabilities must sum to one")
        logits = np.log(p) / self.temperature
        logits -= np.max(logits)
        calibrated = np.exp(logits)
        calibrated /= calibrated.sum()
        return tuple(float(value) for value in calibrated)


def fit_multiclass_temperature_calibrator(
    probabilities: Sequence[Sequence[float]],
    outcomes: Sequence[int],
    timestamps: Sequence[datetime],
    *,
    trained_until: datetime,
    minimum_sample_size: int = 300,
) -> MulticlassTemperatureCalibrator:
    """Fit temperature on chronological, pre-cutoff multiclass observations.

    The scalar temperature preserves class ordering and renormalizes every
    prediction vector, so a calibrated 1X2 triplet still sums to exactly one.
    """
    if trained_until.tzinfo is None or trained_until.utcoffset() is None:
        raise ValueError("trained_until must be timezone-aware")
    p = np.asarray(probabilities, dtype=float)
    y = np.asarray(outcomes, dtype=int)
    if p.ndim != 2 or p.shape[1] < 2 or y.ndim != 1:
        raise ValueError("probabilities must be a matrix and outcomes a vector")
    if len(p) != len(y) or len(p) != len(timestamps):
        raise ValueError("probabilities, outcomes and timestamps must have equal lengths")
    if minimum_sample_size < 50 or len(p) < minimum_sample_size:
        raise ValueError("insufficient multiclass calibration sample")
    if not np.isfinite(p).all() or np.any((p <= 0) | (p > 1)):
        raise ValueError("probabilities must be finite and in (0, 1]")
    if not np.allclose(p.sum(axis=1), 1.0, atol=1e-6):
        raise ValueError("each multiclass probability row must sum to one")
    class_count = p.shape[1]
    if np.any((y < 0) | (y >= class_count)) or len(np.unique(y)) != class_count:
        raise ValueError("calibration outcomes must contain every valid class")
    if any(t.tzinfo is None or t.utcoffset() is None for t in timestamps):
        raise ValueError("calibration timestamps must be timezone-aware")
    if any(t > trained_until for t in timestamps):
        raise ValueError("calibration sample contains observations after cutoff")

    log_p = np.log(p)
    rows = np.arange(len(y))

    def negative_log_likelihood(log_temperature: float) -> float:
        scaled = log_p / np.exp(log_temperature)
        maximum = np.max(scaled, axis=1)
        log_normalizer = maximum + np.log(np.exp(scaled - maximum[:, None]).sum(axis=1))
        return float(np.mean(log_normalizer - scaled[rows, y]))

    # Golden-section search in log-temperature space; deterministic and bounded.
    left, right = np.log(0.05), np.log(20.0)
    ratio = (np.sqrt(5.0) - 1.0) / 2.0
    x1 = right - ratio * (right - left)
    x2 = left + ratio * (right - left)
    f1, f2 = negative_log_likelihood(x1), negative_log_likelihood(x2)
    for _ in range(96):
        if f1 <= f2:
            right, x2, f2 = x2, x1, f1
            x1 = right - ratio * (right - left)
            f1 = negative_log_likelihood(x1)
        else:
            left, x1, f1 = x1, x2, f2
            x2 = left + ratio * (right - left)
            f2 = negative_log_likelihood(x2)
    temperature = float(np.exp((left + right) / 2.0))
    return MulticlassTemperatureCalibrator(
        temperature=temperature,
        trained_until=trained_until,
        sample_size=len(p),
    )
