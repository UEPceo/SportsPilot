from datetime import datetime, timedelta, timezone

import pytest
from sportspilot_research.match_intelligence import (
    FeatureObservation,
    SourceCapability,
    build_match_diagnostic,
)

UTC = timezone.utc
DECISION = datetime(2026, 12, 30, 18, 0, tzinfo=UTC)


def observation(
    provider: str = "provider-a",
    value: object = "confirmed",
    observed: datetime = DECISION - timedelta(minutes=10),
    published: datetime | None = None,
    received: datetime | None = None,
    event_id: str = "event-1",
) -> FeatureObservation:
    return FeatureObservation(
        event_id=event_id,
        feature_key="lineup_status",
        value=value,
        provider_id=provider,
        provider_record_id=f"{provider}-record-1",
        published_at=published or observed,
        observed_at=observed,
        received_at=received or observed,
    )


def test_diagnostic_selects_timestamped_available_feature():
    result = build_match_diagnostic(
        "event-1",
        DECISION,
        [observation()],
        {"lineup_status": timedelta(hours=1)},
    )
    assert result.eligible
    assert result.features["lineup_status"].value == "confirmed"
    assert result.features["lineup_status"].age == timedelta(minutes=10)


def test_late_published_and_future_received_information_is_excluded():
    late = observation(published=DECISION + timedelta(seconds=1))
    future_received = observation(
        provider="provider-b", received=DECISION + timedelta(seconds=1)
    )
    result = build_match_diagnostic(
        "event-1",
        DECISION,
        [late, future_received],
        {"lineup_status": timedelta(hours=1)},
    )
    assert not result.eligible
    assert result.missing_required == ("lineup_status",)


def test_stale_feature_is_missing_and_other_event_is_ignored():
    stale = observation(observed=DECISION - timedelta(hours=3))
    other_event = observation(provider="provider-b", event_id="event-2")
    result = build_match_diagnostic(
        "event-1",
        DECISION,
        [stale, other_event],
        {"lineup_status": timedelta(hours=1)},
    )
    assert result.missing_required == ("lineup_status",)


def test_conflicting_sources_are_exposed_not_silently_overwritten():
    first = observation(provider="provider-a", value="confirmed")
    second = observation(
        provider="provider-b",
        value="unconfirmed",
        observed=DECISION - timedelta(minutes=5),
    )
    result = build_match_diagnostic(
        "event-1",
        DECISION,
        [first, second],
        {"lineup_status": timedelta(hours=1)},
    )
    assert not result.eligible
    assert result.conflicts["lineup_status"] == ("provider-a", "provider-b")
    assert result.features["lineup_status"].value == "unconfirmed"


def test_source_capability_rejects_invalid_limits():
    with pytest.raises(ValueError):
        SourceCapability(
            provider_id="test",
            sports=frozenset({"football"}),
            competitions=frozenset(),
            data_types=frozenset({"lineups"}),
            update_interval=timedelta(0),
            historical_depth=None,
            rate_limit_per_minute=60,
            licensed_use="research",
        )


def test_naive_timestamps_are_rejected():
    with pytest.raises(ValueError):
        observation(observed=datetime(2026, 12, 30, 17, 50))
