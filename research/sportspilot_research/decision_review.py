from __future__ import annotations

from dataclasses import dataclass
from enum import StrEnum


class ReviewFinding(StrEnum):
    OUTCOME_VARIANCE = "outcome_variance"
    STALE_QUOTE = "stale_quote"
    COST_OMISSION = "cost_omission"
    PRICE_DETERIORATION = "price_deterioration"
    INFORMATION_GAP = "information_gap"
    DATA_CONFLICT = "data_conflict"
    TEMPORAL_LEAKAGE = "temporal_leakage"
    RECONCILIATION_FAILURE = "reconciliation_failure"
    RISK_POLICY_BREACH = "risk_policy_breach"


@dataclass(frozen=True)
class ClosedDecisionEvidence:
    """Post-settlement review flags backed by the immutable decision-time record."""

    won: bool
    quote_age_ms_at_decision: int
    max_quote_age_ms: int
    required_costs_complete: bool
    closing_price_worse_for_selection: bool
    critical_information_missing_at_decision: bool
    conflicting_sources: bool
    feature_timestamp_after_decision: bool
    reconciled: bool
    risk_policy_breached: bool

    def __post_init__(self) -> None:
        if self.quote_age_ms_at_decision < 0 or self.max_quote_age_ms < 0:
            raise ValueError("quote ages cannot be negative")


def review_closed_decision(evidence: ClosedDecisionEvidence) -> tuple[ReviewFinding, ...]:
    """Return evidence-backed findings; a loss alone is never labelled a bad decision."""
    findings: list[ReviewFinding] = []
    if evidence.quote_age_ms_at_decision > evidence.max_quote_age_ms:
        findings.append(ReviewFinding.STALE_QUOTE)
    if not evidence.required_costs_complete:
        findings.append(ReviewFinding.COST_OMISSION)
    if evidence.closing_price_worse_for_selection:
        findings.append(ReviewFinding.PRICE_DETERIORATION)
    if evidence.critical_information_missing_at_decision:
        findings.append(ReviewFinding.INFORMATION_GAP)
    if evidence.conflicting_sources:
        findings.append(ReviewFinding.DATA_CONFLICT)
    if evidence.feature_timestamp_after_decision:
        findings.append(ReviewFinding.TEMPORAL_LEAKAGE)
    if not evidence.reconciled:
        findings.append(ReviewFinding.RECONCILIATION_FAILURE)
    if evidence.risk_policy_breached:
        findings.append(ReviewFinding.RISK_POLICY_BREACH)
    if not evidence.won and not findings:
        findings.append(ReviewFinding.OUTCOME_VARIANCE)
    return tuple(findings)
