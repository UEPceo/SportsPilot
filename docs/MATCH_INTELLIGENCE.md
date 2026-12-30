# Match intelligence and source registry

## Purpose
Build timestamped, source-attributed diagnostics for each event. Match intelligence is a feature store with provenance, not an untraceable narrative. Each feature retains provider, provider record ID, observed-at, received-at, valid interval, event-mapping confidence, licence/terms and raw-payload reference.

## Diagnostic feature groups
- Event identity: competition, season, round, venue, scheduled start and participant IDs.
- Performance: recent results, home/away splits, goals/points, shots, expected goals where licensed, possession and opponent strength.
- Availability: confirmed/probable lineups, injuries, suspensions and publication time.
- Context: rest days, travel, fixture congestion, standings incentives, neutral venue and competition format.
- Conditions: venue coordinates and kickoff-aligned weather forecast (wind, precipitation, temperature).
- Market: bookmaker odds, market status, spreads/totals/handicaps, quote timestamp, opening/current/closing price where licensed.
- Data quality: missingness, source conflicts, stale observations, mapping confidence and coverage.

## Candidate sources (not yet connected)
- football-data.org API v4: fixtures, results, standings, teams and scorers for supported competitions. Coverage is plan-dependent; null fields and request throttling must be handled. Docs: https://www.football-data.org/documentation/api and https://docs.football-data.org/general/v4/policies.html
- OpenLigaDB: optional secondary football fixtures/results source where coverage and completeness are independently verified.
- Official competition, federation and club channels: authoritative schedules, disciplinary decisions, lineups and announcements. Use published feeds/APIs or permitted access only.
- Open-Meteo: kickoff-aligned forecast and historical weather context. Data is CC BY 4.0 with attribution; hosted free API is for non-commercial use, so commercial use or higher volumes require a suitable plan/permission. Historical reanalysis is not the forecast known before kickoff.
- Licensed odds provider: required for current and historical prices, market status and closing-line data. TheOddsAPI is a candidate, but its published 2026-07 free tier is limited to NBA/MLB moneylines and 25 requests/day; it is not an all-sports solution. Verify current coverage, pricing, archive and terms before integration.
- Add sport-specific providers behind the same adapter contract only after coverage, freshness, legal terms, quotas and cost review.

## Adapter contract
Expose sport/competition/market capabilities, authentication, rate limits, quota accounting, retry/backoff, ETag/cache behavior, source timestamps, update cadence, historical depth, licensing/retention rights and failure semantics. Preserve raw payloads append-only and normalize provider-neutral IDs without discarding source IDs.

## Temporal integrity and leakage controls
Store source-published, provider-updated, fetched and event times separately. A feature is eligible only if it was available at prediction time. Late lineups cannot be backfilled into earlier snapshots. Store weather forecast run/init time, not just eventual observed weather. Replay the information set and odds actually available at each historical decision timestamp. Resolve conflicting sources explicitly; stale or missing critical features reduce eligibility or block a diagnostic.

## Diagnostic output
Expose forecast summary, key evidence and source/time, model probabilities/calibration, market-implied/no-vig probabilities, conservative net edge, uncertainty, freshness/coverage, conflicts, missing critical fields and abstention reason. Distinguish verified facts, provider estimates and model inference.
