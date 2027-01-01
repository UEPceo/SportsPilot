from __future__ import annotations

from collections.abc import Sequence
from dataclasses import dataclass
from math import isfinite

import numpy as np


@dataclass(frozen=True)
class SurvivalReport:
    paths: int
    steps: int
    edge_scale: float
    stake_fraction: float
    median_terminal_bankroll: float
    fifth_percentile_terminal_bankroll: float
    probability_of_ruin: float
    median_max_drawdown: float
    ninety_fifth_percentile_max_drawdown: float


def simulate_survival(
    net_returns_per_unit: Sequence[float], *, initial_bankroll: float = 1_000.0,
    stake_fraction: float = 0.10, paths: int = 10_000, steps: int = 500,
    ruin_fraction: float = 0.25, edge_scale: float = 0.5, seed: int = 41,
) -> SurvivalReport:
    """Bootstrap net per-unit outcomes; edge_scale=0.5 halves estimated mean edge.

    The transformation preserves observed dispersion while shifting the sample
    mean halfway toward zero. It is a stress scenario, not a forecast.
    """
    returns = np.asarray(net_returns_per_unit, dtype=float)
    if returns.ndim != 1 or returns.size < 2 or not np.isfinite(returns).all():
        raise ValueError("at least two finite net returns are required")
    if not isfinite(initial_bankroll) or initial_bankroll <= 0:
        raise ValueError("initial_bankroll must be finite and positive")
    if not isfinite(stake_fraction) or not 0 < stake_fraction <= 0.25:
        raise ValueError("stake_fraction must be in (0, 0.25]")
    if not isfinite(ruin_fraction) or not 0 < ruin_fraction < 1:
        raise ValueError("ruin_fraction must be in (0, 1)")
    if not isfinite(edge_scale) or not 0 <= edge_scale <= 1:
        raise ValueError("edge_scale must be in [0, 1]")
    if paths < 100 or steps < 1:
        raise ValueError("paths must be >=100 and steps must be positive")
    mean = float(returns.mean())
    stressed = returns - mean * (1.0 - edge_scale)
    if np.any(1.0 + stake_fraction * stressed <= 0):
        raise ValueError("stake fraction permits a non-positive bankroll multiplier")
    rng = np.random.default_rng(seed)
    indices = rng.integers(0, stressed.size, size=(paths, steps))
    sampled = stressed[indices]
    multipliers = 1.0 + stake_fraction * sampled
    bankroll = initial_bankroll * np.cumprod(multipliers, axis=1)
    peaks = np.maximum.accumulate(np.column_stack((np.full(paths, initial_bankroll), bankroll)), axis=1)
    drawdowns = 1.0 - bankroll / peaks[:, 1:]
    max_drawdowns = drawdowns.max(axis=1)
    terminal = bankroll[:, -1]
    return SurvivalReport(
        paths=paths, steps=steps, edge_scale=edge_scale, stake_fraction=stake_fraction,
        median_terminal_bankroll=float(np.median(terminal)),
        fifth_percentile_terminal_bankroll=float(np.quantile(terminal, 0.05)),
        probability_of_ruin=float(np.mean(terminal <= initial_bankroll * ruin_fraction)),
        median_max_drawdown=float(np.median(max_drawdowns)),
        ninety_fifth_percentile_max_drawdown=float(np.quantile(max_drawdowns, 0.95)),
    )