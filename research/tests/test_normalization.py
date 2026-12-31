from datetime import UTC, datetime

import pytest

from sportspilot_research.normalization import normalize_bwin_fixtures


def test_normalizes_bwin_event_market_and_selection_with_provenance():
    received = datetime(2026, 12, 31, 12, tzinfo=UTC)
    fixtures = [{
        "id": [{"full": "V2:123"}],
        "name": [{"text": "Home - Away"}],
        "startDateUtc": "2027-01-01T18:00:00Z",
        "cutOffDateUtc": "2027-01-01T17:59:00Z",
        "isInPlay": False,
        "isDisplayed": True,
        "isOpenForBetting": True,
        "state": "not started",
        "competition": [{"id": 45, "name": [{"text": "League"}]}],
        "participants": [
            {"id": 1, "name": [{"text": "Home"}]},
            {"id": 2, "name": [{"text": "Away"}]},
        ],
        "markets": [{
            "id": 99,
            "name": [{"text": "Match result"}],
            "marketType": "3-way",
            "period": "full time",
            "isDisplayed": True,
            "isOpenForBetting": True,
            "options": [{
                "id": 7,
                "name": [{"text": "Home"}],
                "isDisplayed": True,
                "isOpenForBetting": True,
                "price": [{"odds": 2.15}],
            }],
        }],
    }]
    event = normalize_bwin_fixtures(fixtures, "4", received)[0]
    assert event.provider_id == "bwin_entain_sports_api"
    assert event.provider_event_id == "V2:123"
    assert event.competition_id == "45"
    assert event.participant_names == ("Home", "Away")
    assert event.start_at == datetime(2027, 1, 1, 18, tzinfo=UTC)
    assert event.received_at == received
    assert event.markets[0].selections[0].decimal_odds == 2.15


def test_rejects_missing_event_id_or_timezone_naive_start():
    received = datetime(2026, 12, 31, tzinfo=UTC)
    with pytest.raises(ValueError):
        normalize_bwin_fixtures([{"startDateUtc": "2027-01-01T18:00:00Z"}], "4", received)
    with pytest.raises(ValueError):
        normalize_bwin_fixtures(
            [{"id": [{"full": "V2:1"}], "startDateUtc": "2027-01-01T18:00:00"}],
            "4",
            received,
        )


def test_rejects_naive_receive_timestamp():
    with pytest.raises(ValueError):
        normalize_bwin_fixtures([], "4", datetime(2026, 12, 31))
