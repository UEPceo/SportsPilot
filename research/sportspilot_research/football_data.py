from __future__ import annotations

import json
import time
from collections import deque
from collections.abc import Callable, Mapping, Sequence
from dataclasses import dataclass
from datetime import UTC, date, datetime
from threading import Lock
from typing import Any

from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import Request, urlopen

from sportspilot_research.competitions import get_free_competition


BASE_URL = "https://api.football-data.org/v4"
DEFAULT_COMPETITION_CODE = "PD"


@dataclass(frozen=True)
class LeagueStanding:
    position: int
    team_id: int
    team_name: str
    played: int
    won: int
    drawn: int
    lost: int
    goals_for: int
    goals_against: int
    points: int
    competition_code: str = "PD"


@dataclass(frozen=True)
class MatchResult:
    match_id: int
    utc_date: datetime
    status: str
    matchday: int | None
    home_team_id: int | None
    home_team: str
    away_team_id: int | None
    away_team: str
    home_goals: int | None
    away_goals: int | None
    last_updated: datetime | None
    competition_code: str = "PD"

    @property
    def finished(self) -> bool:
        return self.status == "FINISHED" and self.home_goals is not None and self.away_goals is not None


@dataclass(frozen=True)
class TeamForm:
    team_id: int
    team_name: str
    matches: int
    wins: int
    draws: int
    losses: int
    points: int
    goals_for: int
    goals_against: int
    points_per_match: float
    goals_for_per_match: float
    goals_against_per_match: float
    home_matches: int
    away_matches: int
    competition_code: str = "PD"


Transport = Callable[[str, Mapping[str, str], float], Mapping[str, Any]]


def _timestamp(value: Any, field: str, required: bool = False) -> datetime | None:
    if value is None and not required:
        return None
    if not isinstance(value, str) or not value:
        raise ValueError(f"{field} must be an ISO-8601 timestamp")
    parsed = datetime.fromisoformat(value)
    if parsed.tzinfo is None or parsed.utcoffset() is None:
        raise ValueError(f"{field} must include a timezone")
    return parsed.astimezone(UTC)


def _int(value: Any, field: str, optional: bool = False) -> int | None:
    if value is None and optional:
        return None
    if isinstance(value, bool) or not isinstance(value, int):
        raise TypeError(f"{field} must be an integer")
    return value


def _default_transport(url: str, headers: Mapping[str, str], timeout: float) -> Mapping[str, Any]:
    request = Request(url, headers=dict(headers), method="GET")
    try:
        with urlopen(request, timeout=timeout) as response:
            payload = json.loads(response.read())
    except HTTPError as exc:
        raise RuntimeError(f"football-data.org HTTP {exc.code}") from exc
    except (URLError, TimeoutError) as exc:
        raise RuntimeError("football-data.org request failed") from exc
    if not isinstance(payload, Mapping):
        raise TypeError("football-data.org returned a non-object JSON payload")
    return payload


class FootballDataClient:
    """Read-only multi-competition client with a fail-closed request budget."""

    def __init__(
        self,
        token: str,
        *,
        transport: Transport = _default_transport,
        timeout_seconds: float = 10.0,
        requests_per_minute: int = 10,
        clock: Callable[[], float] = time.monotonic,
        competition_code: str = DEFAULT_COMPETITION_CODE,
    ) -> None:
        if not token.strip():
            raise ValueError("football-data.org token is required")
        if timeout_seconds <= 0 or requests_per_minute <= 0:
            raise ValueError("timeout and request budget must be positive")
        if not competition_code.isalnum() or not 2 <= len(competition_code) <= 5:
            raise ValueError("competition_code must be a 2-5 character alphanumeric code")
        self.competition_code = get_free_competition(competition_code).code
        self._token = token.strip()
        self._transport = transport
        self._timeout = timeout_seconds
        self._clock = clock
        self._calls: deque[float] = deque()
        self._lock = Lock()
        self._limit = requests_per_minute

    def _resolve_competition_code(self, code: str | None) -> str:
        if code is None:
            return self.competition_code
        if not code.isalnum() or not 2 <= len(code) <= 5:
            raise ValueError("competition_code must be a 2-5 character alphanumeric code")
        return get_free_competition(code).code

    def _get(self, path: str, params: Mapping[str, str]) -> Mapping[str, Any]:
        if not path.startswith("/") or "://" in path or ".." in path:
            raise ValueError("invalid API path")
        with self._lock:
            now = self._clock()
            while self._calls and now - self._calls[0] >= 60:
                self._calls.popleft()
            if len(self._calls) >= self._limit:
                raise RuntimeError("football-data.org free request budget exhausted; retry later")
            self._calls.append(now)
        payload = self._transport(
            f"{BASE_URL}{path}?{urlencode(params)}",
            {"X-Auth-Token": self._token, "Accept": "application/json"},
            self._timeout,
        )
        if not isinstance(payload, Mapping):
            raise TypeError("football-data.org returned a non-object payload")
        return payload

    def get_standings(
        self, season_start_year: int = 2026, *, competition_code: str | None = None
    ) -> tuple[LeagueStanding, ...]:
        code = self._resolve_competition_code(competition_code)
        if not 2000 <= season_start_year <= 2100:
            raise ValueError("invalid season start year")
        payload = self._get(
            f"/competitions/{code}/standings", {"season": str(season_start_year)}
        )
        blocks = payload.get("standings")
        if not isinstance(blocks, list):
            raise TypeError("standings response is missing standings")
        total = next(
            (row for row in blocks if isinstance(row, Mapping) and row.get("type") == "TOTAL"),
            None,
        )
        if total is None or not isinstance(total.get("table"), list):
            raise ValueError("standings response has no TOTAL table")
        result = []
        for row in total["table"]:
            if not isinstance(row, Mapping) or not isinstance(row.get("team"), Mapping):
                continue
            team = row["team"]
            team_id = _int(team.get("id"), "team.id", optional=True)
            if team_id is None:
                continue
            result.append(LeagueStanding(
                position=_int(row.get("position"), "position"),
                team_id=team_id,
                team_name=str(team.get("name") or ""),
                played=_int(row.get("playedGames"), "playedGames"),
                won=_int(row.get("won"), "won"),
                drawn=_int(row.get("draw"), "draw"),
                lost=_int(row.get("lost"), "lost"),
                goals_for=_int(row.get("goalsFor"), "goalsFor"),
                goals_against=_int(row.get("goalsAgainst"), "goalsAgainst"),
                points=_int(row.get("points"), "points"),
                competition_code=code,
            ))
        return tuple(sorted(result, key=lambda row: row.position))

    def get_matches(
        self,
        season_start_year: int = 2026,
        date_from: date | None = None,
        date_to: date | None = None,
        *,
        competition_code: str | None = None,
    ) -> tuple[MatchResult, ...]:
        code = self._resolve_competition_code(competition_code)
        if not 2000 <= season_start_year <= 2100:
            raise ValueError("invalid season start year")
        if date_from and date_to and date_from > date_to:
            raise ValueError("date_from must not be after date_to")
        params = {"season": str(season_start_year)}
        if date_from:
            params["dateFrom"] = date_from.isoformat()
        if date_to:
            params["dateTo"] = date_to.isoformat()
        payload = self._get(f"/competitions/{code}/matches", params)
        rows = payload.get("matches")
        if not isinstance(rows, list):
            raise TypeError("matches response is missing matches")
        result = []
        for row in rows:
            if not isinstance(row, Mapping):
                continue
            home = row.get("homeTeam") if isinstance(row.get("homeTeam"), Mapping) else {}
            away = row.get("awayTeam") if isinstance(row.get("awayTeam"), Mapping) else {}
            score = row.get("score") if isinstance(row.get("score"), Mapping) else {}
            full = score.get("fullTime") if isinstance(score.get("fullTime"), Mapping) else {}
            result.append(MatchResult(
                match_id=_int(row.get("id"), "match.id"),
                utc_date=_timestamp(row.get("utcDate"), "utcDate", required=True),
                status=str(row.get("status") or "UNKNOWN"),
                matchday=_int(row.get("matchday"), "matchday", optional=True),
                home_team_id=_int(home.get("id"), "homeTeam.id", optional=True),
                home_team=str(home.get("name") or ""),
                away_team_id=_int(away.get("id"), "awayTeam.id", optional=True),
                away_team=str(away.get("name") or ""),
                home_goals=_int(full.get("home"), "score.home", optional=True),
                away_goals=_int(full.get("away"), "score.away", optional=True),
                last_updated=_timestamp(row.get("lastUpdated"), "lastUpdated"),
                competition_code=code,
            ))
        return tuple(sorted(result, key=lambda match: (match.utc_date, match.match_id)))


def derive_team_form(
    matches: Sequence[MatchResult],
    as_of: datetime,
    window: int = 5,
    *,
    competition_code: str = "PD",
) -> tuple[TeamForm, ...]:
    """Derive recent form only from completed matches strictly before decision time."""
    if as_of.tzinfo is None or as_of.utcoffset() is None:
        raise ValueError("as_of must be timezone-aware")
    if not competition_code.isalnum() or not 2 <= len(competition_code) <= 5:
        raise ValueError("competition_code must be a 2-5 character alphanumeric code")
    competition_code = get_free_competition(competition_code).code
    if window <= 0:
        raise ValueError("window must be positive")
    by_team: dict[int, list[tuple[datetime, str, int, int, bool]]] = {}
    names: dict[int, str] = {}
    for match in matches:
        if match.competition_code != competition_code:
            continue
        if not match.finished or match.utc_date >= as_of:
            continue
        if None in (match.home_team_id, match.away_team_id, match.home_goals, match.away_goals):
            continue
        home_id, away_id = match.home_team_id, match.away_team_id
        home_goals, away_goals = match.home_goals, match.away_goals
        assert home_id is not None and away_id is not None
        assert home_goals is not None and away_goals is not None
        names[home_id], names[away_id] = match.home_team, match.away_team
        home_result = "W" if home_goals > away_goals else "D" if home_goals == away_goals else "L"
        away_result = "W" if away_goals > home_goals else "D" if away_goals == home_goals else "L"
        by_team.setdefault(home_id, []).append((match.utc_date, home_result, home_goals, away_goals, True))
        by_team.setdefault(away_id, []).append((match.utc_date, away_result, away_goals, home_goals, False))
    result = []
    for team_id, games in by_team.items():
        recent = sorted(games, key=lambda item: item[0], reverse=True)[:window]
        count = len(recent)
        wins = sum(item[1] == "W" for item in recent)
        draws = sum(item[1] == "D" for item in recent)
        losses = count - wins - draws
        goals_for = sum(item[2] for item in recent)
        goals_against = sum(item[3] for item in recent)
        points = wins * 3 + draws
        result.append(TeamForm(
            team_id=team_id, team_name=names[team_id], matches=count,
            wins=wins, draws=draws, losses=losses, points=points,
            goals_for=goals_for, goals_against=goals_against,
            points_per_match=points / count,
            goals_for_per_match=goals_for / count,
            goals_against_per_match=goals_against / count,
            home_matches=sum(item[4] for item in recent),
            away_matches=sum(not item[4] for item in recent),
            competition_code=competition_code,
        ))
    return tuple(sorted(result, key=lambda item: (-item.points_per_match, -item.goals_for_per_match, item.team_name)))
