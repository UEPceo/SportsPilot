from __future__ import annotations

import numpy as np


def brier_score(probabilities: list[float], outcomes: list[int]) -> float:
    p = np.asarray(probabilities, dtype=float)
    y = np.asarray(outcomes, dtype=float)
    if p.ndim != 1 or y.ndim != 1 or len(p) == 0 or len(p) != len(y):
        raise ValueError("probabilities and outcomes must be non-empty 1D arrays of equal length")
    if not np.isfinite(p).all() or ((p < 0) | (p > 1)).any():
        raise ValueError("probabilities must be finite and in [0, 1]")
    if not np.isin(y, [0, 1]).all():
        raise ValueError("outcomes must be binary")
    return float(np.mean((p - y) ** 2))
