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
