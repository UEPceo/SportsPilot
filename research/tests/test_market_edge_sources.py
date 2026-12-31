from datetime import UTC, datetime

from sportspilot_research.market_edge_sources import (
    bwin_page_observations,
    pinnacle_event_observations,
)


class Page:
    raw_response = b'{"items":[]}'
    items = ({
        "id": [{"full": "bwin-1"}],
        "startDateUtc": "2027-01-01T20:00:00Z",
        "isOpenForBetting": True,
        "participants": [
            {"name": "Home FC", "isHome": True},
            {"name": "Away FC", "isHome": False},
        ],
        "markets": [{
            "name": [{"text": "Match result"}],
            "isOpenForBetting": True,
            "options": [
                {"name": [{"text": "Home FC"}], "isOpenForBetting": True,
                 "price": [{"odds": 2.2}]},
                {"name": [{"text": "Draw"}], "isOpenForBetting": True,
                 "price": [{"odds": 3.4}]},
                {"name": [{"text": "Away FC"}], "isOpenForBetting": True,
                 "price": [{"odds": 3.6}]},
            ],
        }],
    },)


def test_bwin_observations_preserve_missing_liquidity_and_timestamp():
    rows = bwin_page_observations(
        Page(), sport_id="football",
        received_at=datetime(2026, 12, 31, 12, tzinfo=UTC),
        canonical_by_fixture={"bwin-1": "canonical-1"},
    )
    assert [row.selection for row in rows] == ["home", "draw", "away"]
    assert rows[0].available_volume is None
    assert rows[0].provider_timestamp is None
    assert rows[0].back_odds == 2.2
    assert rows[0].lay_odds is None


def test_pinnacle_observations_mark_delay_and_market_state_unknown():
    raw = b'{"events":[]}'
    rows = pinnacle_event_observations(
        [{
            "id": "odds-1",
            "home_team": "Home FC",
            "away_team": "Away FC",
            "commence_time": "2027-01-01T20:00:00Z",
            "bookmakers": [{
                "key": "pinnacle",
                "last_update": "2026-12-31T11:59:30Z",
                "markets": [{
                    "key": "h2h",
                    "last_update": "2026-12-31T11:59:55Z",
                    "outcomes": [
                        {"name": "Home FC", "price": 2.0},
                        {"name": "Draw", "price": 3.5},
                        {"name": "Away FC", "price": 4.0},
                    ],
                }],
            }],
        }],
        received_at=datetime(2026, 12, 31, 12, tzinfo=UTC),
        canonical_by_event={"odds-1": "canonical-1"},
        raw_response=raw,
    )
    assert len(rows) == 3
    assert all(row.delayed is None for row in rows)
    assert all(row.market_status == "unknown" for row in rows)
    assert all(row.provider_timestamp == datetime(2026, 12, 31, 11, 59, 55, tzinfo=UTC) for row in rows)
    assert all(row.raw_response == raw for row in rows)
