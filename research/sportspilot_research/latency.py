from __future__ import annotations

from dataclasses import dataclass
from collections.abc import Sequence
from math import isfinite

import numpy as np


@dataclass(frozen=True)
class LatencyProfile:
    sample_size: int
    p50_ms: float
    p95_ms: float
    p99_ms: float
    max_ms: float
    stale_quote_rate: float
    over_budget_rate: float


def summarize_latency(
    quote_to_preflight_ms: Sequence[int], quote_age_ms: Sequence[int],
    *, quote_age_budget_ms: int, latency_budget_ms: int,
) -> LatencyProfile:
    latency = np.asarray(quote_to_preflight_ms, dtype=float)
    age = np.asarray(quote_age_ms, dtype=float)
    if latency.ndim != 1 or age.ndim != 1 or latency.size == 0 or latency.size != age.size:
        raise ValueError("latency and quote-age arrays must have equal non-zero lengths")
    if not np.isfinite(latency).all() or not np.isfinite(age).all() or np.any(latency < 0) or np.any(age < 0):
        raise ValueError("latency and quote ages must be finite and non-negative")
    if quote_age_budget_ms < 0 or latency_budget_ms < 0:
        raise ValueError("latency budgets must be non-negative")
    return LatencyProfile(
        sample_size=int(latency.size), p50_ms=float(np.quantile(latency, 0.50)),
        p95_ms=float(np.quantile(latency, 0.95)), p99_ms=float(np.quantile(latency, 0.99)),
        max_ms=float(latency.max()), stale_quote_rate=float(np.mean(age > quote_age_budget_ms)),
        over_budget_rate=float(np.mean(latency > latency_budget_ms)),
    )