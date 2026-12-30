from __future__ import annotations

from collections import defaultdict
from collections.abc import Iterable
from dataclasses import dataclass
from datetime import datetime
from math import isfinite

from .decision_review import ClosedDecisionEvidence, ReviewFinding, review_closed_decision
from .metrics import BinaryMetrics, binary_metrics


@dataclass(frozen=True)
class ClosedPrediction:
    bet_id: str
    event_id: str
    sport: str
    market: str
    model_id: str
    model_version: str
    predicted_probability: float
    outcome: int
    net_profit: float
    stake: float
    closed_at: datetime
    reconciled: bool
    evidence: ClosedDecisionEvidence

    def __post_init__(self) -> None:
        identities = (self.bet_id, self.event_id, self.sport, self.market, self.model_id, self.model_version)
        if not all(value.strip() for value in identities):
            raise ValueError("bet, event, sport, market and model identities are required")
        if not isfinite(self.predicted_probability) or not 0 <= self.predicted_probability <= 1:
            raise ValueError("predicted_probability must be finite and in [0, 1]")
        if self.outcome not in (0, 1):
            raise ValueError("outcome must be binary")
        if not isfinite(self.net_profit) or not isfinite(self.stake) or self.stake <= 0:
            raise ValueError("net_profit must be finite and stake must be finite and positive")
        if self.closed_at.tzinfo is None or self.closed_at.utcoffset() is None:
            raise ValueError("closed_at must be timezone-aware")
        if self.evidence.reconciled != self.reconciled:
            raise ValueError("reconciliation evidence must match the record state")
        if self.evidence.won != bool(self.outcome):
            raise ValueError("decision review outcome must match the settled outcome")


@dataclass(frozen=True)
class SegmentEvaluation:
    dimensions: tuple[tuple[str, str], ...]
    metrics: BinaryMetrics
    net_profit: float
    total_stake: float
    yield_rate: float
    reconciled_bets: int


@dataclass(frozen=True)
class ReviewSummary:
    reviewed: int
    eligible_for_learning: int
    excluded_unreconciled: int
    findings: tuple[tuple[ReviewFinding, int], ...]


def eligible_closed_predictions(rows: Iterable[ClosedPrediction]) -> tuple[ClosedPrediction, ...]:
    """Only reconciled, settled predictions enter learner/evaluation datasets."""
    accepted = tuple(row for row in rows if row.reconciled)
    ids = [row.bet_id for row in accepted]
    if len(ids) != len(set(ids)):
        raise ValueError("duplicate bet_id in closed prediction dataset")
    return tuple(sorted(accepted, key=lambda row: (row.closed_at, row.bet_id)))


def evaluate_segments(
    rows: Iterable[ClosedPrediction],
    dimensions: tuple[str, ...] = ("sport", "market", "model_id", "model_version"),
) -> tuple[SegmentEvaluation, ...]:
    allowed = {"sport", "market", "model_id", "model_version"}
    if not dimensions or any(key not in allowed for key in dimensions):
        raise ValueError("dimensions must use supported non-empty segment keys")
    groups: dict[tuple[str, ...], list[ClosedPrediction]] = defaultdict(list)
    for row in eligible_closed_predictions(rows):
        key = tuple(str(getattr(row, name)) for name in dimensions)
        groups[key].append(row)

    results: list[SegmentEvaluation] = []
    for key, group in sorted(groups.items()):
        stake = sum(row.stake for row in group)
        profit = sum(row.net_profit for row in group)
        results.append(
            SegmentEvaluation(
                dimensions=tuple(zip(dimensions, key, strict=True)),
                metrics=binary_metrics(
                    [row.predicted_probability for row in group],
                    [row.outcome for row in group],
                ),
                net_profit=profit,
                total_stake=stake,
                yield_rate=profit / stake,
                reconciled_bets=len(group),
            )
        )
    return tuple(results)


def review_closed_predictions(rows: Iterable[ClosedPrediction]) -> ReviewSummary:
    materialized = tuple(rows)
    counts: dict[ReviewFinding, int] = defaultdict(int)
    for row in materialized:
        for finding in review_closed_decision(row.evidence):
            counts[finding] += 1
    return ReviewSummary(
        reviewed=len(materialized),
        eligible_for_learning=sum(row.reconciled for row in materialized),
        excluded_unreconciled=sum(not row.reconciled for row in materialized),
        findings=tuple(sorted(counts.items(), key=lambda item: item[0].value)),
    )
