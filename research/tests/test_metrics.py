import pytest

from sportspilot_research.metrics import (
    brier_score,
    calibration_bins,
    expected_calibration_error,
    log_loss,
)


def test_brier_score():
    assert brier_score([0.8, 0.2], [1, 0]) == pytest.approx(0.04)


def test_log_loss_is_finite_at_probability_boundaries():
    assert log_loss([0.0, 1.0], [0, 1]) < 1e-12


def test_calibration_bins_cover_probability_one_and_empty_bins():
    bins = calibration_bins([0.0, 1.0], [0, 1], n_bins=4)
    assert sum(item.count for item in bins) == 2
    assert bins[0].count == 1
    assert bins[-1].count == 1
    assert expected_calibration_error([0.0, 1.0], [0, 1], n_bins=4) == 0.0


def test_invalid_probability_rejected():
    with pytest.raises(ValueError):
        brier_score([1.2], [1])


def test_invalid_log_loss_epsilon_rejected():
    with pytest.raises(ValueError):
        log_loss([0.5], [1], epsilon=0.5)
