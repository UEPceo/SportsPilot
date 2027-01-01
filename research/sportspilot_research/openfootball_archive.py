"""Import the CC0 OpenFootball Spain Primera División archive into SportsPilot JSONL.

The upstream archive contains kickoff dates/times and final scores, but not a
captured result-publication timestamp. Therefore last_updated is deliberately
null: strict point-in-time walk-forward validation must exclude these rows.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import unicodedata
import urllib.request
from datetime import UTC, date, datetime
from pathlib import Path
from zoneinfo import ZoneInfo


BASE_URL = "https://raw.githubusercontent.com/openfootball/espana/master"
SEASONS = tuple(
    f"{year}-{str(year + 1)[-2:]}" for year in range(2012, 2027)
)
MADRID = ZoneInfo("Europe/Madrid")
DATE_RE = re.compile(
    r"^(?:Mon|Tue|Wed|Thu|Fri|Sat|Sun)\s+"
    r"(?P<month>Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)\s+"
    r"(?P<day>\d{1,2})(?:\s+(?P<year>\d{4}))?$"
)
MONTHS = {
    name: index for index, name in enumerate(
        ("Jan", "Feb", "Mar", "Apr", "May", "Jun",
         "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"), 1
    )
}
OLD_MATCH_RE = re.compile(
    r"^(?P<time>\d{1,2}:\d{2})\s+(?P<home>.+?)\s+v\s+"
    r"(?P<away>.+?)\s+(?P<hg>\d+)-(?P<ag>\d+)"
    r"(?:\s+\((?P<htg>\d+)-(?P<hta>\d+)\))?$"
)
NEW_MATCH_RE = re.compile(
    r"^(?P<time>\d{1,2}:\d{2})\s+(?P<home>.+?)\s+"
    r"(?P<hg>\d+)-(?P<ag>\d+)(?:\s+\(\d+-\d+\))?\s+(?P<away>.+?)$"
)


def _team_id(name: str) -> int:
    normalized = unicodedata.normalize("NFKD", name)
    normalized = "".join(c for c in normalized if not unicodedata.combining(c))
    key = re.sub(r"[^a-z0-9]+", " ", normalized.casefold()).strip()
    return int.from_bytes(hashlib.sha256(key.encode()).digest()[:4], "big") & 0x7FFFFFFF or 1


def _match_id(season: str, round_no: int, kickoff: datetime,
              home: str, away: str) -> int:
    key = "|".join((season, str(round_no), kickoff.isoformat(), home, away))
    return int.from_bytes(hashlib.sha256(key.encode()).digest()[:8], "big") & 0x7FFFFFFFFFFFFFFF or 1


def parse_season(
    text: str,
    season: str,
    *,
    invalid_date_headers: list[str] | None = None,
) -> list[dict[str, object]]:
    start_year = int(season[:4])
    current_year = start_year
    previous_month = 0
    current_date: date | None = None
    matchday: int | None = None
    rows: list[dict[str, object]] = []
    seen: set[int] = set()

    for raw in text.splitlines():
        stripped = raw.strip()
        if not stripped or stripped.startswith(("#", "=")):
            continue
        round_match = re.search(r"(?:Matchday\s*|Regular Season\s*-\s*)(\d+)", stripped)
        if round_match:
            matchday = int(round_match.group(1))
            continue
        date_match = DATE_RE.fullmatch(stripped)
        if date_match:
            month = MONTHS[date_match.group("month")]
            explicit_year = date_match.group("year")
            if explicit_year:
                current_year = int(explicit_year)
            elif previous_month and month < previous_month:
                current_year += 1
            previous_month = month
            try:
                current_date = date(current_year, month, int(date_match.group("day")))
            except ValueError:
                current_date = None
                if invalid_date_headers is not None:
                    invalid_date_headers.append(f"{season}: {stripped}")
            continue
        if current_date is None or matchday is None:
            continue

        line = stripped
        parsed = OLD_MATCH_RE.fullmatch(line) or NEW_MATCH_RE.fullmatch(line)
        if not parsed:
            continue
        home = parsed.group("home").strip()
        away = parsed.group("away").strip()
        hour, minute = (int(part) for part in parsed.group("time").split(":"))
        kickoff = datetime(
            current_date.year, current_date.month, current_date.day,
            hour, minute, tzinfo=MADRID,
        ).astimezone(UTC)
        match_id = _match_id(season, matchday, kickoff, home, away)
        if match_id in seen:
            raise ValueError(f"duplicate upstream match identity: {season} {home} - {away}")
        seen.add(match_id)
        rows.append({
            "match_id": match_id,
            "competition_code": "PD",
            "utc_date": kickoff.isoformat().replace("+00:00", "Z"),
            "status": "FINISHED",
            "matchday": matchday,
            "home_team_id": _team_id(home),
            "home_team": home,
            "away_team_id": _team_id(away),
            "away_team": away,
            "home_goals": int(parsed.group("hg")),
            "away_goals": int(parsed.group("ag")),
            "last_updated": None,
        })
    return rows


def fetch_season(season: str, timeout: float = 20.0) -> str:
    url = f"{BASE_URL}/{season}/1-liga.txt"
    request = urllib.request.Request(url, headers={"User-Agent": "SportsPilot-research/1.0"})
    with urllib.request.urlopen(request, timeout=timeout) as response:
        return response.read().decode("utf-8")


def build_archive(
    seasons: tuple[str, ...] = SEASONS,
) -> tuple[list[dict[str, object]], dict[str, int], list[str]]:
    all_rows: list[dict[str, object]] = []
    counts: dict[str, int] = {}
    invalid_date_headers: list[str] = []
    for season in seasons:
        parsed = parse_season(
            fetch_season(season), season, invalid_date_headers=invalid_date_headers
        )
        counts[season] = len(parsed)
        all_rows.extend(parsed)
    all_rows.sort(key=lambda row: (str(row["utc_date"]), int(row["match_id"])))
    ids = [int(row["match_id"]) for row in all_rows]
    if len(ids) != len(set(ids)):
        raise ValueError("duplicate match IDs across seasons")
    return all_rows, counts, invalid_date_headers


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=Path("data/la_liga_openfootball.jsonl"))
    parser.add_argument("--from-season", default="2012-13")
    parser.add_argument("--to-season", default="2026-27")
    args = parser.parse_args()
    try:
        start = SEASONS.index(args.from_season)
        end = SEASONS.index(args.to_season)
    except ValueError as exc:
        parser.error(str(exc))
    if start > end:
        parser.error("--from-season must not be after --to-season")

    rows, counts, invalid_date_headers = build_archive(SEASONS[start:end + 1])
    args.output.parent.mkdir(parents=True, exist_ok=True)
    temporary = args.output.with_suffix(args.output.suffix + ".tmp")
    with temporary.open("w", encoding="utf-8", newline="\n") as target:
        for row in rows:
            target.write(json.dumps(row, ensure_ascii=False, separators=(",", ":")) + "\n")
        target.flush()
    temporary.replace(args.output)
    print(json.dumps({
        "output": str(args.output),
        "total_matches": len(rows),
        "matches_by_season": counts,
        "invalid_date_headers_skipped": invalid_date_headers,
        "source": "openfootball/espana",
        "license": "CC0-1.0",
        "availability_timestamp": "missing_upstream; last_updated=null",
        "walk_forward_eligible": False,
    }, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
