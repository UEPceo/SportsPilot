from datetime import UTC, datetime

from sportspilot_research.decision_review import ClosedDecisionEvidence
from sportspilot_research.learner import ClosedPrediction
from sportspilot_research.quality import QualityPolicy, evaluate_quality


def make_rows(n: int = 40) -> list[ClosedPrediction]:
    rows = []
    for index in range(n):
        outcome = int(index % 2 == 0)
        evidence = ClosedDecisionEvidence(
            won=bool(outcome), quote_age_ms_at_decision=10, max_quote_age_ms=100,
            required_costs_complete=True, closing_price_worse_for_selection=False,
            critical_information_missing_at_decision=False, conflicting_sources=False,
            feature_timestamp_after_decision=False, reconciled=True, risk_policy_breached=False,
        )
        rows.append(ClosedPrediction(
            f"bet-{index}", f"event-{index}", "football", "1x2", "model", "v1",
            0.95 if outcome else 0.05, outcome, 1.0 if outcome else -0.5, 10.0,
            datetime(2026, 12, 30, tzinfo=UTC), True, evidence,
        ))
    return rows


def test_quality_report_is_reproducible_and_requires_minimum_sample():
    rows = make_rows()
    policy = QualityPolicy(minimum_sample_size=50, bootstrap_iterations=200, seed=3)
    first = evaluate_quality(rows, policy)
    second = evaluate_quality(rows, policy)
    assert first == second
    assert not first.sufficient_sample
    assert not first.passed


def test_quality_report_computes_positive_yield_interval():
    report = evaluate_quality(
        make_rows(), QualityPolicy(minimum_sample_size=20, bootstrap_iterations=200)
    )
    assert report.yield_rate > 0
    assert report.yield_interval[0] > 0
    assert report.passed
