# Bwin Sports API integration

## Verified integration path

SportsPilot targets the official Entain Sports API for Bwin Spain:

- Base origin: https://sportsapi.bwin.es
- REST API V2, read-only GET endpoints.
- Sports: GET /offer/api/{country}/sports
- Competitions: GET /offer/api/{sportId}/{country}/competitions
- Fixtures + markets/options/prices: GET /offer/api/{sportId}/{country}/fixtures
- Fixture index and scoreboards are also documented.
- Country defaults to es; sport IDs and actual coverage must be discovered from the approved account's API response.

Official documentation:
- Introduction: https://sportsapi.bwin.es/articles/intro.html
- API reference: https://sportsapi.bwin.es/restapi/swagger.html
- Partner approval: https://sportsapi.bwin.es/articles/getinvolved.html
- Technical terms: https://sportsapi.bwin.es/restapi/termsofuse.html
- Token renewal: https://sportsapi.bwin.es/restapi/tokenrenewal.html

## Access is a hard prerequisite

The API is not an anonymous public feed. Entain requires partner registration, legal review and approval. It then issues an AccessId and AccessIdToken. Do not test endpoints with guessed credentials, browser sessions, cookies, scraped website responses or any bypass.

Before activation, the account owner must obtain written approval covering SportsPilot's intended personal/research/PAPER use and data storage/retention. The published API terms prohibit copying/reproducing API information without prior written permission. If the partner agreement does not permit the intended use, keep this connector disabled.

Contact published by Entain: support@entainpartners.com.

## Client configuration

The Python read-only client is sportspilot_research.bwin.BwinSportsApi. It reads configuration from environment variables:

- SPORTSPILOT_BWIN_BASE_URL (default https://sportsapi.bwin.es)
- SPORTSPILOT_BWIN_ACCESS_ID
- SPORTSPILOT_BWIN_ACCESS_ID_TOKEN
- SPORTSPILOT_BWIN_COUNTRY (default es)
- SPORTSPILOT_BWIN_LANGUAGE (default es)
- SPORTSPILOT_BWIN_TIMEOUT_SECONDS (default 10)
- SPORTSPILOT_BWIN_AUTHORIZED=true only after written approval and terms review.

The Android app now provides a Bwin setup card. It stores AccessId and AccessIdToken encrypted with AES-GCM using an Android Keystore key, and requires an explicit confirmation that written Entain approval covers the intended use. The Android client persists sports, fixtures, markets, current selections and quote snapshots in Room. WorkManager runs a periodic sync (minimum 15-minute interval), supports a manual one-shot sync, persists continuation cursors per sport and retries transient failures with exponential backoff. The Python research client remains separately configurable via environment variables. Never commit credentials, put them in logs or test fixtures, or send them to a third-party proxy.

## Operational constraints implemented

The client:
- Uses only HTTPS GET requests and the official Bwin Spain API origin.
- Sends the documented AccessId and AccessIdToken authorization headers.
- Fails closed unless explicit partner approval and both credentials are configured.
- Enforces one concurrent request session per endpoint + sport ID.
- Enforces minimum 2-second spacing for fixtures and scoreboards; 1-second for sports and competitions.
- Validates continuation URLs remain on the configured Bwin origin and under /offer/api/.
- Preserves full/delta response semantics; applies deltas to an in-memory cache and replaces the cache on Full responses.
- Returns the provider's next URL for the next poll; callers must use it from the second request onward.
- Does not invent a provider quote timestamp. The API schema exposes fixture start/cut-off times but not an explicit per-price publication timestamp. Received-at time is recorded separately, so historical CLV/backtesting cannot pretend that receive time is the bookmaker's quote-origin time.
- Does not place bets, generate betslip submissions or invoke account execution APIs.

Entain's published technical rules require caching Fixtures, FixtureIndex and Scoreboards, a minimum 2-second polling interval per sport + language for those endpoints, one parallel session per unique sport ID per endpoint, and the next continuation cursor from the response. A first request may omit since; subsequent calls must use next. The API returns Full snapshots or Delta updates; Full snapshots replace the cache and Delta updates upsert items.

## Important limitations

1. No live feed is active yet. No partner approval or account-issued credentials are present in SportsPilot. A successful build or mock transport test is not a successful Bwin connection.
2. Data use is conditional. Entain's public documentation states that approved registration is required and prohibits reproducing API data without prior written permission. Confirm whether private display, research, persistence, backtesting and PAPER use are all covered before storing or redistributing responses.
3. Quote freshness. The documented fixture response includes decimal prices but no explicit quote timestamp. Received-at time is suitable for live observation provenance, not proof of when the bookmaker last changed the price. Do not use these records as historical snapshots before their actual capture time.
4. Coverage. Sports and competitions must be discovered from the approved API response. All sports/markets is a product scope, not a guarantee of provider coverage.
5. No execution API. This adapter is read-only. LIVE remains blocked; manual bookmaker placement is separate.

## Activation checklist

- [ ] Entain partner application accepted in writing.
- [ ] Written approval explicitly covers SportsPilot personal/research/PAPER use, storage duration and display.
- [ ] Account-specific AccessId and AccessIdToken issued.
- [ ] Credentials installed into a secure secret store, not source control.
- [ ] Verify authorized request for sports list and store provider response only as permitted.
- [ ] Discover actual sports/competitions/markets and document coverage gaps.
- [x] Integrate Room persistence for normalized events, markets, current odds, quote snapshots and per-sport continuation state.
- [ ] Validate pagination and Full/Delta semantics against an approved account; verify the exact provider response schema.
- [ ] Add low-latency foreground ingestion and operational latency/coverage metrics.
- [ ] Run low-rate canary within provider polling rules and monitor 401/403/429/5xx.
- [ ] Only after data and legal gates pass, connect quotes to PAPER evaluation.

LIVE is deliberately unavailable in this integration.
