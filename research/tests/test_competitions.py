import pytest

from sportspilot_research.competitions import get_free_competition, list_free_competitions


def test_free_competition_registry_contains_major_european_leagues():
    codes = {competition.code for competition in list_free_competitions()}
    assert {"PD", "PL", "BL1", "SA", "FL1", "DED"} <= codes
    assert len(codes) == 12
    assert all(competition.scores_delayed for competition in list_free_competitions())
    assert all(not competition.odds_available for competition in list_free_competitions())
    assert all(not competition.historical_depth_free for competition in list_free_competitions())


def test_free_competition_registry_normalizes_codes_and_rejects_paid_or_unknown():
    assert get_free_competition("pl").name == "Premier League"
    with pytest.raises(ValueError, match="not in the declared free-tier registry"):
        get_free_competition("MLS")


def test_major_league_odds_keys_are_eu_h2h_and_current_only():
    by_code = {competition.code: competition for competition in list_free_competitions()}
    expected = {
        "PD": "soccer_spain_la_liga",
        "PL": "soccer_epl",
        "BL1": "soccer_germany_bundesliga",
        "SA": "soccer_italy_serie_a",
        "FL1": "soccer_france_ligue_one",
        "DED": "soccer_netherlands_eredivisie",
    }
    for code, sport_key in expected.items():
        competition = by_code[code]
        assert competition.odds_sport_key == sport_key
        assert competition.odds_region == "eu"
        assert competition.odds_market == "h2h"
        assert not competition.odds_historical_free
