from __future__ import annotations

import hashlib
import json
from collections.abc import Mapping, Sequence
from dataclasses import dataclass
from datetime import datetime, timedelta
from math import exp, isfinite
from typing import Any

from .match_intelligence import MatchDiagnostic


@dataclass(frozen=True)
class FeatureSpec:
    key: str
    max_age: timedelta
    required: bool = True
    minimum: float | None = None
    maximum: float | None = None

    def __post_init__(self) -> None:
        if not self.key.strip() or self.max_age < timedelta(0):
            raise ValueError("feature key and non-negative max_age are required")
        if self.minimum is not None and not isfinite(self.minimum):
            raise ValueError("feature minimum must be finite")
        if self.maximum is not None and not isfinite(self.maximum):
            raise ValueError("feature maximum must be finite")
        if self.minimum is not None and self.maximum is not None and self.minimum > self.maximum:
            raise ValueError("feature minimum cannot exceed maximum")


@dataclass(frozen=True)
class FeatureVector:
    event_id: str
    decision_at: datetime
    values: Mapping[str, float]
    source_records: Mapping[str, tuple[str, str, str, str, str]]
    schema_sha256: str
    snapshot_sha256: str


@dataclass(frozen=True)
class LinearProbabilityModel:
    model_id: str
    model_version: str
    sport_id: str
    market_key: str
    status: str
    trained_until: datetime
    feature_schema_sha256: str
    intercept: float
    coefficients: Mapping[str, float]

    def __post_init__(self) -> None:
        if not all(x.strip() for x in (self.model_id, self.model_version, self.sport_id, self.market_key)):
            raise ValueError("model identity and scope are required")
        if self.trained_until.tzinfo is None or self.trained_until.utcoffset() is None:
            raise ValueError("trained_until must be timezone-aware")
        if not isfinite(self.intercept) or any(not isfinite(v) for v in self.coefficients.values()):
            raise ValueError("model parameters must be finite")
        if not self.coefficients or any(not k.strip() for k in self.coefficients):
            raise ValueError("model coefficients are required")


@dataclass(frozen=True)
class GeneratedPrediction:
    event_id: str
    model_id: str
    model_version: str
    sport_id: str
    market_key: str
    decision_at: datetime
    probability: float
    feature_snapshot_sha256: str
    model_manifest_sha256: str


def _canonical_sha256(value: Any) -> str:
    payload = json.dumps(value, sort_keys=True, separators=(",", ":"), ensure_ascii=False, allow_nan=False)
    return hashlib.sha256(payload.encode("utf-8")).hexdigest()


def build_feature_vector(
    diagnostic: MatchDiagnostic, specs: Sequence[FeatureSpec]
) -> FeatureVector:
    if diagnostic.decision_at.tzinfo is None or diagnostic.decision_at.utcoffset() is None:
        raise ValueError("diagnostic decision_at must be timezone-aware")
    keys = [spec.key for spec in specs]
    if len(set(keys)) != len(keys):
        raise ValueError("feature schema contains duplicate keys")
    if diagnostic.conflicts:
        raise ValueError("conflicting source observations make the feature vector ineligible")

    values: dict[str, float] = {}
    records: dict[str, tuple[str, str]] = {}
    for spec in specs:
        selected = diagnostic.features.get(spec.key)
        if selected is None:
            if spec.required:
                raise ValueError(f"missing required feature: {spec.key}")
            continue
        if selected.age < timedelta(0) or selected.age > spec.max_age:
            raise ValueError(f"feature is stale or future-dated: {spec.key}")
        raw = selected.value
        if isinstance(raw, bool) or not isinstance(raw, (int, float)):
            raise ValueError(f"feature must be numeric: {spec.key}")
        numeric = float(raw)
        if not isfinite(numeric):
            raise ValueError(f"feature must be finite: {spec.key}")
        if spec.minimum is not None and numeric < spec.minimum:
            raise ValueError(f"feature below allowed range: {spec.key}")
        if spec.maximum is not None and numeric > spec.maximum:
            raise ValueError(f"feature above allowed range: {spec.key}")
        values[spec.key] = numeric
        records[spec.key] = (\n            selected.provider_id,\n            selected.provider_record_id,\n            selected.published_at.isoformat(),\n            selected.observed_at.isoformat(),\n            selected.received_at.isoformat(),\n        )

    schema_payload = [
        {"key": spec.key, "required": spec.required, "max_age_ms": int(spec.max_age.total_seconds() * 1000),
         "minimum": spec.minimum, "maximum": spec.maximum}
        for spec in specs
    ]
    snapshot_payload = {
        "event_id": diagnostic.event_id,
        "decision_at": diagnostic.decision_at.isoformat(),
        "values": values,
        "source_records": {key: list(value) for key, value in records.items()},
        "schema_sha256": _canonical_sha256(schema_payload),
    }
    schema_sha = snapshot_payload["schema_sha256"]
    return FeatureVector(
        event_id=diagnostic.event_id,
        decision_at=diagnostic.decision_at,
        values=values,
        source_records=records,
        schema_sha256=schema_sha,
        snapshot_sha256=_canonical_sha256(snapshot_payload),
    )


def generate_prediction(
    *,
    model: LinearProbabilityModel,
    feature_vector: FeatureVector,
    sport_id: str,
    market_key: str,
) -> GeneratedPrediction:
    if model.status != "approved":
        raise ValueError("model is not approved")
    if model.sport_id != sport_id or model.market_key != market_key:
        raise ValueError("model scope does not match requested sport and market")
    if model.trained_until >= feature_vector.decision_at:
        raise ValueError("model training cutoff must precede prediction decision time")
    if model.feature_schema_sha256 != feature_vector.schema_sha256:
        raise ValueError("feature schema does not match model manifest")
    if set(model.coefficients) != set(feature_vector.values):
        raise ValueError("model coefficients and feature vector keys differ")

    score = model.intercept + sum(
        model.coefficients[key] * feature_vector.values[key] for key in model.coefficients
    )
    # Numerically stable logistic transform.
    if score >= 0:
        probability = 1.0 / (1.0 + exp(-score))
    else:
        exp_score = exp(score)
        probability = exp_score / (1.0 + exp_score)
    manifest = {
        "model_id": model.model_id,
        "model_version": model.model_version,
        "sport_id": model.sport_id,
        "market_key": model.market_key,
        "trained_until": model.trained_until.isoformat(),
        "feature_schema_sha256": model.feature_schema_sha256,
        "intercept": model.intercept,
        "coefficients": dict(model.coefficients),
    }
    return GeneratedPrediction(
        event_id=feature_vector.event_id,
        model_id=model.model_id,
        model_version=model.model_version,
        sport_id=sport_id,
        market_key=market_key,
        decision_at=feature_vector.decision_at,
        probability=probability,
        feature_snapshot_sha256=feature_vector.snapshot_sha256,
        model_manifest_sha256=_canonical_sha256(manifest),
    )
