from datetime import UTC, datetime

import pytest

from sportspilot_research.bwin import (
    BwinApiError,
    BwinAuthorizationRequired,
    BwinConfig,
    BwinSportsApi,
)


def config(**kwargs):
    values = {
        "base_url": "https://sportsapi.bwin.es",
        "access_id": "test-access",
        "access_id_token": "test-token",
        "authorized": True,
    }
    values.update(kwargs)
    return BwinConfig(**values)


def test_api_is_disabled_without_explicit_partner_approval():
    api = BwinSportsApi(config(authorized=False), transport=lambda *_: pytest.fail("network called"))
    with pytest.raises(BwinAuthorizationRequired):
        api.get_sports()


def test_api_requires_both_credentials():
    api = BwinSportsApi(config(access_id_token=""), transport=lambda *_: pytest.fail("network called"))
    with pytest.raises(BwinAuthorizationRequired):
        api.get_sports()


def test_sports_request_uses_partner_headers_and_returns_items():
    calls = []

    def transport(url, headers, timeout):
        calls.append((url, headers, timeout))
        return 200, b'{"items":[{"id":4,"name":[{"text":"Football"}]}],"count":1,"type":"Full"}'

    api = BwinSportsApi(config(), transport=transport)
    page = api.get_sports()
    assert page.count == 1
    assert page.items[0]["id"] == 4
    assert page.raw_response == b'{"items":[{"id":4,"name":[{"text":"Football"}]}],"count":1,"type":"Full"}'
    assert calls[0][1]["AccessId"] == "test-access"
    assert calls[0][1]["AccessIdToken"] == "test-token"
    assert calls[0][0].startswith("https://sportsapi.bwin.es/offer/api/es/sports")


def test_fixture_quotes_preserve_provider_ids_and_capture_time_without_faking_source_time():
    api = BwinSportsApi(config(), transport=lambda *_: (200, b"{}"))
    captured = datetime(2026, 12, 31, tzinfo=UTC)
    fixtures = ({
        "id": [{"full": "V2:123"}],
        "markets": [{
            "id": 99,
            "name": [{"text": "Match result"}],
            "isDisplayed": True,
            "isOpenForBetting": True,
            "options": [{
                "id": 7,
                "name": [{"text": "Home"}],
                "isDisplayed": True,
                "isOpenForBetting": True,
                "price": [{"odds": 2.1}],
            }],
        }],
    },)
    quote = api.extract_quotes(fixtures, captured)[0]
    assert quote.fixture_id == "V2:123"
    assert quote.decimal_odds == 2.1
    assert quote.received_at == captured
    assert quote.provider_quote_timestamp is None
    assert not quote.eligible_for_paper_evaluation


def test_continuation_url_cannot_leak_credentials_to_another_host():
    api = BwinSportsApi(config(), transport=lambda *_: pytest.fail("network called"))
    with pytest.raises(BwinApiError):
        api.get_fixtures("4", next_url="https://attacker.invalid/offer/api/4/es/fixtures")


def test_full_then_delta_updates_cached_fixture_state():
    payloads = [
        b'{"items":[{"id":[{"full":"V2:1"}],"state":"not started"}],"count":1,"type":"Full","next":"/offer/api/4/es/fixtures?since=20261231120000"}',
        b'{"items":[{"id":[{"full":"V2:1"}],"state":"started"},{"id":[{"full":"V2:2"}],"state":"not started"}],"count":2,"type":"Delta"}',
    ]

    def transport(*_):
        return 200, payloads.pop(0)

    api = BwinSportsApi(config(), transport=transport, sleeper=lambda _: None)
    first = api.get_fixtures("4", in_play=False)
    assert first.next_url is not None
    second = api.get_fixtures("4", next_url=first.next_url)
    cached = {item["id"][0]["full"]: item["state"] for item in api.cached_fixtures("4")}
    assert second.response_type == "delta"
    assert cached == {"V2:1": "started", "V2:2": "not started"}


def test_malformed_provider_json_fails_closed():
    api = BwinSportsApi(config(), transport=lambda *_: (200, b"not-json"))
    with pytest.raises(BwinApiError):
        api.get_sports()
