from sportspilot_research.openfootball_archive import parse_season


def test_parse_legacy_v_format_with_half_time_score() -> None:
    source = """= Primera División de España 2012/13
# Matches 380
▪ Matchday 1
  Sat Aug 18 2012
    19:00  RC Celta                v Málaga CF                0-1 (0-0)
"""
    rows = parse_season(source, "2012-13")
    assert len(rows) == 1
    row = rows[0]
    assert row["home_team"] == "RC Celta"
    assert row["away_team"] == "Málaga CF"
    assert row["home_goals"] == 0
    assert row["away_goals"] == 1
    assert row["last_updated"] is None
    assert row["competition_code"] == "PD"
    assert str(row["utc_date"]).endswith("Z")


def test_parse_modern_score_between_team_names() -> None:
    source = """= Spain | Primera División 2025/26
▪ Regular Season - 1
Fri Aug 15 2025
  19:00   Girona FC  1-3 (0-3)  Rayo Vallecano
"""
    rows = parse_season(source, "2025-26")
    assert len(rows) == 1
    assert rows[0]["home_team"] == "Girona FC"
    assert rows[0]["away_team"] == "Rayo Vallecano"
    assert rows[0]["home_goals"] == 1
    assert rows[0]["away_goals"] == 3


def test_date_rollover_infers_new_calendar_year() -> None:
    source = """= Primera División de España 2012/13
▪ Matchday 20
  Sat Dec 22 2012
    18:00  RC Celta v Málaga CF 1-0
  Sat Jan 5
    18:00  Sevilla FC v Getafe CF 2-1
"""
    rows = parse_season(source, "2012-13")
    assert len(rows) == 2
    assert str(rows[1]["utc_date"]).startswith("2013-01-05T")



def test_invalid_calendar_date_is_skipped_and_reported_without_date_correction() -> None:
    source = """= Primera División de España 2025/26
▪ Regular Season - 1
Sat Feb 30 2025
  19:00   Invalid FC  1-0 (0-0)  Invalid United
Sat Mar 1 2025
  19:00   Valid FC  2-1 (1-0)  Valid United
"""
    invalid: list[str] = []
    rows = parse_season(source, "2025-26", invalid_date_headers=invalid)
    assert len(rows) == 1
    assert rows[0]["home_team"] == "Valid FC"
    assert invalid == ["2025-26: Sat Feb 30 2025"]
