from __future__ import annotations

from collections.abc import Mapping, Sequence
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta
from typing import Any


@dataclass(frozen=True)
class SourceCapability:
    """Declared provider coverage and operational limits; never implies access is configured."""

    provider_id: str
    sports: frozenset[str]
    competitions: frozenset[str]
    data_types: frozenset[str]
    update_interval: timedelta | None
    historical_depth: timedelta | None
    rate_limit_per_minute: int | None
    licensed_use: str
    attribution_required: bool = False

    def __post_init__(self) -> None:
        if not self.provider_id.strip() or not self.licensed_use.strip():
            raise ValueError("provider_id and licensed_use are required")
        if self.rate_limit_per_minute is not None and self.rate_limit_per_minute <= 0:
            raise ValueError("rate_limit_per_minute must be positive")
        if self.update_interval is not None and self.update_interval <= timedelta(0):
            raise ValueError("update_interval must be positive")
        if self.historical_depth is not None and self.historical_depth < timedelta(0):
            raise ValueError("historical_depth cannot be negative")


@dataclass(frozen=True)
class FeatureObservation:
    event_id: str
    feature_key: str
    value: Any
    provider_id: str
    provider_record_id: str
    published_at: datetime
    observed_at: datetime
    received_at: datetime
    valid_until: datetime | None = None

    def __post_init__(self) -> None:
        if not all(
            item.strip()
            for item in (self.event_id, self.feature_key, self.provider_id, self.provider_record_id)
        ):
            raise ValueError("event, feature and provider identities are required")
        for timestamp in (self.published_at, self.observed_at, self.received_at):
            if timestamp.tzinfo is None or timestamp.utcoffset() is None:
                raise ValueError("timestamps must be timezone-aware")
        if self.valid_until is not None and (
            self.valid_until.tzinfo is None or self.valid_until.utcoffset() is None
        ):
            raise ValueError("valid_until must be timezone-aware")


@dataclass(frozen=True)
class SelectedFeature:
    value: Any
    provider_id: str
    provider_record_id: str
    published_at: datetime
    observed_at: datetime
    received_at: datetime
    age: timedelta
    conflicting_sources: tuple[str, ...]


@dataclass(frozen=True)
class MatchDiagnostic:
    event_id: str
    decision_at: datetime
    features: Mapping[str, SelectedFeature]
    missing_required: tuple[str, ...]
    conflicts: Mapping[str, tuple[str, ...]]

    @property
    def eligible(self) -> bool:
        return not self.missing_required and not self.conflicts


def build_match_diagnostic(
    event_id: str,
    decision_at: datetime,
    observations: Sequence[FeatureObservation],
    required_max_age: Mapping[str, timedelta],
) -> MatchDiagnostic:
    """Build an as-of diagnostic; future/late/stale records cannot enter the information set."""
    if not event_id.strip():
        raise ValueError("event_id is required")
    if decision_at.tzinfo is None or decision_at.utcoffset() is None:
        raise ValueError("decision_at must be timezone-aware")
    if any(not key.strip() or age < timedelta(0) for key, age in required_max_age.items()):
        raise ValueError("feature keys and maximum ages must be valid")

    eligible: dict[str, list[FeatureObservation]] = {}
    for item in observations:
        if item.event_id != event_id:
            continue
        if max(item.published_at, item.observed_at, item.received_at) > decision_at:
            continue
        if item.valid_until is not None and item.valid_until < decision_at:
            continue
        max_age = required_max_age.get(item.feature_key)
        if max_age is not None and decision_at - item.observed_at > max_age:
            continue
        eligible.setdefault(item.feature_key, []).append(item)

    selected: dict[str, SelectedFeature] = {}
    conflicts: dict[str, tuple[str, ...]] = {}
    for feature_key, rows in eligible.items():
        rows.sort(key=lambda row: (row.observed_at, row.published_at, row.received_at), reverse=True)
        winner = rows[0]
        distinct_values = {repr(row.value) for row in rows}
        source_ids = tuple(sorted({row.provider_id for row in rows}))
        if len(distinct_values) > 1:
            conflicts[feature_key] = source_ids
        selected[feature_key] = SelectedFeature(
            value=winner.value,
            provider_id=winner.provider_id,
            provider_record_id=winner.provider_record_id,
            published_at=winner.published_at,
            observed_at=winner.observed_at,
            received_at=winner.received_at,
            age=decision_at - winner.observed_at,
            conflicting_sources=source_ids if len(distinct_values) > 1 else (),
        )

    missing = tuple(sorted(key for key in required_max_age if key not in selected))
    return MatchDiagnostic(
        event_id=event_id,
        decision_at=decision_at.astimezone(UTC),
        features=selected,
        missing_required=missing,
        conflicts=conflicts,
    )
