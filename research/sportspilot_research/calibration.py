from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime
from math import isfinite, log
from collections.abc import Sequence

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