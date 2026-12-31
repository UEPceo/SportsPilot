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