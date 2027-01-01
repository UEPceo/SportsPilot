from __future__ import annotations

import hashlib
import json
import os
import re
import sqlite3
import threading
import unicodedata
from collections.abc import Mapping, Sequence
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta
from math import isfinite
from pathlib import Path
from typing import Any
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import Request, urlopen


SELECTIONS = ("home", "draw", "away")
DEFAULT_SOCCER_LEAGUES = (
    "soccer_spain_la_liga",
    "soccer_epl",
    "soccer_germany_bundesliga",
    "soccer_italy_serie_a",
    "soccer_france_ligue_one",
    "soccer_netherlands_eredivisie",
)


def parse_utc(value: str | datetime) -> datetime:
    parsed = datetime.fromisoformat(value) if isinstance(value, str) else value
    if parsed.tzinfo is None or parsed.utcoffset() is None:
        raise ValueError("timestamps must be timezone-aware")
    return parsed.astimezone(UTC)


def normalized_team(value: str) -> str:
    decomposed = unicodedata.normalize("NFKD", value.casefold())
    ascii_text = "".join(char for char in decomposed if not unicodedata.combining(char))
    return re.sub(r"[^a-z0-9]+", " ", ascii_text).strip()


@dataclass(frozen=True)
class CollectorConfig:
    bwin_authorized: bool
    bwin_storage_permission: bool
    odds_api_key: str
    leagues: tuple[str, ...]
    commission: float = 0.0
    min_ev: float = 0.02
    min_liquidity: float = 100.0
    max_quote_age_seconds: int = 120
    max_source_skew_seconds: int = 30
    database_path: str = "data/market_edge.sqlite3"

    @classmethod
    def from_env(cls) -> CollectorConfig:
        leagues = tuple(item.strip() for item in os.getenv("SPORTSPILOT_SOCCER_LEAGUES", ",".join(DEFAULT_SOCCER_LEAGUES)).split(",") if item.strip())
        if not 1 <= len(leagues) <= len(DEFAULT_SOCCER_LEAGUES) or len(set(leagues)) != len(leagues):
            raise ValueError("Configure 1–6 unique supported The Odds API soccer league keys")
        return cls(
            bwin_authorized=os.getenv("SPORTSPILOT_BWIN_AUTHORIZED", "").lower() == "true",
            bwin_storage_permission=os.getenv("SPORTSPILOT_BWIN_STORAGE_PERMISSION", "").lower() == "true",
            odds_api_key=os.getenv("SPORTSPILOT_ODDS_API_KEY", ""),
            leagues=leagues,
            commission=float(os.getenv("SPORTSPILOT_BWIN_COMMISSION", "0")),
            min_ev=float(os.getenv("SPORTSPILOT_MIN_EV", "0.02")),
            min_liquidity=float(os.getenv("SPORTSPILOT_MIN_LIQUIDITY", "100")),
            max_quote_age_seconds=int(os.getenv("SPORTSPILOT_MAX_QUOTE_AGE_SECONDS", "120")),
            max_source_skew_seconds=int(os.getenv("SPORTSPILOT_MAX_SOURCE_SKEW_SECONDS", "30")),
            database_path=os.getenv("SPORTSPILOT_COLLECTOR_DB", "data/market_edge.sqlite3"),
        )

    def validate(self) -> None:
        if not 0 <= self.commission < 1:
            raise ValueError("commission must be in [0, 1)")
        if not 0 <= self.min_ev < 1:
            raise ValueError("min_ev must be in [0, 1)")
        if self.min_liquidity < 0:
            raise ValueError("min_liquidity cannot be negative")
        if self.max_quote_age_seconds <= 0 or self.max_source_skew_seconds < 0:
            raise ValueError("invalid freshness configuration")


@dataclass(frozen=True)
class EventIdentity:
    provider: str
    provider_event_id: str
    competition: str
    home_team: str
    away_team: str
    start_at: datetime


@dataclass(frozen=True)
class MatchResult:
    status: str
    canonical_event_id: str | None
    reason: str


@dataclass(frozen=True)
class Observation:
    source: str
    provider_event_id: str
    canonical_event_id: str | None
    selection: str
    decimal_odds: float
    received_at: datetime
    provider_timestamp: datetime | None
    market_status: str
    delayed: bool | None
    raw_response: bytes
    back_odds: float | None = None
    lay_odds: float | None = None
    available_volume: float | None = None
    commence_at: datetime | None = None

    def validate(self) -> None:
        if self.selection not in SELECTIONS:
            raise ValueError("selection must be home, draw or away")
        if not isfinite(self.decimal_odds) or self.decimal_odds <= 1:
            raise ValueError("decimal_odds must be finite and greater than 1")
        parse_utc(self.received_at)
        if self.provider_timestamp is not None:
            parse_utc(self.provider_timestamp)
        if self.commence_at is not None:
            parse_utc(self.commence_at)
        if self.available_volume is not None and (
            not isfinite(self.available_volume) or self.available_volume < 0
        ):
            raise ValueError("available_volume must be finite and non-negative")
        if not self.raw_response:
            raise ValueError("raw provider response is required")


def fair_probabilities(decimal_odds: Mapping[str, float]) -> dict[str, float]:
    """Proportional no-vig probabilities from the unadjusted 1X2 odds."""
    if set(decimal_odds) != set(SELECTIONS):
        raise ValueError("reference market must contain home, draw and away")
    implied: dict[str, float] = {}
    for selection, odds in decimal_odds.items():
        if not isfinite(odds) or odds <= 1:
            raise ValueError("all decimal odds must be finite and > 1")
        implied[selection] = 1.0 / odds
    overround = sum(implied.values())
    if not isfinite(overround) or overround <= 0:
        raise ValueError("invalid overround")
    return {selection: probability / overround for selection, probability in implied.items()}


def net_ev(probability: float, decimal_odds: float, commission: float) -> float:
    if not 0 < probability < 1 or decimal_odds <= 1 or not 0 <= commission < 1:
        raise ValueError("invalid EV inputs")
    return probability * (decimal_odds - 1) * (1 - commission) - (1 - probability)


def rust_market_quote_inputs(
    observations: Sequence[Observation],
    *,
    market_key: str,
    now: datetime,
    max_age: timedelta,
    approved_reference_sources: frozenset[str] = frozenset(),
) -> list[dict[str, Any]]:
    """Build the exact Rust FFI market-quote contract from complete canonical 1X2 groups.

    Approval is explicit and fail-closed: Bwin is never a reference source, and
    unknown delay/market state cannot be promoted to reference_eligible.
    """
    if not market_key.strip() or max_age.total_seconds() <= 0:
        raise ValueError("market key and positive maximum age are required")
    captured_now = parse_utc(now)
    grouped: dict[tuple[str, str], dict[str, Observation]] = {}
    invalid_groups: set[tuple[str, str]] = set()
    for observation in observations:
        observation.validate()
        if not observation.canonical_event_id:
            continue
        key = (observation.canonical_event_id, observation.source)
        if key in invalid_groups:
            continue
        group = grouped.setdefault(key, {})
        if observation.selection in group:
            invalid_groups.add(key)
            grouped.pop(key, None)
            continue
        group[observation.selection] = observation

    result: list[dict[str, Any]] = []
    for (event_id, source), outcomes in sorted(grouped.items()):
        if set(outcomes) != set(SELECTIONS):
            continue
        for selection in SELECTIONS:
            observation = outcomes[selection]
            received = parse_utc(observation.received_at)
            observed = parse_utc(observation.provider_timestamp) if observation.provider_timestamp else received
            if received > captured_now or observed > captured_now:
                break
            if observation.commence_at is None or captured_now >= parse_utc(observation.commence_at):
                break
            if captured_now - received > max_age or captured_now - observed > max_age:
                break
        else:
            for selection in SELECTIONS:
                observation = outcomes[selection]
                received = parse_utc(observation.received_at)
                observed = parse_utc(observation.provider_timestamp) if observation.provider_timestamp else received
                eligible = (
                    source in approved_reference_sources
                    and source != "bwin"
                    and observation.delayed is False
                    and observation.market_status.casefold() in {"open", "active", "tradable"}
                    and observation.provider_timestamp is not None
                )
                result.append({
                    "source_id": source,
                    "event_id": event_id,
                    "market_key": market_key,
                    "selection_key": selection,
                    "decimal_odds": observation.decimal_odds,
                    "observed_at_ms": int(observed.timestamp() * 1000),
                    "received_at_ms": int(received.timestamp() * 1000),
                    "available": observation.market_status.casefold() not in {"closed", "suspended", "unavailable"},
                    "reference_eligible": eligible,
                    "is_exchange": False,
                    "commission_rate": 0.0,
                })
    return result


class SQLiteObservationStore:
    """Append-only evidence store. Bwin raw persistence requires separate written permission."""

    def __init__(
        self,
        path: str | Path,
        bwin_storage_permission: bool = False,
        odds_api_storage_permission: bool = False,
    ) -> None:
        self.path = str(path)
        self.bwin_storage_permission = bwin_storage_permission
        self.odds_api_storage_permission = odds_api_storage_permission
        Path(self.path).parent.mkdir(parents=True, exist_ok=True)
        self.connection = sqlite3.connect(self.path)
        self.connection.row_factory = sqlite3.Row
        self._initialize()

    def _initialize(self) -> None:
        self.connection.executescript(
            """
            PRAGMA journal_mode=WAL;
            PRAGMA synchronous=FULL;
            PRAGMA foreign_keys=ON;
            CREATE TABLE IF NOT EXISTS raw_observations (
                observation_id TEXT PRIMARY KEY,
                source TEXT NOT NULL,
                provider_event_id TEXT NOT NULL,
                canonical_event_id TEXT,
                selection TEXT NOT NULL,
                decimal_odds REAL NOT NULL,
                back_odds REAL,
                lay_odds REAL,
                available_volume REAL,
                market_status TEXT NOT NULL,
                provider_timestamp_utc TEXT,
                received_at_utc TEXT NOT NULL,
                delayed INTEGER,
                commence_at_utc TEXT,
                raw_response BLOB NOT NULL,
                inserted_at_utc TEXT NOT NULL
            );
            CREATE INDEX IF NOT EXISTS ix_observations_event_time
                ON raw_observations(canonical_event_id, received_at_utc);
            CREATE TABLE IF NOT EXISTS event_mappings (
                canonical_event_id TEXT NOT NULL,
                provider TEXT NOT NULL,
                provider_event_id TEXT NOT NULL,
                mapping_method TEXT NOT NULL,
                approved_by TEXT NOT NULL,
                created_at_utc TEXT NOT NULL,
                PRIMARY KEY(provider, provider_event_id),
                UNIQUE(canonical_event_id, provider)
            );
            CREATE TABLE IF NOT EXISTS manual_review (
                provider TEXT NOT NULL,
                provider_event_id TEXT NOT NULL,
                reason TEXT NOT NULL,
                evidence_json TEXT NOT NULL,
                created_at_utc TEXT NOT NULL,
                resolved_at_utc TEXT,
                PRIMARY KEY(provider, provider_event_id)
            );
            CREATE TABLE IF NOT EXISTS signals (
                signal_id TEXT PRIMARY KEY,
                canonical_event_id TEXT NOT NULL,
                selection TEXT NOT NULL,
                created_at_utc TEXT NOT NULL,
                bwin_observation_id TEXT NOT NULL,
                reference_observation_ids TEXT NOT NULL,
                fair_probability REAL NOT NULL,
                bwin_decimal_odds REAL NOT NULL,
                commission REAL NOT NULL,
                net_ev REAL NOT NULL,
                UNIQUE(canonical_event_id, selection)
            );
            CREATE TABLE IF NOT EXISTS api_usage (
                usage_id TEXT PRIMARY KEY,
                provider TEXT NOT NULL,
                endpoint TEXT NOT NULL,
                request_at_utc TEXT NOT NULL,
                credits_used INTEGER,
                credits_remaining INTEGER,
                http_status INTEGER,
                latency_ms INTEGER
            );
            CREATE TABLE IF NOT EXISTS collection_gaps (
                gap_id TEXT PRIMARY KEY,
                provider TEXT NOT NULL,
                league TEXT NOT NULL,
                started_at_utc TEXT NOT NULL,
                ended_at_utc TEXT,
                reason TEXT NOT NULL
            );
            CREATE TRIGGER IF NOT EXISTS observations_no_update
            BEFORE UPDATE ON raw_observations BEGIN SELECT RAISE(ABORT, 'append-only'); END;
            CREATE TRIGGER IF NOT EXISTS observations_no_delete
            BEFORE DELETE ON raw_observations BEGIN SELECT RAISE(ABORT, 'append-only'); END;
            """
        )
        self.connection.commit()

    def append_observation(self, observation: Observation) -> str:
        observation.validate()
        if observation.source == "bwin" and not self.bwin_storage_permission:
            raise PermissionError("Bwin raw storage is disabled pending express written permission")
        if observation.source != "bwin" and not self.odds_api_storage_permission:
            raise PermissionError("Odds API raw storage is disabled until retention terms are verified")
        observation_id = hashlib.sha256(
            b"|".join(
                (
                    observation.source.encode(),
                    observation.provider_event_id.encode(),
                    observation.selection.encode(),
                    parse_utc(observation.received_at).isoformat().encode(),
                    observation.raw_response,
                )
            )
        ).hexdigest()
        self.connection.execute(
            """INSERT OR IGNORE INTO raw_observations VALUES
            (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            (
                observation_id, observation.source, observation.provider_event_id,
                observation.canonical_event_id, observation.selection, observation.decimal_odds,
                observation.back_odds, observation.lay_odds, observation.available_volume,
                observation.market_status,
                parse_utc(observation.provider_timestamp).isoformat() if observation.provider_timestamp else None,
                parse_utc(observation.received_at).isoformat(),
                None if observation.delayed is None else int(observation.delayed),
                parse_utc(observation.commence_at).isoformat() if observation.commence_at else None,
                sqlite3.Binary(observation.raw_response), datetime.now(UTC).isoformat(),
            ),
        )
        self.connection.commit()
        return observation_id

    def add_manual_review(self, provider: str, provider_event_id: str, reason: str, evidence: Mapping[str, Any]) -> None:
        self.connection.execute(
            """INSERT INTO manual_review VALUES (?, ?, ?, ?, ?, NULL)
            ON CONFLICT(provider, provider_event_id) DO UPDATE SET
            reason=excluded.reason, evidence_json=excluded.evidence_json""",
            (provider, provider_event_id, reason, json.dumps(evidence, sort_keys=True),
             datetime.now(UTC).isoformat()),
        )
        self.connection.commit()

    def record_signal(self, values: Mapping[str, Any]) -> bool:
        cursor = self.connection.execute(
            """INSERT OR IGNORE INTO signals VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            tuple(values[key] for key in (
                "signal_id", "canonical_event_id", "selection", "created_at_utc",
                "bwin_observation_id", "reference_observation_ids", "fair_probability",
                "bwin_decimal_odds", "commission", "net_ev",
            )),
        )
        self.connection.commit()
        return cursor.rowcount == 1

    def record_api_usage(
        self, *, usage_id: str, provider: str, endpoint: str,
        request_at: datetime, credits_used: int | None,
        credits_remaining: int | None, http_status: int, latency_ms: int,
    ) -> None:
        if not usage_id or not provider or not endpoint or latency_ms < 0:
            raise ValueError("invalid API usage evidence")
        if credits_used is not None and credits_used < 0:
            raise ValueError("credits_used cannot be negative")
        if credits_remaining is not None and credits_remaining < 0:
            raise ValueError("credits_remaining cannot be negative")
        self.connection.execute(
            """INSERT OR IGNORE INTO api_usage VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
            (usage_id, provider, endpoint, parse_utc(request_at).isoformat(),
             credits_used, credits_remaining, http_status, latency_ms),
        )
        self.connection.commit()

    def close(self) -> None:
        self.connection.close()


def match_events_exact(
    left: EventIdentity,
    right: EventIdentity,
    max_start_difference: timedelta = timedelta(minutes=90),
) -> MatchResult:
    if left.competition.casefold().strip() != right.competition.casefold().strip():
        return MatchResult("manual_review", None, "competition_mismatch")
    teams_left = (normalized_team(left.home_team), normalized_team(left.away_team))
    teams_right = (normalized_team(right.home_team), normalized_team(right.away_team))
    if not all(teams_left) or teams_left != teams_right:
        return MatchResult("manual_review", None, "participant_identity_mismatch")
    delta = abs(parse_utc(left.start_at) - parse_utc(right.start_at))
    if delta > max_start_difference:
        return MatchResult("manual_review", None, "start_time_mismatch")
    canonical = hashlib.sha256(
        f"{left.competition.casefold()}|{teams_left[0]}|{teams_left[1]}".encode()
    ).hexdigest()
    return MatchResult("matched", canonical, "exact_participant_and_competition_match")


def evaluate_signal(
    *,
    canonical_event_id: str,
    selection: str,
    bwin: Observation,
    reference: Mapping[str, Observation],
    commission: float,
    min_ev: float,
    min_liquidity: float,
    now: datetime,
    max_age: timedelta,
    max_skew: timedelta,
) -> dict[str, Any] | None:
    if selection not in SELECTIONS or set(reference) != set(SELECTIONS):
        return None
    captured_now = parse_utc(now)
    if bwin.source != "bwin" or bwin.canonical_event_id != canonical_event_id:
        return None
    if bwin.commence_at is None or captured_now >= parse_utc(bwin.commence_at):
        return None
    if bwin.market_status.casefold() not in ("open", "active", "tradable"):
        return None
    if bwin.available_volume is None or bwin.available_volume < min_liquidity:
        return None
    observations = [bwin, *reference.values()]
    received = [parse_utc(item.received_at) for item in observations]
    if any(captured_now - item > max_age or item > captured_now for item in received):
        return None
    if max(received) - min(received) > max_skew:
        return None
    if any(item.market_status.casefold() not in ("open", "active", "tradable") for item in reference.values()):
        return None
    if any(item.canonical_event_id != canonical_event_id for item in reference.values()):
        return None
    if any(item.source != "pinnacle_reference" for item in reference.values()):
        return None
    provider_times = [item.provider_timestamp for item in observations]
    if any(item is None for item in provider_times):
        return None
    if any(abs(parse_utc(item) - parse_utc(obs.received_at)) > max_age for item, obs in zip(provider_times, observations)):
        return None
    if any(item.delayed is not False for item in observations):
        return None
    fair = fair_probabilities({key: value.decimal_odds for key, value in reference.items()})
    ev = net_ev(fair[selection], bwin.decimal_odds, commission)
    if ev < min_ev:
        return None
    return {
        "canonical_event_id": canonical_event_id,
        "selection": selection,
        "fair_probability": fair[selection],
        "net_ev": ev,
        "bwin_odds": bwin.decimal_odds,
        "reference_observation_ids": [hashlib.sha256(item.raw_response).hexdigest() for item in reference.values()],
    }


def closing_line_value(signal_odds: float, closing_fair_probability: float) -> float:
    if signal_odds <= 1 or not 0 < closing_fair_probability < 1:
        raise ValueError("invalid CLV inputs")
    closing_fair_odds = 1.0 / closing_fair_probability
    return signal_odds / closing_fair_odds - 1.0


def cluster_bootstrap_mean(
    values_by_event: Mapping[str, Sequence[float]], iterations: int = 2000, seed: int = 7
) -> tuple[float, float, float]:
    """Event-cluster bootstrap; all selections from one match stay in the same cluster."""
    import random

    clusters = [list(values) for values in values_by_event.values() if values]
    if not clusters or iterations < 100:
        raise ValueError("at least one non-empty event cluster and 100 iterations are required")
    flat = [value for cluster in clusters for value in cluster]
    estimate = sum(flat) / len(flat)
    rng = random.Random(seed)
    samples: list[float] = []
    for _ in range(iterations):
        drawn = [clusters[rng.randrange(len(clusters))] for _ in clusters]
        sample = [value for cluster in drawn for value in cluster]
        samples.append(sum(sample) / len(sample))
    samples.sort()
    return estimate, samples[int(0.025 * iterations)], samples[min(iterations - 1, int(0.975 * iterations))]


class OddsApiClient:
    """Read-only The Odds API v4 client with a fail-closed monthly quota guard."""

    BASE_URL = "https://api.the-odds-api.com/v4"

    def __init__(
        self, api_key: str, timeout_seconds: float = 15.0,
        reserve_credits: int = 50, max_response_bytes: int = 8_000_000,
    ) -> None:
        if not api_key.strip():
            raise ValueError("The Odds API key is required")
        if timeout_seconds <= 0 or reserve_credits < 0 or max_response_bytes <= 0:
            raise ValueError("invalid Odds API client limits")
        self._api_key = api_key
        self.timeout_seconds = timeout_seconds
        self.reserve_credits = reserve_credits
        self.max_response_bytes = max_response_bytes
        self._remaining_credits: int | None = None
        self._request_lock = threading.Lock()

    @staticmethod
    def _integer_header(headers: Mapping[str, str], name: str) -> int | None:
        raw = headers.get(name)
        try:
            value = int(raw) if raw is not None else None
        except (TypeError, ValueError):
            return None
        return value if value is not None and value >= 0 else None

    def _get(
        self, path: str, query: Mapping[str, str], *, quota_cost: int,
    ) -> tuple[Any, bytes, Mapping[str, str], int]:
        # Serialize quota check + request so concurrent workers cannot spend the same reserve.
        with self._request_lock:
            return self._get_unlocked(path, query, quota_cost=quota_cost)

    def _get_unlocked(
        self, path: str, query: Mapping[str, str], *, quota_cost: int,
    ) -> tuple[Any, bytes, Mapping[str, str], int]:
        if quota_cost > 0:
            if self._remaining_credits is None:
                raise RuntimeError("refresh free quota status before requesting odds")
            if self._remaining_credits - quota_cost < self.reserve_credits:
                raise RuntimeError("monthly free-credit reserve reached; odds request blocked")
        url = f"{self.BASE_URL}{path}?{urlencode(query)}"
        request = Request(
            url,
            headers={"x-api-key": self._api_key, "Accept": "application/json"},
            method="GET",
        )
        try:
            with urlopen(request, timeout=self.timeout_seconds) as response:
                raw = response.read(self.max_response_bytes + 1)
                headers = {key.lower(): value for key, value in response.headers.items()}
                if len(raw) > self.max_response_bytes:
                    self._remaining_credits = None
                    raise RuntimeError("The Odds API response exceeded the configured size limit; quota state must be refreshed")
                payload = json.loads(raw)
                remaining = self._integer_header(headers, "x-requests-remaining")
                if remaining is not None:
                    self._remaining_credits = remaining
                elif quota_cost > 0:
                    self._remaining_credits = None
                return payload, raw, headers, response.status
        except HTTPError as error:
            if error.code in (401, 403):
                self._remaining_credits = None
                raise RuntimeError(f"The Odds API authorization failed (HTTP {error.code})") from None
            if error.code == 429:
                self._remaining_credits = 0
                raise RuntimeError("The Odds API rate or usage limit was reached (HTTP 429)") from None
            # A server-side error can occur after request accounting; never reuse stale quota.
            self._remaining_credits = None
            raise RuntimeError(f"The Odds API HTTP {error.code}; quota state must be refreshed") from None
        except (URLError, TimeoutError, OSError, json.JSONDecodeError):
            if quota_cost > 0:
                self._remaining_credits = None
            raise RuntimeError("The Odds API request failed; quota state must be refreshed") from None

    def refresh_quota(self) -> tuple[Sequence[Mapping[str, Any]], Mapping[str, str]]:
        """Read /sports and quota headers; provider documents this endpoint as free."""
        payload, _, headers, _ = self._get("/sports", {}, quota_cost=0)
        if not isinstance(payload, list):
            raise TypeError("The Odds API returned an invalid sports catalogue")
        remaining = self._integer_header(headers, "x-requests-remaining")
        if remaining is None:
            self._remaining_credits = None
            raise RuntimeError("quota headers missing; odds collection remains blocked")
        self._remaining_credits = remaining
        return payload, headers

    def soccer_odds(
        self, league: str,
    ) -> tuple[Sequence[Mapping[str, Any]], bytes, Mapping[str, str], int]:
        if not league.startswith("soccer_") or not league.replace("_", "").isalnum():
            raise ValueError("a validated soccer league key is required")
        payload, raw, headers, status = self._get(
            f"/sports/{league}/odds",
            {
                "bookmakers": "pinnacle",
                "markets": "h2h",
                "oddsFormat": "decimal",
                "dateFormat": "iso",
            },
            quota_cost=1,
        )
        if not isinstance(payload, list):
            raise TypeError("The Odds API returned an invalid odds payload")
        return payload, raw, headers, status

    @property
    def remaining_credits(self) -> int | None:
        return self._remaining_credits

def daily_coverage_report(rows: Sequence[Mapping[str, Any]]) -> dict[str, Any]:
    by_source: dict[str, int] = {}
    by_status: dict[str, int] = {}
    for row in rows:
        source = str(row["source"])
        status = str(row["market_status"])
        by_source[source] = by_source.get(source, 0) + 1
        by_status[status] = by_status.get(status, 0) + 1
    return {"observations": len(rows), "by_source": dict(by_source), "by_market_status": dict(by_status)}
