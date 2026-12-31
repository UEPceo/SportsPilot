import pytest

from sportspilot_research.decision_review import (
    ClosedDecisionEvidence,
    ReviewFinding,
    review_closed_decision,
)


def evidence(**overrides: object) -> ClosedDecisionEvidence:
    values: dict[str, object] = {
        "won": False,
        "quote_age_ms_at_decision": 1_000,
        "max_quote_age_ms": 5_000,
        "required_costs_complete": True,
        "closing_price_worse_for_selection": False,
        "critical_information_missing_at_decision": False,
        "conflicting_sources": False,
        "feature_timestamp_after_decision": False,
        "reconciled": True,
        "risk_policy_breached": False,
    }
    values.update(overrides)
    return ClosedDecisionEvidence(**values)  # type: ignore[arg-type]


def test_loss_without_process_error_is_outcome_variance():
    assert review_closed_decision(evidence()) == (ReviewFinding.OUTCOME_VARIANCE,)


def test_winning_bet_can_still_contain_a_process_error():
    findings = review_closed_decision(
        evidence(won=True, required_costs_complete=False, feature_timestamp_after_decision=True)
    )
    assert findings == (ReviewFinding.COST_OMISSION, ReviewFinding.TEMPORAL_LEAKAGE)


def test_multiple_independent_findings_are_preserved():
    findings = review_closed_decision(
        evidence(
            quote_age_ms_at_decision=10_000,
            max_quote_age_ms=5_000,
            conflicting_sources=True,
            reconciled=False,
            risk_policy_breached=True,
        )
    )
    assert findings == (
        ReviewFinding.STALE_QUOTE,
        ReviewFinding.DATA_CONFLICT,
        ReviewFinding.RECONCILIATION_FAILURE,
        ReviewFinding.RISK_POLICY_BREACH,
    )


def test_quote_age_validation():
    with pytest.raises(ValueError):
        evidence(quote_age_ms_at_decision=-1)
