from datetime import UTC, datetime, timedelta

import pytest

from sportspilot_research.market_edge_collector import (
    EventIdentity,
    Observation,
    OddsApiClient,
    SQLiteObservationStore,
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



class _FakeResponse:
    def __init__(self, payload, headers, status=200):
        import json
        self._raw = json.dumps(payload).encode()
        self.headers = headers
        self.status = status

    def __enter__(self):
        return self

    def __exit__(self, *_args):
        return False

    def read(self, _limit=-1):
        return self._raw


def test_odds_api_requires_free_quota_probe_and_preserves_reserve(monkeypatch):
    from urllib.request import Request

    import sportspilot_research.market_edge_collector as collector

    responses = [
        _FakeResponse([{"key": "soccer_spain_la_liga"}], {"x-requests-remaining": "51"}),
        _FakeResponse([], {"x-requests-remaining": "50", "x-requests-last": "1"}),
    ]
    seen = []

    def fake_urlopen(request, timeout):
        assert isinstance(request, Request)
        assert timeout == 15.0
        seen.append(request)
        return responses.pop(0)

    monkeypatch.setattr(collector, "urlopen", fake_urlopen)
    client = OddsApiClient("secret-test-key", reserve_credits=50)
    with pytest.raises(RuntimeError, match="refresh free quota"):
        client.soccer_odds("soccer_spain_la_liga")

    client.refresh_quota()
    payload, raw, headers, status = client.soccer_odds("soccer_spain_la_liga")
    assert payload == []
    assert raw == b"[]"
    assert headers["x-requests-last"] == "1"
    assert status == 200
    assert client.remaining_credits == 50
    assert "secret-test-key" not in seen[0].full_url
    assert seen[0].get_header("X-api-key") == "secret-test-key"
    with pytest.raises(RuntimeError, match="reserve reached"):
        client.soccer_odds("soccer_spain_la_liga")
    assert len(seen) == 2


def test_odds_api_timeout_invalidates_quota_snapshot(monkeypatch):
    import sportspilot_research.market_edge_collector as collector

    responses = [_FakeResponse([], {"x-requests-remaining": "100"})]
    def fake_urlopen(_request, timeout):
        return responses.pop(0) if responses else (_ for _ in ()).throw(TimeoutError())

    monkeypatch.setattr(collector, "urlopen", fake_urlopen)
    client = OddsApiClient("secret-test-key")
    client.refresh_quota()
    with pytest.raises(RuntimeError, match="quota state must be refreshed"):
        client.soccer_odds("soccer_spain_la_liga")
    assert client.remaining_credits is None
    with pytest.raises(RuntimeError, match="refresh free quota"):
        client.soccer_odds("soccer_spain_la_liga")


def test_raw_odds_api_storage_requires_explicit_retention_permission(tmp_path):
    now = datetime(2026, 12, 31, 15, tzinfo=UTC)
    observation = _observation("pinnacle_reference", "home", 2.0, now)
    store = SQLiteObservationStore(tmp_path / "market.sqlite3")
    try:
        with pytest.raises(PermissionError, match="retention terms"):
            store.append_observation(observation)
    finally:
        store.close()

    permitted = SQLiteObservationStore(
        tmp_path / "permitted.sqlite3", odds_api_storage_permission=True
    )
    try:
        assert permitted.append_observation(observation)
        permitted.record_api_usage(
            usage_id="request-1", provider="the_odds_api", endpoint="odds",
            request_at=now, credits_used=1, credits_remaining=499,
            http_status=200, latency_ms=125,
        )
    finally:
        permitted.close()
