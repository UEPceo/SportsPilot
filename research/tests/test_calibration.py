from datetime import UTC, datetime, timedelta

import pytest

from sportspilot_research.calibration import fit_platt_calibrator


def test_platt_calibrator_is_temporal_and_reproducible():
    cutoff = datetime(2026, 12, 1, tzinfo=UTC)
    p = [0.2 + 0.6 * (index % 10) / 10 for index in range(200)]
    y = [int(value > 0.48) for value in p]
    times = [cutoff - timedelta(days=1)] * len(p)
    model = fit_platt_calibrator(p, y, times, trained_until=cutoff)
    value = model.predict(0.6, cutoff + timedelta(seconds=1))
    assert 0 < value < 1
    with pytest.raises(ValueError, match="after calibration cutoff"):
        model.predict(0.6, cutoff)


def test_platt_rejects_future_calibration_observation():
    cutoff = datetime(2026, 12, 1, tzinfo=UTC)
    p = [0.2, 0.8] * 100
    y = [0, 1] * 100
    times = [cutoff] * 199 + [cutoff + timedelta(seconds=1)]
    with pytest.raises(ValueError, match="after cutoff"):
        fit_platt_calibrator(p, y, times, trained_until=cutoff)


def test_multiclass_temperature_calibration_preserves_simplex_and_improves_nll():
    import numpy as np

    from sportspilot_research.calibration import fit_multiclass_temperature_calibrator

    cutoff = datetime(2026, 12, 1, tzinfo=UTC)
    base = np.asarray([[0.70, 0.20, 0.10], [0.20, 0.65, 0.15], [0.15, 0.25, 0.60]])
    overconfident = np.power(base, 2.0)
    overconfident /= overconfident.sum(axis=1, keepdims=True)
    rows = np.repeat(overconfident, 300, axis=0)
    outcomes = np.concatenate([
        np.repeat([0, 1, 2], [210, 60, 30]),
        np.repeat([0, 1, 2], [60, 195, 45]),
        np.repeat([0, 1, 2], [45, 75, 180]),
    ])
    timestamps = [cutoff - timedelta(days=1)] * len(rows)
    calibrator = fit_multiclass_temperature_calibrator(rows, outcomes, timestamps, trained_until=cutoff)
    calibrated = calibrator.predict(rows[0], cutoff + timedelta(seconds=1))
    assert calibrator.temperature > 1.0
    assert sum(calibrated) == pytest.approx(1.0, abs=1e-12)
    assert all(0.0 < value < 1.0 for value in calibrated)


def test_multiclass_calibrator_rejects_future_data_and_non_normalized_rows():
    from sportspilot_research.calibration import fit_multiclass_temperature_calibrator

    cutoff = datetime(2026, 12, 1, tzinfo=UTC)
    rows = [[0.6, 0.3, 0.1]] * 300
    outcomes = [0, 1, 2] * 100
    times = [cutoff] * 299 + [cutoff + timedelta(seconds=1)]
    with pytest.raises(ValueError, match="after cutoff"):
        fit_multiclass_temperature_calibrator(rows, outcomes, times, trained_until=cutoff)
    with pytest.raises(ValueError, match="sum to one"):
        fit_multiclass_temperature_calibrator(
            [[0.6, 0.3, 0.2]] * 300, outcomes, [cutoff] * 300, trained_until=cutoff
        )
