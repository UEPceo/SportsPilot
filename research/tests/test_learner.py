from datetime import UTC, datetime

import pytest

from sportspilot_research.decision_review import ClosedDecisionEvidence, ReviewFinding
from sportspilot_research.learner import (
    ClosedPrediction,
    eligible_closed_predictions,
    evaluate_segments,
    review_closed_predictions,
)


def row(
    bet_id: str = "bet-1",
    sport: str = "football",
    market: str = "1x2",
    model: str = "baseline",
    version: str = "v1",
    reconciled: bool = True,
    profit: float = 1.0,
    outcome: int = 1,
) -> ClosedPrediction:
    evidence = ClosedDecisionEvidence(
        won=bool(outcome),
        quote_age_ms_at_decision=100,
        max_quote_age_ms=1000,
        required_costs_complete=True,
        closing_price_worse_for_selection=False,
        critical_information_missing_at_decision=False,
        conflicting_sources=False,
        feature_timestamp_after_decision=False,
        reconciled=reconciled,
        risk_policy_breached=False,
    )
    return ClosedPrediction(
        bet_id, f"event-{bet_id}", sport, market, model, version,
        0.7, outcome, profit, 10.0, datetime(2026, 12, 30, tzinfo=UTC),
        reconciled, evidence,
    )


def test_learner_only_accepts_reconciled_closed_predictions():
    accepted = eligible_closed_predictions([row(), row("bet-2", reconciled=False)])
    assert [item.bet_id for item in accepted] == ["bet-1"]


def test_segments_are_separated_by_model_version_and_market():
    results = evaluate_segments([row(), row("bet-2", market="totals", version="v2")])
    assert len(results) == 2
    assert results[0].reconciled_bets == 1
    assert results[0].yield_rate == pytest.approx(0.1)


def test_duplicate_bet_ids_are_rejected():
    with pytest.raises(ValueError):
        eligible_closed_predictions([row(), row()])


def test_review_surfaces_unreconciled_and_process_findings():
    result = review_closed_predictions([row(), row("bet-2", reconciled=False)])
    assert result.reviewed == 2
    assert result.eligible_for_learning == 1
    assert result.excluded_unreconciled == 1
    assert (ReviewFinding.RECONCILIATION_FAILURE, 1) in result.findings
