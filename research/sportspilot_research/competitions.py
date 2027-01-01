"""Explicit football-data.org free-tier competition registry.

Coverage is a provider-plan declaration, not proof that a given token currently
has access. Runtime callers must still treat 401/403/429 and empty payloads as
provider evidence and must not silently fall back to another competition.
"""
from __future__ import annotations

from dataclasses import dataclass


@dataclass(frozen=True)
class Competition:
    code: str
    name: str
    country: str
    priority: int
    scores_delayed: bool = True
    odds_available: bool = False
    historical_depth_free: bool = False
    odds_sport_key: str | None = None
    odds_region: str = "eu"
    odds_market: str = "h2h"
    odds_historical_free: bool = False


FREE_COMPETITIONS: tuple[Competition, ...] = (
    Competition("PD", "LaLiga", "Spain", 1, odds_sport_key="soccer_spain_la_liga"),
    Competition("PL", "Premier League", "England", 2, odds_sport_key="soccer_epl"),
    Competition("BL1", "Bundesliga", "Germany", 3, odds_sport_key="soccer_germany_bundesliga"),
    Competition("SA", "Serie A", "Italy", 4, odds_sport_key="soccer_italy_serie_a"),
    Competition("FL1", "Ligue 1", "France", 5, odds_sport_key="soccer_france_ligue_one"),
    Competition("DED", "Eredivisie", "Netherlands", 6, odds_sport_key="soccer_netherlands_eredivisie"),
    Competition("PPL", "Primeira Liga", "Portugal", 7),
    Competition("ELC", "Championship", "England", 8),
    Competition("BSA", "Brasileirão Série A", "Brazil", 9),
    Competition("CL", "UEFA Champions League", "Europe", 10),
    Competition("EC", "UEFA European Championship", "Europe", 11),
    Competition("WC", "FIFA World Cup", "World", 12),
)

_BY_CODE = {competition.code: competition for competition in FREE_COMPETITIONS}


def get_free_competition(code: str) -> Competition:
    if not isinstance(code, str):
        raise TypeError("competition code must be a string")
    normalized = code.upper()
    try:
        return _BY_CODE[normalized]
    except KeyError as exc:
        raise ValueError(f"competition {normalized!r} is not in the declared free-tier registry") from exc


def list_free_competitions() -> tuple[Competition, ...]:
    return FREE_COMPETITIONS
