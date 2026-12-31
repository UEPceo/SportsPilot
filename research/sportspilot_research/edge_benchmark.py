from __future__ import annotations

from collections import defaultdict
from collections.abc import Mapping, Sequence
from dataclasses import dataclass
from datetime import datetime
from math import isfinite

import numpy as np


@dataclass(frozen=True)
class EdgeObservation1X2:
    """One genuinely out-of-sample forecast paired with a contemporaneous market."""

    event_id: str
    decision_at: datetime
    model_probabilities: tuple[float, float, float]
    market_probabilities: tuple[float, float, float]
    outcome: int
    model_trained_until: datetime
    market_observed_at: datetime
    market_source_count: int
    market_max_age_seconds: float

    def __post_init__(self) -> None:
        if not self.event_id.strip():
            raise ValueError("event_id is required")
        timestamps = (self.decision_at, self.model_trained_until, self.market_observed_at)
        if any(value.tzinfo is None or value.utcoffset() is None for value in timestamps):
            raise ValueError("all timestamps must be timezone-aware")
        if self.model_trained_until >= self.decision_at:
            raise ValueError("model training cutoff must precede decision time")
        if self.market_observed_at > self.decision_at:
            raise ValueError("market observation cannot be after decision time")
        age = (self.decision_at - self.market_observed_at).total_seconds()
        if not isfinite(self.market_max_age_seconds) or self.market_max_age_seconds <= 0:
            raise ValueError("market_max_age_seconds must be finite and positive")
        if age > self.market_max_age_seconds:
            raise ValueError("market reference is stale at decision time")
        if self.market_source_count < 2:
            raise ValueError("market reference requires at least two independent sources")
        if self.outcome not in (0, 1, 2):
            raise ValueError("1X2 outcome must be 0 (home), 1 (draw), or 2 (away)")
        for name, probabilities in (
            ("model", self.model_probabilities),
            ("market", self.market_probabilities),
        ):
            if len(probabilities) != 3 or any(
                not isfinite(value) or value <= 0 or value >= 1 for value in probabilities
            ):
                raise ValueError(f"{name} probabilities must contain three values in (0, 1)")
            if not np.isclose(sum(probabilities), 1.0, atol=1e-6):
                raise ValueError(f"{name} probabilities must sum to one")


@dataclass(frozen=True)
class MulticlassScore:
    brier: float
    log_loss: float


@dataclass(frozen=True)
class EdgeBenchmarkReport:
    sample_size: int
    event_clusters: int
    model: MulticlassScore
    market: MulticlassScore
    brier_delta_model_minus_market: float
    log_loss_delta_model_minus_market: float
    brier_delta_cluster_interval: tuple[float, float]
    log_loss_delta_cluster_interval: tuple[float, float]
    model_beats_market_brier: bool
    model_beats_market_log_loss: bool


def _score(probabilities: np.ndarray, outcomes: np.ndarray) -> MulticlassScore:
    one_hot = np.eye(3, dtype=float)[outcomes]
    clipped = np.clip(probabilities, 1e-15, 1.0)
    return MulticlassScore(
        brier=float(np.mean(np.sum((probabilities - one_hot) ** 2, axis=1))),
        log_loss=float(-np.mean(np.log(clipped[np.arange(len(outcomes)), outcomes]))),
    )


def evaluate_edge_benchmark(
    observations: Sequence[EdgeObservation1X2],
    *,
    bootstrap_iterations: int = 2_000,
    confidence: float = 0.95,
    seed: int = 29,
) -> EdgeBenchmarkReport:
    """Paired 1X2 model-vs-market benchmark with event-cluster bootstrap.

    Observations must already be generated walk-forward: this function verifies
    temporal metadata and market freshness, but cannot prove upstream feature
    construction or source independence.
    """
    if not observations:
        raise ValueError("benchmark requires observations")
    if bootstrap_iterations < 100:
        raise ValueError("bootstrap_iterations must be at least 100")
    if not isfinite(confidence) or not 0 < confidence < 1:
        raise ValueError("confidence must be between zero and one")
    ids = [row.event_id for row in observations]
    if len(ids) != len(set(ids)):
        raise ValueError("duplicate event_id would overweight an event")

    model_p = np.asarray([row.model_probabilities for row in observations], dtype=float)
    market_p = np.asarray([row.market_probabilities for row in observations], dtype=float)
    outcomes = np.asarray([row.outcome for row in observations], dtype=int)
    model = _score(model_p, outcomes)
    market = _score(market_p, outcomes)

    groups: dict[str, list[int]] = defaultdict(list)
    for index, row in enumerate(observations):
        groups[row.event_id].append(index)
    group_indices = list(groups.values())
    rng = np.random.default_rng(seed)
    brier_deltas = np.empty(bootstrap_iterations, dtype=float)
    log_deltas = np.empty(bootstrap_iterations, dtype=float)
    for iteration in range(bootstrap_iterations):
        selected = rng.integers(0, len(group_indices), size=len(group_indices))
        indices = np.asarray(
            [index for group_index in selected for index in group_indices[group_index]],
            dtype=int,
        )
        model_sample = _score(model_p[indices], outcomes[indices])
        market_sample = _score(market_p[indices], outcomes[indices])
        brier_deltas[iteration] = model_sample.brier - market_sample.brier
        log_deltas[iteration] = model_sample.log_loss - market_sample.log_loss

    alpha = 1.0 - confidence
    brier_interval = tuple(
        float(value) for value in np.quantile(brier_deltas, [alpha / 2, 1 - alpha / 2])
    )
    log_interval = tuple(
        float(value) for value in np.quantile(log_deltas, [alpha / 2, 1 - alpha / 2])
    )
    return EdgeBenchmarkReport(
        sample_size=len(observations),
        event_clusters=len(group_indices),
        model=model,
        market=market,
        brier_delta_model_minus_market=model.brier - market.brier,
        log_loss_delta_model_minus_market=model.log_loss - market.log_loss,
        brier_delta_cluster_interval=brier_interval,
        log_loss_delta_cluster_interval=log_interval,
        model_beats_market_brier=brier_interval[1] < 0,
        model_beats_market_log_loss=log_interval[1] < 0,
    )


@dataclass(frozen=True)
class SegmentBenchmark:
    dimension: str
    value: str
    sample_size: int
    minimum_sample_met: bool
    model: MulticlassScore
    market: MulticlassScore
    brier_delta_model_minus_market: float
    log_loss_delta_model_minus_market: float


def evaluate_edge_segments(
    observations: Sequence[EdgeObservation1X2],
    segment_labels: Mapping[str, Mapping[str, str]],
    *,
    minimum_segment_size: int = 30,
) -> tuple[SegmentBenchmark, ...]:
    """Score model and market within caller-supplied temporal segment labels.

    Each event must have labels such as season, matchday, competition or market
    segment. Small groups are retained and explicitly marked as underpowered;
    they are never silently dropped or treated as validated evidence.
    """
    if not observations:
        raise ValueError("segment analysis requires observations")
    if minimum_segment_size < 1:
        raise ValueError("minimum_segment_size must be positive")
    event_ids = {row.event_id for row in observations}
    if set(segment_labels) != event_ids:
        raise ValueError("segment labels must cover exactly the benchmark event IDs")

    groups: dict[tuple[str, str], list[EdgeObservation1X2]] = defaultdict(list)
    for row in observations:
        labels = segment_labels[row.event_id]
        if not labels:
            raise ValueError(f"event {row.event_id} has no segment labels")
        for dimension, value in labels.items():
            if not dimension.strip() or not value.strip():
                raise ValueError("segment dimensions and values must be non-empty")
            groups[(dimension, value)].append(row)

    reports: list[SegmentBenchmark] = []
    for (dimension, value), rows in sorted(groups.items()):
        model_p = np.asarray([row.model_probabilities for row in rows], dtype=float)
        market_p = np.asarray([row.market_probabilities for row in rows], dtype=float)
        outcomes = np.asarray([row.outcome for row in rows], dtype=int)
        model_score = _score(model_p, outcomes)
        market_score = _score(market_p, outcomes)
        reports.append(
            SegmentBenchmark(
                dimension=dimension,
                value=value,
                sample_size=len(rows),
                minimum_sample_met=len(rows) >= minimum_segment_size,
                model=model_score,
                market=market_score,
                brier_delta_model_minus_market=model_score.brier - market_score.brier,
                log_loss_delta_model_minus_market=(
                    model_score.log_loss - market_score.log_loss
                ),
            )
        )
    return tuple(reports)
