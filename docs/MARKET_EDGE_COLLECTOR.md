# Pre-match Bwin vs multi-bookmaker reference market-edge collector

## Research question
Test whether Bwin Spain pre-match football 1X2 prices deviate from a multi-bookmaker EU reference consensus enough to produce net EV after the configured commission. The collector is read-only and has no betting, order-placement, browser-automation, or live-key code path.

## Architecture
- research/sportspilot_research/market_edge_collector.py: config, immutable evidence store, exact event matching, no-vig reference, EV, signal gates, CLV and event-cluster bootstrap.
- Existing sportspilot_research.bwin.BwinSportsApi: authorized, read-only Entain Sports API client.
- OddsApiClient: read-only The Odds API v4 client; API key sent in x-api-key header.
- SQLite WAL + FULL synchronous mode. Raw observations are insert-only; SQL triggers reject update/delete. A duplicate observation hash is ignored.

## Hard gates
- Configure 1–6 registered soccer league keys in SPORTSPILOT_SOCCER_LEAGUES; Android exposes PD, PL, BL1, SA, FL1 and DED.
- Bwin raw response persistence is disabled unless SPORTSPILOT_BWIN_STORAGE_PERMISSION=true. This is intentionally separate from API authorization: Entain's public technical terms require partner approval and prohibit reproducing/copying API information without prior written permission. Obtain written permission specifically covering retention of raw and normalized observations before enabling.
- The Odds API returns EU-region bookmakers per selected league. Pinnacle may be present but is not assumed; the current Android scanner forms a per-bookmaker 1X2 consensus from the actual response. Free-plan availability varies by sport/bookmaker. Exact source delay semantics remain NO VERIFICADO; raw and parsed provider quotes are not persisted by default.
- Bwin's documented sportsbook fixtures expose markets/options/prices and open/closed state. Exchange-style back/lay depth and traded/available volume are NO VERIFICADO; the collector stores these as null and will not emit a signal when required liquidity is unknown.
- The Odds API bookmaker last_update is captured as provider timestamp; Bwin's documented fixture/price schema does not establish a reliable quote-publication timestamp. Missing provider timestamps fail the strict signal gate.
- No signal unless both sources are fresh, timestamped, aligned, open, before kickoff, and Bwin available volume meets the configured minimum. A missing/unknown value is not imputed.
- Event matching uses exact normalized competition/team identities and a kickoff tolerance. Anything else enters manual review; fuzzy matching never assigns a canonical event.
- Android research scanner requires at least two fresh, complete bookmakers, removes margin per bookmaker with a power method, takes the median fair probability by outcome, and shows the best reference price separately. This consensus is from one aggregator vendor and is not two independent data vendors. Commission is applied only in EV = p*(odds-1)*(1-c) - (1-p).
- CLV is computed after the event against the last valid reference observation received before kickoff. Closing data is never read by signal generation.
- One signal per canonical event and selection, enforced by a unique database constraint.

## Environment
- SPORTSPILOT_BWIN_AUTHORIZED=true
- SPORTSPILOT_BWIN_STORAGE_PERMISSION=true only after express written Entain approval for data retention
- SPORTSPILOT_BWIN_ACCESS_ID, SPORTSPILOT_BWIN_ACCESS_ID_TOKEN
- SPORTSPILOT_ODDS_API_KEY
- SPORTSPILOT_SOCCER_LEAGUES (1–6 comma-separated The Odds API soccer keys)
- SPORTSPILOT_BWIN_COMMISSION (default 0; must be set to the actual applicable rate)
- SPORTSPILOT_MIN_LIQUIDITY (default 100; currency/units must be confirmed)
- SPORTSPILOT_COLLECTOR_DB

## Verified provider facts (checked 2026-12-31)
| Topic | Bwin Entain Sports API | The Odds API |
|---|---|---|
| Access | Partner registration, Legal approval and individual Access ID/Token required | API key subscription |
| API type | REST GET endpoints; fixtures contain markets/options/prices | REST v4 JSON |
| Refresh / delay | Fixtures refresh interval 2 s; minimum poll interval 2 s per sport+language | Pinnacle is listed under EU and may be delayed; exact delay NO VERIFICADO |
| Limits | 200 requests / 5 s per Access ID; one parallel session per endpoint/sport; since required after first call; cache fixtures/index/scoreboards | 1 credit per region per market for current odds; historical odds 10 credits per region per market |
| Timestamps | Fixture start/cutoff and price timestamp fields need schema-level verification; publication timestamp NO VERIFICADO | bookmaker last_update in response; source timestamp semantics beyond this field NO VERIFICADO |
| Liquidity | Back/lay and available volume NO VERIFICADO for sportsbook feed | No order-book depth/available stake in documented odds schema |
| Retention | Express prior written permission to reproduce/copy API information; raw retention right NO VERIFICADO until confirmed in writing | Terms permit indefinite storage and derived research values |
| Price | API partner/commercial terms NO VERIFICADO | Public plans observed: 500 credits/month free; 20k $30/month; 100k $59/month; 5m $119/month; 15m $249/month (USD, subject to change) |

## Statistical report requirements
Daily report must include event/league coverage, expected vs received snapshots, data gaps, manual-match queue, signals, observed liquidity coverage, API credits, CLV and event-cluster bootstrap confidence interval. A signal count of zero caused by missing timestamp/liquidity permission must be reported as a data limitation, not evidence that the hypothesis is false.

## Not yet production-ready
This commit establishes the evidence model and quantitative gates. It does not claim that a 24/7 service, authenticated Bwin feed, Pinnacle latency characterization, volume measurement, complete CLV pipeline, or profitability result is operational. Those require authorized credentials, written retention rights, and measured provider data.


## Free-tier quota and retention hardening (31 Dec 2026)

The Odds API client now fails closed until it has refreshed quota state from the documented free `/v4/sports` endpoint. It reads `x-requests-remaining`, then permits one Pinnacle + 1X2 odds request only when the request can preserve a configurable reserve (default: 50 credits). A successful odds response refreshes the remaining-credit snapshot. If the request times out, returns an authorization/rate-limit error, or omits quota headers, further odds calls are blocked until the free quota endpoint is checked again. The API key is sent in the `x-api-key` header and never placed in the URL. The client also bounds response size and accepts only configured soccer league keys.

The 50-credit reserve is a local safety margin, not an increase to the provider's 500-credit Starter quota. It leaves at most 450 credits available to this collector after a fresh quota check. The EU-region request can return multiple bookmakers in one call; the pipeline counts each returned bookmaker as a distinct source and never synthesizes a second source from Pinnacle. Other uses of the same key are reflected when the provider returns the authoritative remaining-credit header. No automatic retries are performed for odds requests because a timeout may occur after credits were consumed.

Raw payload retention for The Odds API is disabled by default until the account's applicable retention terms are verified. Bwin raw storage remains disabled until express written permission is obtained. Enabling either storage permission must be an explicit, documented decision; no raw response is written merely because it was fetched. API usage metadata can be recorded separately without storing response bodies.

The client and these controls have deterministic mocked tests only. They do not prove that the account's free plan includes Pinnacle, nor that any selected league/bookmaker is actually returned. That can only be verified with the user's API key and a deliberately budgeted live request.

## End-to-end integration boundary (31 Dec 2026)

The five runtime stages now share one canonical contract instead of operating as disconnected prototypes:

1. **Collection:** Android can request EU 1X2 markets across returned bookmakers with one region/market request, while the Python research collector normalizes the same provider observations. The API key remains in Android Keystore or a process environment variable; neither implementation writes it to logs or URLs.
2. **Canonical identity:** the Android adapter matches provider events to cached Bwin fixtures using exact normalized home/away orientation and kickoff within 90 minutes. Zero or multiple matches are rejected. It maps all three 1X2 outcomes to the existing Bwin market and selection identifiers; incomplete or ambiguous markets are excluded.
3. **Market reference:** each returned bookmaker remains a separate source. Rust requires at least two independent, complete, fresh source groups with the same three outcome keys and enforces reference dispersion. The Odds API market update timestamp is used as the provider timestamp; receipt time is recorded separately.
4. **Value, execution and risk:** transient normalized quotes enter the existing Rust FFI MarketQuoteInput contract. Rust runs conservative probability/net EV, market edge, source count/dispersion, price deterioration, quote freshness, request latency, circuit breaker and fractional-Kelly sizing. The Room reservation remains transactional and idempotent.
5. **Manual execution and learning:** only an approved internal decision can be presented for the user's manual acceptance. The user records actual accepted odds/stake; settlement is recorded separately and produces learner observations. No bookmaker placement is automated.

### Fail-closed constraints

- The external quote bridge is transient. It does not persist The Odds API raw responses or parsed quote snapshots while retention rights remain unverified.
- Reference eligibility defaults to false. It can only be promoted after delay and source semantics have been independently characterized; an API timestamp alone does not prove that the underlying bookmaker price is real-time.
- At least two distinct bookmaker sources must be present for the exact target event and market. A single Pinnacle source is insufficient; the system never duplicates one bookmaker under synthetic source IDs.
- Bwin fixtures and executable prices still require authorized Entain partner credentials and written approval. The Odds API reference feed is not a substitute for Bwin's actual executable price.
- The pipeline is callable from PaperCycleCoordinator, but no automatic prediction generator/model worker exists. No continuous recommendation stream is claimed.
- Bwin sportsbook volume/liquidity is not exposed by the documented feed. Any workflow that requires a volume threshold remains blocked unless an authorized, reliable liquidity measure is supplied.
- No live API call, real provider mapping, real recommendation or profitability result has been verified. CI and provider access remain separate acceptance gates.

The Python collector exposes a serializer matching the Rust FFI fields (source_id, event_id, market_key, selection_key, decimal odds, provider/receipt timestamps, availability and eligibility). This is a shared contract, not a second operational source of truth. Research observations are not silently promoted into Android runtime state.


## Android six-league wiring (1 Jan 2027)

The Android app now shares a six-league registry across football-data.org and The Odds API:
- PD / soccer_spain_la_liga
- PL / soccer_epl
- BL1 / soccer_germany_bundesliga
- SA / soccer_italy_serie_a
- FL1 / soccer_france_ligue_one
- DED / soccer_netherlands_eredivisie

Settings can manually refresh standings and fixtures for all six competitions. Each competition costs two football-data.org calls and the UI spaces league batches by 15.5 seconds to respect the published free-tier 10 calls/minute limit. A complete run takes about 78 seconds, and partial 403/429 failures are retained in the status instead of being hidden.

The opportunity scanner is league-selectable and fetches The Odds API EU-region h2h markets for the selected league in one request (one credit). It computes a median no-vig probability across at least two complete fresh bookmaker quotes (maximum age 120 seconds; maximum timestamp skew 30 seconds), and separately shows the best reference price. This is a market-disagreement diagnostic, not executable Bwin EV. The Odds API free allowance is 500 credits/month; the app's local 50-credit reserve is unchanged. No background odds polling is enabled.

The free-tier The Odds API feed's delay and rights for each underlying bookmaker must be verified before any source can be promoted to a live reference. Multiple bookmakers returned by one aggregator are not independent data vendors. Bwin execution quotes still require authorized Entain access, reliable provider timestamps and a verified executable price. No LIVE recommendation is enabled by this research scanner.
