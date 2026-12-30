import pytest

from sportspilot_research.metrics import brier_score


def test_brier_score():
    assert brier_score([0.8, 0.2], [1, 0]) == pytest.approx(0.04)


def test_invalid_probability_rejected():
    with pytest.raises(ValueError):
        brier_score([1.2], [1])
