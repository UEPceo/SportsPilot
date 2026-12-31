from datetime import UTC, datetime, timedelta

import pytest

from sportspilot_research.market_edge_collector import (
    EventIdentity,
    Observation,
    closing_line_value,
    evaluate_signal,
    fair_probabilities,
    match_events_exact,
    net_ev,
)


def test_no_vig_uses_unadjusted_three_way_prices():
    probabilities = fair_probabilities({"home": 2.0, "draw": 3.5, "away": 4.0})
    assert sum(probabilities.values()) == pytest.approx(1.0)
    assert probabilities["home"] == pytest.approx(0.4827586207)


def test_ev_applies_commission_only_to_profit_component():
    assert net_ev(0.5, 2.2, 0.05) == pytest.approx(0.07)


def test_event_matching_is_exact_and_ambiguous_is_manual():
    now = datetime(2026, 12, 31, 15, tzinfo=UTC)
    a = EventIdentity("bwin", "1", "La Liga", "Atlético Madrid", "Real Madrid", now)
    b = EventIdentity("odds", "2", "La Liga", "Atletico Madrid", "Real Madrid", now)
    assert match_events_exact(a, b).status == "matched"
    c = EventIdentity("odds", "3", "La Liga", "Madrid FC", "Real Madrid", now)
    assert match_events_exact(a, c).status == "manual_review"


def _observation(source, selection, odds, now, volume=500.0):
    return Observation(
        source=source,
        provider_event_id="event-1",
        canonical_event_id="canonical-1",
        selection=selection,
        decimal_odds=odds,
        received_at=now,
        provider_timestamp=now,
        market_status="open",
        delayed=False,
        raw_response=b'{"fixture":"event-1"}',
        available_volume=volume,
        commence_at=now + timedelta(hours=2),
    )


def test_signal_rejected_when_liquidity_is_unknown():
    now = datetime(2026, 12, 31, 15, tzinfo=UTC)
    bwin = _observation("bwin", "home", 2.2, now, volume=None)
    reference = {
        "home": _observation("pinnacle_reference", "home", 2.0, now),
        "draw": _observation("pinnacle_reference", "draw", 3.5, now),
        "away": _observation("pinnacle_reference", "away", 4.0, now),
    }
    assert evaluate_signal(
        canonical_event_id="canonical-1", selection="home", bwin=bwin, reference=reference,
        commission=0.0, min_ev=0.02, min_liquidity=100, now=now,
        max_age=timedelta(seconds=120), max_skew=timedelta(seconds=30),
    ) is None


def test_signal_rejected_if_reference_is_delayed_or_unaligned():
    now = datetime(2026, 12, 31, 15, tzinfo=UTC)
    bwin = _observation("bwin", "home", 2.2, now)
    reference = {
        "home": _observation("pinnacle_reference", "home", 2.0, now),
        "draw": _observation("pinnacle_reference", "draw", 3.5, now),
        "away": _observation("pinnacle_reference", "away", 4.0, now),
    }
    reference["home"] = Observation(**{**reference["home"].__dict__, "delayed": True})
    assert evaluate_signal(
        canonical_event_id="canonical-1", selection="home", bwin=bwin, reference=reference,
        commission=0.0, min_ev=0.02, min_liquidity=100, now=now,
        max_age=timedelta(seconds=120), max_skew=timedelta(seconds=30),
    ) is None


def test_clv_is_vs_fair_closing_price():
    assert closing_line_value(2.2, 0.5) == pytest.approx(0.1)
