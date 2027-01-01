from __future__ import annotations

import json
import os
import threading
import time
from collections.abc import Callable, Mapping
from dataclasses import dataclass
from datetime import UTC, datetime
from math import isfinite
from typing import Any
from urllib.error import HTTPError, URLError
from urllib.parse import parse_qsl, urlencode, urljoin, urlsplit, urlunsplit
from urllib.request import Request, urlopen


class BwinApiError(RuntimeError):
    """Sanitized provider error; never includes request headers or credentials."""


class BwinAuthorizationRequired(BwinApiError):
    pass


@dataclass(frozen=True)
class BwinConfig:
    base_url: str
    access_id: str
    access_id_token: str
    country: str = "es"
    language: str = "es"
    timeout_seconds: float = 10.0
    authorized: bool = False

    def __post_init__(self) -> None:
        parsed = urlsplit(self.base_url)
        if parsed.scheme != "https" or not parsed.netloc:
            raise ValueError("Bwin API base_url must be an HTTPS origin")
        if parsed.path not in ("", "/") or parsed.query or parsed.fragment:
            raise ValueError("Bwin API base_url must be an origin without path/query")
        if not self.country.isalpha() or len(self.country) != 2:
            raise ValueError("country must be an ISO 3166-1 alpha-2 code")
        if not self.language.strip():
            raise ValueError("language is required")
        if not isfinite(self.timeout_seconds) or self.timeout_seconds <= 0:
            raise ValueError("timeout_seconds must be finite and positive")

    @classmethod
    def from_env(cls) -> BwinConfig:
        return cls(
            base_url=os.getenv("SPORTSPILOT_BWIN_BASE_URL", "https://sportsapi.bwin.es"),
            access_id=os.getenv("SPORTSPILOT_BWIN_ACCESS_ID", ""),
            access_id_token=os.getenv("SPORTSPILOT_BWIN_ACCESS_ID_TOKEN", ""),
            country=os.getenv("SPORTSPILOT_BWIN_COUNTRY", "es"),
            language=os.getenv("SPORTSPILOT_BWIN_LANGUAGE", "es"),
            timeout_seconds=float(os.getenv("SPORTSPILOT_BWIN_TIMEOUT_SECONDS", "10")),
            authorized=os.getenv("SPORTSPILOT_BWIN_AUTHORIZED", "").lower() == "true",
        )


@dataclass(frozen=True)
class BwinPage:
    items: tuple[Mapping[str, Any], ...]
    count: int
    response_type: str
    next_url: str | None
    raw_response: bytes = b""


@dataclass(frozen=True)
class BwinQuote:
    fixture_id: str
    market_id: str
    option_id: str
    decimal_odds: float
    market_name: str
    selection_name: str
    is_displayed: bool
    is_open_for_betting: bool
    received_at: datetime
    provider_quote_timestamp: datetime | None = None

    @property
    def eligible_for_paper_evaluation(self) -> bool:
        return (
            self.is_displayed
            and self.is_open_for_betting
            and self.decimal_odds > 1.0
            and self.provider_quote_timestamp is not None
        )


Transport = Callable[[str, Mapping[str, str], float], tuple[int, bytes]]


def _urllib_transport(url: str, headers: Mapping[str, str], timeout: float) -> tuple[int, bytes]:
    request = Request(url, headers=dict(headers), method="GET")
    try:
        with urlopen(request, timeout=timeout) as response:
            return response.status, response.read()
    except HTTPError as exc:
        raise BwinApiError(f"Bwin API returned HTTP {exc.code}") from None
    except (URLError, TimeoutError, OSError):
        raise BwinApiError("Bwin API transport failed") from None


def _translation(value: Any) -> str:
    if isinstance(value, str):
        return value
    if isinstance(value, list):
        for item in value:
            if isinstance(item, Mapping):
                text = item.get("text") or item.get("shortText")
                if isinstance(text, str) and text:
                    return text
    return ""


class BwinSportsApi:
    """Read-only Entain Sports API client. It cannot place or modify bets."""

    def __init__(
        self,
        config: BwinConfig,
        transport: Transport = _urllib_transport,
        clock: Callable[[], float] = time.monotonic,
        sleeper: Callable[[float], None] = time.sleep,
    ) -> None:
        self._config = config
        self._transport = transport
        self._clock = clock
        self._sleeper = sleeper
        self._last_request: dict[tuple[str, str, str], float] = {}
        self._locks: dict[tuple[str, str], threading.Lock] = {}
        self._cache: dict[tuple[str, str, str], dict[str, Mapping[str, Any]]] = {}
        self._guard = threading.Lock()

    @classmethod
    def from_env(cls) -> BwinSportsApi:
        return cls(BwinConfig.from_env())

    def _ensure_authorized(self) -> None:
        if not self._config.authorized:
            raise BwinAuthorizationRequired(
                "Bwin access is disabled until Entain has approved the integration"
            )
        if not self._config.access_id or not self._config.access_id_token:
            raise BwinAuthorizationRequired("Bwin AccessId and AccessIdToken are required")

    def _url(self, path: str, params: Mapping[str, Any] | None = None) -> str:
        base = self._config.base_url.rstrip("/") + "/"
        url = urljoin(base, path.lstrip("/"))
        parsed = urlsplit(url)
        if parsed.scheme != "https" or parsed.netloc != urlsplit(base).netloc:
            raise BwinApiError("Bwin request URL escaped the configured API origin")
        if params:
            query = dict(parse_qsl(parsed.query, keep_blank_values=True))
            query.update({key: str(value) for key, value in params.items() if value is not None})
            url = urlunsplit((parsed.scheme, parsed.netloc, parsed.path, urlencode(query), ""))
        return url

    def _request(
        self,
        endpoint: str,
        sport_id: str,
        language: str,
        url: str,
        minimum_interval: float,
    ) -> tuple[Mapping[str, Any], bytes]:
        self._ensure_authorized()
        rate_sport_id = "" if endpoint in ("sports", "competitions") else sport_id
        key = (endpoint, rate_sport_id, language)
        with self._guard:
            lock = self._locks.setdefault((endpoint, rate_sport_id), threading.Lock())
        with lock:
            last = self._last_request.get(key)
            if last is not None:
                remaining = minimum_interval - (self._clock() - last)
                if remaining > 0:
                    self._sleeper(remaining)
            headers = {
                "Accept": "application/json",
                "AccessId": self._config.access_id,
                "AccessIdToken": self._config.access_id_token,
                "Accept-Language": language,
                "User-Agent": "SportsPilot/0.1 (authorized Sports API client)",
            }
            status, body = self._transport(url, headers, self._config.timeout_seconds)
            self._last_request[key] = self._clock()
        if status != 200:
            raise BwinApiError(f"Bwin API returned HTTP {status}")
        try:
            payload = json.loads(body)
        except (UnicodeDecodeError, json.JSONDecodeError):
            raise BwinApiError("Bwin API returned invalid JSON") from None
        if not isinstance(payload, Mapping):
            raise BwinApiError("Bwin API returned an unexpected response shape")
        return payload, body

    def _page(
        self,
        endpoint: str,
        sport_id: str,
        language: str,
        path: str,
        params: Mapping[str, Any] | None = None,
        next_url: str | None = None,
        minimum_interval: float = 2.0,
    ) -> BwinPage:
        url = (
            self._url(path, params)
            if next_url is None
            else self._validate_next(next_url, path)
        )
        payload, raw_response = self._request(endpoint, sport_id, language, url, minimum_interval)
        items = payload.get("items", [])
        if not isinstance(items, list) or any(not isinstance(item, Mapping) for item in items):
            raise BwinApiError("Bwin API returned malformed items")
        count = payload.get("count", len(items))
        if not isinstance(count, int) or count < 0:
            raise BwinApiError("Bwin API returned invalid count")
        response_type = str(payload.get("type", "Full")).lower()
        if response_type not in ("full", "delta"):
            raise BwinApiError("Bwin API returned an unknown response type")
        raw_next = payload.get("next")
        resolved_next = (
            self._validate_next(raw_next, path)
            if isinstance(raw_next, str) and raw_next
            else None
        )
        return BwinPage(tuple(items), count, response_type, resolved_next, raw_response)

    def _validate_next(self, next_url: str, expected_path: str) -> str:
        resolved = urljoin(self._config.base_url.rstrip("/") + "/", next_url)
        parsed = urlsplit(resolved)
        expected = urlsplit(self._config.base_url)
        if (
            parsed.scheme != "https"
            or parsed.netloc != expected.netloc
            or parsed.path != expected_path
            or not parsed.path.startswith("/offer/api/")
        ):
            raise BwinApiError("Bwin continuation URL is outside the requested API endpoint")
        return resolved

    def get_sports(self) -> BwinPage:
        return self._page(
            "sports", "", self._config.language,
            f"/offer/api/{self._config.country}/sports",
            {"language": self._config.language}, minimum_interval=1.0,
        )

    def get_competitions(self, sport_id: str, participants: bool = True) -> BwinPage:
        if not sport_id.strip():
            raise ValueError("sport_id is required")
        return self._page(
            "competitions", sport_id, self._config.language,
            f"/offer/api/{sport_id}/{self._config.country}/competitions",
            {"participants": str(participants).lower(), "language": self._config.language},
            minimum_interval=1.0,
        )

    def get_fixtures(
        self,
        sport_id: str,
        *,
        in_play: bool | None = None,
        only_main_markets: bool = False,
        next_url: str | None = None,
    ) -> BwinPage:
        if not sport_id.strip():
            raise ValueError("sport_id is required")
        params = {
            "language": self._config.language,
            "isInPlay": None if in_play is None else str(in_play).lower(),
            "onlyMainMarkets": str(only_main_markets).lower(),
        }
        page = self._page(
            "fixtures", sport_id, self._config.language,
            f"/offer/api/{sport_id}/{self._config.country}/fixtures",
            params, next_url, minimum_interval=2.0,
        )
        self._merge_cache("fixtures", sport_id, self._config.language, page)
        return page

    def get_scoreboards(self, sport_id: str, next_url: str | None = None) -> BwinPage:
        if not sport_id.strip():
            raise ValueError("sport_id is required")
        page = self._page(
            "scoreboards", sport_id, self._config.language,
            f"/offer/api/{sport_id}/{self._config.country}/scoreboards",
            {"language": self._config.language}, next_url, minimum_interval=2.0,
        )
        self._merge_cache("scoreboards", sport_id, self._config.language, page)
        return page

    def _merge_cache(self, endpoint: str, sport_id: str, language: str, page: BwinPage) -> None:
        key = (endpoint, sport_id, language)
        cache = {} if page.response_type == "full" else self._cache.get(key, {}).copy()
        for item in page.items:
            identifier = _fixture_id(item)
            if identifier:
                cache[identifier] = item
        self._cache[key] = cache

    def cached_fixtures(self, sport_id: str) -> tuple[Mapping[str, Any], ...]:
        cache = self._cache.get(("fixtures", sport_id, self._config.language), {})
        return tuple(cache[key] for key in sorted(cache))

    def extract_quotes(
        self, fixtures: tuple[Mapping[str, Any], ...], received_at: datetime | None = None
    ) -> tuple[BwinQuote, ...]:
        captured = received_at or datetime.now(UTC)
        if captured.tzinfo is None or captured.utcoffset() is None:
            raise ValueError("received_at must be timezone-aware")
        quotes: list[BwinQuote] = []
        for fixture in fixtures:
            fixture_id = _fixture_id(fixture)
            if not fixture_id:
                continue
            for market in fixture.get("markets", []):
                if not isinstance(market, Mapping):
                    continue
                market_id = str(market.get("id", ""))
                market_name = _translation(market.get("name"))
                for option in market.get("options", []):
                    if not isinstance(option, Mapping):
                        continue
                    prices = option.get("price", [])
                    if not isinstance(prices, list) or not prices:
                        continue
                    price = prices[0]
                    odds = price.get("odds") if isinstance(price, Mapping) else None
                    if not isinstance(odds, (int, float)) or isinstance(odds, bool):
                        continue
                    if not isfinite(float(odds)) or float(odds) <= 1.0:
                        continue
                    quotes.append(
                        BwinQuote(
                            fixture_id=fixture_id,
                            market_id=market_id,
                            option_id=str(option.get("id", "")),
                            decimal_odds=float(odds),
                            market_name=market_name,
                            selection_name=_translation(option.get("name")),
                            is_displayed=bool(market.get("isDisplayed", False) and option.get("isDisplayed", False)),
                            is_open_for_betting=bool(market.get("isOpenForBetting", False) and option.get("isOpenForBetting", False)),
                            received_at=captured,
                        )
                    )
        return tuple(quotes)


def _fixture_id(fixture: Mapping[str, Any]) -> str:
    identifiers = fixture.get("id", [])
    if isinstance(identifiers, list):
        for identifier in identifiers:
            if isinstance(identifier, Mapping):
                full = identifier.get("full")
                entity_id = identifier.get("entityId")
                if isinstance(full, str) and full:
                    return full
                if entity_id is not None:
                    return str(entity_id)
    return ""
