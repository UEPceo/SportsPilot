from datetime import UTC, datetime

import pytest

from sportspilot_research.retrospective_report import load_archive


def test_load_archive_reads_openfootball_jsonl(tmp_path):
    archive = tmp_path / "matches.jsonl"
    archive.write_text(
        '{"match_id":1,"utc_date":"2025-08-15T19:00:00Z","status":"FINISHED",'
        '"matchday":1,"home_team_id":10,"home_team":"A","away_team_id":20,'
        '"away_team":"B","home_goals":2,"away_goals":1,"last_updated":null}\n',
        encoding="utf-8",
    )
    rows = load_archive(archive)
    assert len(rows) == 1
    assert rows[0].utc_date == datetime(2025, 8, 15, 19, tzinfo=UTC)
    assert rows[0].last_updated is None


def test_load_archive_rejects_malformed_row_with_line_number(tmp_path):
    archive = tmp_path / "bad.jsonl"
    archive.write_text('{"match_id":1}\n', encoding="utf-8")
    with pytest.raises(ValueError, match="line 1"):
        load_archive(archive)


def test_load_archive_rejects_naive_timestamps(tmp_path):
    archive = tmp_path / "naive.jsonl"
    archive.write_text(
        '{"match_id":1,"utc_date":"2025-08-15T19:00:00","status":"FINISHED",'
        '"home_team":"A","away_team":"B"}\n',
        encoding="utf-8",
    )
    with pytest.raises(ValueError, match="line 1"):
        load_archive(archive)
