from __future__ import annotations

from collections.abc import Mapping, Sequence
from datetime import UTC, datetime
from typing import Any

from .market_edge_collector import Observation, parse_utc


def _text(value: Any) -> str:
    if isinstance(value, str):
        return value.strip()
    if isinstance(value, list):
        for item in value:
            if isinstance(item, Mapping):
                label = item.get("text") or item.get("shortText")
                if isinstance(label, str) and label.strip():
                    return label.strip()
    return ""


def _entity_id(value: Any) -> str:
    if isinstance(value, list):
        for item in value:
            if isinstance(item, Mapping):
                identifier = item.get("full") or item.get("entityId")
                if identifier is not None and str(identifier).strip():
                    return str(identifier)
    return ""


def _selection(name: str, home: str, away: str) -> str | None:
    from .market_edge_collector import normalized_team

    candidate = normalized_team(name)
    if candidate == normalized_team(home):
        return "home"
    if candidate == normalized_team(away):
        return "away"
    if candidate in {"draw", "tie", "x", "empate", "tablas"}:
        return "draw"
    return None


def _provider_timestamp(price: Mapping[str, Any]) -> datetime | None:
    raw = price.get("timestampMs", price.get("lastUpdateMs"))
    try:
        milliseconds = int(raw)
    except (TypeError, ValueError):
        return None
    if milliseconds <= 0:
        return None
    return datetime.fromtimestamp(milliseconds / 1000, UTC)


def _home_away(fixture: Mapping[str, Any]) -> tuple[str, str] | None:
    home = _text(fixture.get("homeTeam") or fixture.get("homeParticipant"))
    away = _text(fixture.get("awayTeam") or fixture.get("awayParticipant"))
    if home and away:
        return home, away
    home_names: list[str] = []
    away_names: list[str] = []
    for participant in fixture.get("participants", []):
        if not isinstance(participant, Mapping):
            continue
        name = _text(participant.get("name"))
        role = str(participant.get("role") or participant.get("position") or "").casefold()
        is_home = participant.get("isHome")
        if is_home is True or role in {"home", "home_team", "1"}:
            home_names.append(name)
        elif is_home is False or role in {"away", "away_team", "2"}:
            away_names.append(name)
    if len(home_names) == 1 and len(away_names) == 1:
        return home_names[0], away_names[0]
    return None


def bwin_page_observations(
    page: Any,
    *,
    sport_id: str,
    received_at: datetime,
    canonical_by_fixture: Mapping[str, str],
) -> tuple[Observation, ...]:
    captured = parse_utc(received_at)
    raw = getattr(page, "raw_response", b"")
    if not raw:
        raise ValueError("Bwin page must retain its original response bytes")
    observations: list[Observation] = []
    for fixture in page.items:
        fixture_id = _entity_id(fixture.get("id"))
        canonical_id = canonical_by_fixture.get(fixture_id)
        participants = _home_away(fixture)
        if participants is None:
            continue
        home, away = participants
        commence_raw = fixture.get("startDateUtc")
        try:
            commence = parse_utc(commence_raw) if isinstance(commence_raw, str) else None
        except ValueError:
            commence = None
        fixture_open = fixture.get("isOpenForBetting") is True
        for market in fixture.get("markets", []):
            if not isinstance(market, Mapping):
                continue
            market_label = _text(market.get("name")).casefold()
            market_type = str(market.get("marketType", "")).casefold()
            if not any(token in market_label or token in market_type for token in (
                "1x2", "match result", "full time result", "resultado final", "ganador del partido"
            )):
                continue
            market_open = market.get("isOpenForBetting") is True
            for option in market.get("options", []):
                if not isinstance(option, Mapping):
                    continue
                selection = _selection(_text(option.get("name")), home, away)
                if selection is None:
                    continue
                prices = option.get("price", [])
                if not isinstance(prices, list) or not prices:
                    continue
                price = prices[0]
                if not isinstance(price, Mapping):
                    continue
                try:
                    odds = float(price.get("odds"))
                except (TypeError, ValueError):
                    continue
                status = (
                    "open" if fixture_open and market_open and option.get("isOpenForBetting") is True
                    else "closed"
                )
                observations.append(Observation(
                    source="bwin",
                    provider_event_id=fixture_id,
                    canonical_event_id=canonical_id,
                    selection=selection,
                    decimal_odds=odds,
                    received_at=captured,
                    provider_timestamp=_provider_timestamp(price),
                    market_status=status,
                    delayed=None,
                    raw_response=raw,
                    back_odds=odds,
                    lay_odds=None,
                    available_volume=None,
                    commence_at=commence,
                ))
    return tuple(observations)



def european_bookmaker_event_observations(
    events: Sequence[Mapping[str, Any]],
    *,
    received_at: datetime,
    canonical_by_event: Mapping[str, str],
    raw_response: bytes,
) -> tuple[Observation, ...]:
    """Normalize EU h2h quotes from each returned bookmaker without granting eligibility."""
    captured = parse_utc(received_at)
    if not raw_response:
        raise ValueError("original The Odds API response bytes are required")
    observations: list[Observation] = []
    for event in events:
        event_id = str(event.get("id", ""))
        canonical_id = canonical_by_event.get(event_id)
        home = str(event.get("home_team", ""))
        away = str(event.get("away_team", ""))
        if not event_id or not home or not away:
            continue
        try:
            commence = parse_utc(str(event.get("commence_time")))
        except ValueError:
            commence = None
        for bookmaker in event.get("bookmakers", []):
            if not isinstance(bookmaker, Mapping):
                continue
            bookmaker_key = str(bookmaker.get("key", "")).strip().casefold()
            if not bookmaker_key or bookmaker_key.startswith("bwin"):
                continue
            for market in bookmaker.get("markets", []):
                if not isinstance(market, Mapping) or market.get("key") != "h2h":
                    continue
                try:
                    provider_timestamp = parse_utc(str(market.get("last_update")))
                except ValueError:
                    provider_timestamp = None
                for outcome in market.get("outcomes", []):
                    if not isinstance(outcome, Mapping):
                        continue
                    selection = _selection(str(outcome.get("name", "")), home, away)
                    if selection is None:
                        continue
                    try:
                        odds = float(outcome.get("price"))
                    except (TypeError, ValueError):
                        continue
                    observations.append(Observation(
                        source=f"the_odds_api:{bookmaker_key}",
                        provider_event_id=event_id,
                        canonical_event_id=canonical_id,
                        selection=selection,
                        decimal_odds=odds,
                        received_at=captured,
                        provider_timestamp=provider_timestamp,
                        market_status="unknown",
                        delayed=None,
                        raw_response=raw_response,
                        available_volume=None,
                        commence_at=commence,
                    ))
    return tuple(observations)


def pinnacle_event_observations(
    events: Sequence[Mapping[str, Any]],
    *,
    received_at: datetime,
    canonical_by_event: Mapping[str, str],
    raw_response: bytes,
) -> tuple[Observation, ...]:
    captured = parse_utc(received_at)
    if not raw_response:
        raise ValueError("original The Odds API response bytes are required")
    observations: list[Observation] = []
    for event in events:
        event_id = str(event.get("id", ""))
        canonical_id = canonical_by_event.get(event_id)
        home = str(event.get("home_team", ""))
        away = str(event.get("away_team", ""))
        try:
            commence = parse_utc(str(event.get("commence_time")))
        except ValueError:
            commence = None
        for bookmaker in event.get("bookmakers", []):
            if not isinstance(bookmaker, Mapping) or bookmaker.get("key") != "pinnacle":
                continue
            for market in bookmaker.get("markets", []):
                if not isinstance(market, Mapping) or market.get("key") != "h2h":
                    continue
                try:
                    provider_timestamp = parse_utc(str(market.get("last_update")))
                except ValueError:
                    provider_timestamp = None
                for outcome in market.get("outcomes", []):
                    if not isinstance(outcome, Mapping):
                        continue
                    selection = _selection(str(outcome.get("name", "")), home, away)
                    if selection is None:
                        continue
                    try:
                        odds = float(outcome.get("price"))
                    except (TypeError, ValueError):
                        continue
                    observations.append(Observation(
                        source="pinnacle_reference",
                        provider_event_id=event_id,
                        canonical_event_id=canonical_id,
                        selection=selection,
                        decimal_odds=odds,
                        received_at=captured,
                        provider_timestamp=provider_timestamp,
                        market_status="unknown",
                        delayed=None,
                        raw_response=raw_response,
                        available_volume=None,
                        commence_at=commence,
                    ))
    return tuple(observations)
