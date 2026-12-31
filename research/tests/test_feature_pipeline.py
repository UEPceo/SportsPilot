from datetime import UTC, datetime, timedelta

import pytest

from sportspilot_research.feature_pipeline import (
    FeatureSpec,
    LinearProbabilityModel,
    build_feature_vector,
    generate_prediction,
)
from sportspilot_research.match_intelligence import (
    FeatureObservation,
    build_match_diagnostic,
)


def _diagnostic(*, value: float = 0.7, decision_at: datetime | None = None):
    now = decision_at or datetime(2026, 12, 31, 12, tzinfo=UTC)
    row = FeatureObservation(
        event_id="event-1",
        feature_key="home_form",
        value=value,
        provider_id="provider-a",
        provider_record_id="record-1",
        published_at=now - timedelta(minutes=2),
        observed_at=now - timedelta(minutes=1),
        received_at=now - timedelta(seconds=30),
    )
    return build_match_diagnostic(
        "event-1", now, [row], {"home_form": timedelta(hours=1)}
    )


def _model(vector, **overrides):
    values = {
        "model_id": "model-football-1",
        "model_version": "1.0.0",
        "sport_id": "football",
        "market_key": "match_winner",
        "status": "approved",
        "trained_until": vector.decision_at - timedelta(days=1),
        "feature_schema_sha256": vector.schema_sha256,
        "intercept": -0.2,
        "coefficients": {"home_form": 1.1},
    }
    values.update(overrides)
    return LinearProbabilityModel(**values)


def test_builds_deterministic_feature_snapshot_and_prediction():
    diagnostic = _diagnostic()
    specs = [FeatureSpec("home_form", timedelta(hours=1), minimum=0, maximum=1)]
    first = build_feature_vector(diagnostic, specs)
    second = build_feature_vector(diagnostic, specs)
    assert first.snapshot_sha256 == second.snapshot_sha256
    assert first.schema_sha256 == second.schema_sha256
    prediction = generate_prediction(
        model=_model(first),
        feature_vector=first,
        sport_id="football",
        market_key="match_winner",
    )
    assert 0 < prediction.probability < 1
    assert prediction.feature_snapshot_sha256 == first.snapshot_sha256
    assert len(prediction.model_manifest_sha256) == 64


def test_rejects_missing_conflicting_or_non_numeric_features():
    with pytest.raises(ValueError, match="missing required"):
        build_feature_vector(
            build_match_diagnostic("event-1", datetime(2026, 12, 31, 12, tzinfo=UTC), [], {}),
            [FeatureSpec("home_form", timedelta(hours=1))],
        )
    with pytest.raises(ValueError, match="numeric"):
        build_feature_vector(
            _diagnostic(value=True),
            [FeatureSpec("home_form", timedelta(hours=1))],
        )


def test_rejects_unapproved_model_scope_and_training_cutoff_leakage():
    vector = build_feature_vector(
        _diagnostic(), [FeatureSpec("home_form", timedelta(hours=1))]
    )
    base = _model(vector)
    with pytest.raises(ValueError, match="not approved"):
        generate_prediction(
            model=_model(vector, status="candidate"),
            feature_vector=vector,
            sport_id="football",
            market_key="match_winner",
        )
    with pytest.raises(ValueError, match="scope"):
        generate_prediction(
            model=base,
            feature_vector=vector,
            sport_id="basketball",
            market_key="match_winner",
        )
    with pytest.raises(ValueError, match="training cutoff"):
        generate_prediction(
            model=_model(vector, trained_until=vector.decision_at),
            feature_vector=vector,
            sport_id="football",
            market_key="match_winner",
        )
