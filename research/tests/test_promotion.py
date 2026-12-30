import pytest

from sportspilot_research.promotion import ModelEvaluation, PromotionPolicy, compare_models


def evaluation(probability: float, profit: float = 1.0) -> ModelEvaluation:
    return ModelEvaluation(
        event_ids=tuple(f"event-{index}" for index in range(40)),
        probabilities=tuple(probability if index % 2 == 0 else 1 - probability for index in range(40)),
        outcomes=tuple(int(index % 2 == 0) for index in range(40)),
        net_profits=(profit,) * 40,
        stakes=(10.0,) * 40,
    )


def test_promotion_requires_minimum_sample_even_if_metrics_improve():
    report = compare_models(
        evaluation(0.6), evaluation(0.9),
        PromotionPolicy(minimum_sample_size=100, bootstrap_iterations=200),
    )
    assert not report.passed
    assert "insufficient_oos_sample" in report.reasons


def test_promotion_accepts_strictly_better_paired_oos_model():
    report = compare_models(
        evaluation(0.6), evaluation(0.9),
        PromotionPolicy(
            minimum_sample_size=30, minimum_brier_improvement=0.01,
            minimum_log_loss_improvement=0.01, bootstrap_iterations=200,
        ),
    )
    assert report.passed


def test_promotion_rejects_different_event_cohorts():
    incumbent = evaluation(0.6)
    challenger = evaluation(0.9)
    challenger = ModelEvaluation(
        ("different",) + challenger.event_ids[1:], challenger.probabilities,
        challenger.outcomes, challenger.net_profits, challenger.stakes,
    )
    with pytest.raises(ValueError):
        compare_models(incumbent, challenger, PromotionPolicy(bootstrap_iterations=200))
