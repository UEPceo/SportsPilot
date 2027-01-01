from datetime import UTC, datetime

import pytest

from sportspilot_research.football_data import FootballDataClient, MatchResult, derive_team_form


def test_standings_uses_total_table_and_auth_header():
    calls = []

    def transport(url, headers, timeout):
        calls.append((url, headers, timeout))
        return {"standings": [
            {"type": "HOME", "table": []},
            {"type": "TOTAL", "table": [{
                "position": 1, "team": {"id": 81, "name": "Team A"},
                "playedGames": 2, "won": 2, "draw": 0, "lost": 0,
                "goalsFor": 4, "goalsAgainst": 0, "points": 6,
            }]},
        ]}

    rows = FootballDataClient("secret", transport=transport).get_standings()
    assert rows[0].team_name == "Team A"
    assert rows[0].points == 6
    assert calls[0][1]["X-Auth-Token"] == "secret"
    assert "/competitions/PD/standings?season=2026" in calls[0][0]


def test_matches_preserve_unknown_score_for_scheduled_game():
    client = FootballDataClient("secret", transport=lambda *_: {"matches": [{
        "id": 1, "utcDate": "2026-12-31T19:00:00Z", "status": "SCHEDULED",
        "homeTeam": {"id": 10, "name": "Home"}, "awayTeam": {"id": 20, "name": "Away"},
        "score": {"fullTime": {"home": None, "away": None}},
    }]})
    match = client.get_matches()[0]
    assert match.utc_date == datetime(2026, 12, 31, 19, tzinfo=UTC)
    assert match.home_goals is None
    assert not match.finished


def test_team_form_excludes_unfinished_and_matches_at_decision_timestamp():
    matches = [
        MatchResult(1, datetime(2026, 12, 1, tzinfo=UTC), "FINISHED", 1, 1, "A", 2, "B", 2, 0, None),
        MatchResult(2, datetime(2026, 12, 2, tzinfo=UTC), "FINISHED", 2, 1, "A", 3, "C", 1, 1, None),
        MatchResult(3, datetime(2026, 12, 3, tzinfo=UTC), "IN_PLAY", 3, 1, "A", 4, "D", 4, 0, None),
        MatchResult(4, datetime(2026, 12, 4, tzinfo=UTC), "FINISHED", 4, 1, "A", 5, "E", 5, 0, None),
    ]
    form = {row.team_id: row for row in derive_team_form(matches, datetime(2026, 12, 4, tzinfo=UTC))}
    assert form[1].matches == 2
    assert form[1].wins == 1
    assert form[1].draws == 1
    assert form[1].points == 4


def test_client_requires_token_and_enforces_request_budget():
    with pytest.raises(ValueError):
        FootballDataClient(" ")
    client = FootballDataClient("secret", requests_per_minute=1, transport=lambda *_: {"matches": []})
    client.get_matches()
    with pytest.raises(RuntimeError, match="budget exhausted"):
        client.get_matches()


def test_client_routes_standings_and_matches_to_selected_competition():
    calls = []

    def transport(url, _headers, _timeout):
        calls.append(url)
        if "/standings?" in url:
            return {"standings": [{"type": "TOTAL", "table": []}]}
        return {"matches": []}

    client = FootballDataClient("secret", competition_code="PL", transport=transport)
    client.get_standings(season_start_year=2025)
    client.get_matches(season_start_year=2025)
    assert all("/competitions/PL/" in url for url in calls)
    assert client.competition_code == "PL"


def test_client_rejects_malformed_competition_code():
    with pytest.raises(ValueError, match="competition_code"):
        FootballDataClient("secret", competition_code="../PL")


def test_single_client_shares_rate_budget_and_stamps_each_competition():
    calls = []

    def transport(url, _headers, _timeout):
        calls.append(url)
        return {"matches": [{
            "id": len(calls), "utcDate": "2026-12-31T19:00:00Z", "status": "SCHEDULED",
            "homeTeam": {"id": 10, "name": "Home"}, "awayTeam": {"id": 20, "name": "Away"},
            "score": {"fullTime": {"home": None, "away": None}},
        }]}

    client = FootballDataClient("secret", requests_per_minute=2, transport=transport)
    pd_match = client.get_matches(competition_code="PD")[0]
    pl_match = client.get_matches(competition_code="PL")[0]
    assert pd_match.competition_code == "PD"
    assert pl_match.competition_code == "PL"
    with pytest.raises(RuntimeError, match="budget exhausted"):
        client.get_matches(competition_code="BL1")


def test_client_rejects_competition_outside_declared_free_tier():
    client = FootballDataClient("secret", transport=lambda *_: {"matches": []})
    with pytest.raises(ValueError, match="not in the declared free-tier registry"):
        client.get_matches(competition_code="MLS")


def test_team_form_isolated_by_competition_even_when_team_ids_overlap():
    pd = MatchResult(101, datetime(2026, 12, 1, tzinfo=UTC), "FINISHED", 1, 1, "A", 2, "B", 3, 0, None, "PD")
    pl = MatchResult(102, datetime(2026, 12, 2, tzinfo=UTC), "FINISHED", 1, 1, "A", 2, "B", 0, 4, None, "PL")
    as_of = datetime(2026, 12, 3, tzinfo=UTC)
    pd_form = derive_team_form([pd, pl], as_of, competition_code="PD")
    pl_form = derive_team_form([pd, pl], as_of, competition_code="PL")
    assert {row.competition_code for row in pd_form} == {"PD"}
    assert {row.competition_code for row in pl_form} == {"PL"}
    assert next(row for row in pd_form if row.team_id == 1).wins == 1
    assert next(row for row in pl_form if row.team_id == 1).losses == 1
