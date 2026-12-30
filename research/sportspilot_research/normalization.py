from __future__ import annotations

from collections.abc import Mapping, Sequence
from dataclasses import dataclass
from datetime import UTC, datetime
from math import isfinite
from typing import Any


@dataclass(frozen=True)
class NormalizedSelection:
    provider_selection_id: str
    name: str
    decimal_odds: float | None
    is_displayed: bool
    is_open_for_betting: bool


@dataclass(frozen=True)
class NormalizedMarket:
    provider_market_id: str
    name: str
    market_type: str
    period: str
    sub_period: str
    is_displayed: bool
    is_open_for_betting: bool
    selections: tuple[NormalizedSelection, ...]


@dataclass(frozen=True)
class NormalizedEvent:
    provider_id: str
    provider_event_id: str
    sport_id: str
    competition_id: str | None
    competition_name: str | None
    name: str
    participant_ids: tuple[str, ...]
    participant_names: tuple[str, ...]
    start_at: datetime
    cutoff_at: datetime | None
    is_in_play: bool
    is_displayed: bool
    is_open_for_betting: bool
    provider_state: str
    received_at: datetime
    markets: tuple[NormalizedMarket, ...]


def _name(value: Any) -> str:
    if isinstance(value, str):
        return value
    if isinstance(value, list):
        for item in value:
            if isinstance(item, Mapping):
                text = item.get("text") or item.get("shortText")
                if isinstance(text, str) and text.strip():
                    return text.strip()
    return ""


def _identifier(value: Any) -> str:
    if not isinstance(value, list):
        return ""
    for item in value:
        if isinstance(item, Mapping):
            full = item.get("full")
            entity_id = item.get("entityId")
            if isinstance(full, str) and full:
                return full
            if entity_id is not None:
                return str(entity_id)
    return ""


def _timestamp(value: Any, field: str, required: bool = False) -> datetime | None:
    if value is None and not required:
        return None
    if not isinstance(value, str) or not value:
        raise ValueError(f"{field} must be an ISO-8601 timestamp")
    parsed = datetime.fromisoformat(value)
    if parsed.tzinfo is None or parsed.utcoffset() is None:
        raise ValueError(f"{field} must include a timezone")
    return parsed.astimezone(UTC)


def normalize_bwin_fixtures(
    fixtures: Sequence[Mapping[str, Any]],
    sport_id: str,
    received_at: datetime,
) -> tuple[NormalizedEvent, ...]:
    if not sport_id.strip():
        raise ValueError("sport_id is required")
    if received_at.tzinfo is None or received_at.utcoffset() is None:
        raise ValueError("received_at must be timezone-aware")
    captured = received_at.astimezone(UTC)
    normalized: list[NormalizedEvent] = []
    for fixture in fixtures:
        event_id = _identifier(fixture.get("id"))
        start_at = _timestamp(fixture.get("startDateUtc"), "startDateUtc", required=True)
        if not event_id or start_at is None:
            raise ValueError("Bwin fixture requires a provider event ID and start time")
        cutoff_at = _timestamp(fixture.get("cutOffDateUtc"), "cutOffDateUtc")
        competition = next(
            (item for item in fixture.get("competition", []) if isinstance(item, Mapping)),
            None,
        )
        competition_id = str(competition["id"]) if competition and competition.get("id") is not None else None
        competition_name = _name(competition.get("name")) if competition else None
        participants = [
            item for item in fixture.get("participants", []) if isinstance(item, Mapping)
        ]
        participant_ids = tuple(
            str(item["id"]) for item in participants if item.get("id") is not None
        )
        participant_names = tuple(_name(item.get("name")) for item in participants)
        markets: list[NormalizedMarket] = []
        for market in fixture.get("markets", []):
            if not isinstance(market, Mapping):
                continue
            selections: list[NormalizedSelection] = []
            for option in market.get("options", []):
                if not isinstance(option, Mapping):
                    continue
                prices = option.get("price", [])
                odds: float | None = None
                if isinstance(prices, list) and prices and isinstance(prices[0], Mapping):
                    raw_odds = prices[0].get("odds")
                    if (
                        isinstance(raw_odds, (int, float))
                        and not isinstance(raw_odds, bool)
                        and isfinite(float(raw_odds))
                        and float(raw_odds) > 1
                    ):
                        odds = float(raw_odds)
                selections.append(
                    NormalizedSelection(
                        provider_selection_id=str(option.get("id", "")),
                        name=_name(option.get("name")),
                        decimal_odds=odds,
                        is_displayed=bool(option.get("isDisplayed", False)),
                        is_open_for_betting=bool(option.get("isOpenForBetting", False)),
                    )
                )
            markets.append(
                NormalizedMarket(
                    provider_market_id=str(market.get("id", "")),
                    name=_name(market.get("name")),
                    market_type=str(market.get("marketType", "")),
                    period=str(market.get("period", "")),
                    sub_period=str(market.get("subPeriod", "")),
                    is_displayed=bool(market.get("isDisplayed", False)),
                    is_open_for_betting=bool(market.get("isOpenForBetting", False)),
                    selections=tuple(selections),
                )
            )
        normalized.append(
            NormalizedEvent(
                provider_id="bwin_entain_sports_api",
                provider_event_id=event_id,
                sport_id=sport_id,
                competition_id=competition_id,
                competition_name=competition_name,
                name=_name(fixture.get("name")),
                participant_ids=participant_ids,
                participant_names=participant_names,
                start_at=start_at,
                cutoff_at=cutoff_at,
                is_in_play=bool(fixture.get("isInPlay", False)),
                is_displayed=bool(fixture.get("isDisplayed", False)),
                is_open_for_betting=bool(fixture.get("isOpenForBetting", False)),
                provider_state=str(fixture.get("state", "")),
                received_at=captured,
                markets=tuple(markets),
            )
        )
    return tuple(normalized)
