# Implementation status

Statuses: IMPLEMENTED, TESTED, PARTIAL, DESIGNED, BLOCKED, UNVERIFIED.

| Area | Status | Evidence / limitation |
|---|---|---|
| Repository foundation | IMPLEMENTED | Rust workspace, Android project, Python package and CI |
| Rust probability/value | IMPLEMENTED | Odds, overround, no-vig, EV and conservative probability |
| Probability calibration | PARTIAL | Temporal Platt fit and cutoff-enforced prediction; no real sport/market calibration sample or promotion evidence |
| Latency profiling | PARTIAL | p50/p95/p99, max, stale quote and budget breach summaries; no live feed measurements |
| Market de-vigging and CLV | PARTIAL | Proportional, power and Shin methods; multi-source fair probability and CLV primitive; no real sharp-feed validation or measured closing-line dataset |
| In-play position management | PARTIAL | Rust decision policy recommends bounded add, cash-out close, hold or suspend using conservative updated probability, cash-out value, current odds, uncertainty and freshness; not yet connected to event feed, Room/Worker or an authorized cash-out adapter |
| Execution preflight and telemetry | PARTIAL | Re-quote gate, price deterioration, quote age, latency budget, partial-fill and response telemetry contracts; no authorized operator execution adapter |
| Operational survival | PARTIAL | Circuit-breaker primitives and half-edge bootstrap Monte Carlo; durable breaker state, manual re-arm, real telemetry and reconciled dataset pending |
| Rust strategy evaluator | PARTIAL | Eligibility, identity, quote freshness, uncertainty haircut and net-EV ranking; no predictive sport models |
| Rust Android FFI | PARTIAL | JSON contract, JNI bridge and Gradle native build for arm64-v8a/x86_64; device smoke test pending |
| Model registry | PARTIAL | Room v2 immutable model/version identity, explicit approval/revocation, OOS sample/window, Brier/ECE and positive net-yield lower-bound gates; no validated production model registered |
| Prediction provenance | PARTIAL | Room records model/version, event/market/selection, probability uncertainty, feature payload/source IDs/as-of timestamps and quote key; SHA-256 integrity and transactional model/quote/snapshot recheck; no prediction generator or external feature feed |
| Python match diagnostic | PARTIAL | As-of feature filtering, source provenance, stale/future/late exclusion, missing-field and conflict reporting; no provider clients or persistence |
| Bwin Sports API V2 | PARTIAL | Android/Python read-only clients; Android Keystore; Room persistence for sports/events/markets/current odds/snapshots/sync cursor; WorkManager periodic ingestion with backoff; no approved account credentials or real API validation |
| Python decision review | PARTIAL | Evidence-backed multi-label review; not connected to persisted Android PAPER bets |
| Python quantitative metrics | PARTIAL | Brier, log loss, calibration bins and ECE; no real-data calibration evidence |
| Segmented learner | PARTIAL | Reconciled closed records segmented by sport, market, model and version; no persistent training pipeline |
| Risk/portfolio/PAPER | PARTIAL | Kelly, drawdown, risk buckets and temporal stake/loss/streak guards; no durable reservation or persistent breaker |
| Ledger/reconciliation | PARTIAL | Atomic Room stake/settlement ledger plus independent balance, open-stake, per-dimension exposure and orphan reconciliation; mismatches are persisted and trip the PAPER breaker. Device/instrumented migration and concurrency tests remain pending |
| Sports data providers | BLOCKED | No Entain partner approval or credentials; only offline/mocked tests available |
| Android runtime | PARTIAL | Compose shell, WorkManager ingestion and reconciliation, Room model/prediction registry, Rust JNI candidate coordinator and persistent error diagnostics; no validated prediction generator, result feed or continuous PAPER decision worker |
| Continuous PAPER | BLOCKED | Durable reservation, settlement and reconciliation primitives exist, but no validated sport model/prediction generator or verified results adapter is available; automated betting cycle is intentionally not activated |
| Full Bwin bankroll and manual Risk Engine | PARTIAL | Room v5 bankroll baseline and append-only movements; fractional Kelly; transactional 2% single / 5% event / 10% sport / 8% market / 15% bookmaker / 5% explicit risk-group / 20% aggregate caps; rolling 24h/7d loss budgets and four-loss stop; migration/device tests pending |
| Manual execution lifecycle | PARTIAL | Dedicated Room v5 DB; accepted-price/stake gate; non-execution dispositions; atomic manual cash-flow ledger and settlement; ledger reconciliation; persisted won/lost learner observations; conversion, slippage, realized ROI and Brier metrics. Room instrumentation/restart tests and Research sync/OOS remain pending; external outcomes are user-attested, not independently verified |
| LIVE manual recommendation mode | PARTIAL | UI now presents manual LIVE workflow; no automated placement. Actual recommendations remain blocked pending authorized Bwin feed and approved predictive model. Weekend live-money readiness is not established. |

Model approval defaults (500 OOS observations, 30-day OOS window, Brier ≤0.24, ECE ≤0.05 and positive 95% lower net-yield bound) are conservative initial gates, not empirical proof. No model is currently registered or approved. Android Bwin ingestion is not validated against an authorized account or physical device; WorkManager periodic execution is at least 15 minutes, not real-time. No real odds, end-to-end recommendation flow or profitability are claimed.


## LIVE risk and quote preflight (2026-12-31)
- Manual execution carries sport and explicit risk-group identity into Room v4; migration 3→4 maps legacy unknown dimensions to a conservative legacy_unknown bucket, counted against every new sport/risk-group cap.
- Sizing caps exposure by event, sport, market, bookmaker, explicit risk group and total portfolio. It uses 0.25× Kelly and a 2% single-bet cap.
- New stakes are blocked if projected realized-loss budget plus proposed stake exceeds 3% of equity in rolling 24 hours or 6% in seven days, or after four consecutive settled losses. These are conservative initial guardrails, not empirically optimized thresholds.
- Bwin quote ingestion now mirrors each current quote into the manual-execution database before updating the display/research database. The acceptance Room transaction compares the mirrored latest quote's key, event, market, selection, source, open state, exact price and receipt timestamp against the captured evidence, then writes execution, audit event and ledger debit atomically. A changed, closed, stale or mismatched quote is rejected. This closes the previous stale cross-database read path; it still validates the latest persisted provider observation, not guaranteed bookmaker fill. Bookmaker acceptance remains user-attested.
- Instrumented Android tests cover the full v1→v5 manual-ledger migration chain, concurrent risk-group reservations, stale mirrored quote rejection, invalid numeric acceptance and settlement-return invariants. Physical-device validation and prolonged crash/restart soak remain pending.

## Manual bet capture UX (2026-12-31)
- A recommendation exposes a direct `He apostado` action. The confirmation panel requires the user to enter the accepted Bwin odds and stake; it deliberately does not prefill the accepted price from the recommendation.
- The user can cancel without recording an execution. Saving revalidates the accepted price, stake and bankroll limits and writes the execution, audit event and ledger debit atomically.
- A recommendation not taken can be marked with a controlled disposition; no disposition is treated as a placed wager.

## Error diagnostics
- Runtime failures are stored in Room with component, operation, stable error code, severity, retryability, first/last occurrence, occurrence count, correlation ID and optional SHA-256 stack digest.
- Fingerprints deduplicate recurring incidents; safe messages omit provider response bodies and credentials.
- Bwin ingestion exceptions are traced; unresolved incidents are surfaced in the Android runtime panel.
- Paper reconciliation mismatches are critical incidents and automatically trip the persistent PAPER circuit breaker. Resolution is explicit and auditable.


## In-play position management and match alerts (2027-01-01)
- Rust In-Play Decision Engine: bounded add-exposure recommendation, cash-out close recommendation when a valid cash-out quote exists, hold and fail-closed suspend; net costs and uncertainty are included.
- Android Room v7: provider-neutral event-state snapshots, sequence/evidence identity, explicit `modelKind` registry separation, in-play prediction binding to approved model + exact event sequence, and idempotent persisted recommendations for open PAPER positions.
- Bwin scoreboard normalization and a user-started foreground capture service persist timestamped score/phase states and current quotes. Provider/partner access and feed coverage remain unverified against an authorized production account.
- Android notifications are now emitted only for newly persisted, non-duplicate score or phase transitions; minute-only updates and the first observed state do not alert. Classifier unit tests have been added but are not yet CI-verified.
- No approved in-play model artifact or cash-out quote adapter is available. The monitor therefore reports match-state changes only; it does not calculate new in-play probabilities or recommend add/hold/close actions. No live execution.


## External odds → Rust → manual lifecycle integration (31 Dec 2026)

- Android The Odds API adapter now exposes typed EU bookmaker 1X2 observations; the collector can normalize multiple bookmaker sources rather than treating Pinnacle as the only possible reference.
- Canonical matching is exact home/away orientation plus kickoff tolerance against cached Bwin fixtures. Ambiguous, unmatched and incomplete markets are excluded; three outcomes are mapped to Bwin's existing market/selection keys.
- Reference observations are passed transiently into the existing Rust FFI contract. No The Odds API response body or parsed quote snapshot is persisted while retention rights remain unverified.
- The evaluation coordinator is wired into PaperCycleCoordinator: reference collection/mapping → Rust strategy/value/market edge → execution preflight → circuit breaker/risk → atomic internal reservation → reconciliation.
- At least two independent bookmaker sources are required for the exact target event and market. Reference eligibility is false by default until delay/source semantics are independently verified.
- Python research collector emits the same Rust market-quote contract and has tests for complete three-outcome groups and fail-closed eligibility.
- This is integration code, not an operational end-to-end feed: no approved Bwin credentials, no Odds API key/live provider response, no verified latency, no approved prediction model, and no continuous prediction worker. No real opportunity or profitability is claimed.


## Strict 1X2 reference completeness (31 Dec 2026)
- The Rust candidate pipeline now requires exactly three distinct outcomes per independent source before de-vigging the 1X2 market.
- A source that consistently omits the draw (or any other outcome) cannot create an apparently valid two-way reference for a three-way market.
- The generic reference aggregation primitive remains available for explicitly variable-outcome markets; the current SportsPilot candidate pipeline uses the strict three-outcome path.
- Regression tests cover the previously unsafe incomplete-source case and verify that no PAPER reservation or ledger debit occurs.


## Robust multi-source consensus (31 Dec 2026)
- Eligible independent-source fair probabilities are aggregated by median rather than arithmetic mean, reducing sensitivity to one anomalous source.
- Population standard deviation remains exposed as a disagreement/dispersion gate; median consensus does not override the dispersion rejection.
- Regression coverage includes a deliberately extreme third source and verifies that the consensus follows the median.


## Multiclass probability calibration (31 Dec 2026)
- Added deterministic temperature scaling for mutually exclusive outcome vectors, including 1X2 probabilities.
- The fitted scalar temperature preserves the probability simplex and avoids independently calibrated class probabilities that do not sum to one.
- Calibration fitting enforces a pre-decision temporal cutoff, minimum sample size, all-class coverage, finite positive probabilities and normalized rows.
- This is a research primitive only; no calibrated production model is registered or approved, and no recommendation cycle is activated by this change.


## Venue-aware 1X2 baseline (31 Dec 2026)
- Added an interpretable independent-Poisson research baseline using home/away scoring and concession rates with shrinkage to league scoring priors.
- Uses completed fixtures strictly before the decision timestamp; unfinished, same-time and future fixtures are excluded.
- Requires venue-specific history for both teams and returns normalized 1X2 probabilities with training provenance.
- Research primitive only: no fitted production model, OOS evidence, or recommendation activation is claimed.

## Pre-match football forecast research challenger (2027-01-01)
- Added a separate exponential-recency-weighted venue Poisson challenger with configurable half-life, prior shrinkage, fixed maximum history horizon, strict pre-decision filtering and effective sample-size diagnostics.
- The challenger is isolated from the Android recommendation path and does not change the existing research baseline or ModelRegistry approval state.
- Deterministic unit tests cover probability normalization, temporal filtering, venue-history requirements, hyperparameter validation and sensitivity to half-life. These tests are added but not yet CI-verified.
- No walk-forward comparison, calibration, CLV or prospective OOS evidence has been produced. The challenger must not be used to create betting recommendations until those gates are passed.

## Paired Poisson challenger evaluation (2027-01-01)
- Added a paired chronological holdout evaluator that compares the existing venue Poisson baseline and recency-weighted challenger on the exact same fixtures and information sets.
- Reports multiclass Brier, log loss, accuracy and top-label ECE, plus deterministic paired-bootstrap 95% intervals for challenger-minus-baseline deltas.
- Forecast history is restricted to completed matches with provider `lastUpdated` no later than the target kickoff; records without result-availability timestamps are excluded.
- Hyperparameters are fixed inputs, not optimized on the holdout. The report is explicitly probability-only; it does not establish market edge, CLV or profitability.
- Unit tests cover common-sample alignment, chronological holdout, availability filtering and minimum-sample fail-closed behavior. CI is pending.

## CI findings for match alert and research additions (2027-01-01)
- Rust formatting, Clippy and tests passed in runs 53129490513 and 53129494874.
- Python Ruff failed only on import ordering in `test_recency_weighted_poisson.py`; corrected in commit 67103fe. The subsequent paired evaluator and its tests were added after that run and require fresh CI.
- Android CI correctly failed closed because the established debug signing-key cache was absent (`sportspilot-debug-signing-key-v1`). No APK was built or published. The signing key used for the earlier installed APK has not been recovered; a newly generated key must not be presented as an in-place update.

## Match alert context (2027-01-01)
- Match-event notifications now resolve the persisted Bwin fixture JSON by the same normalized event identity and include the provider fixture name when present; missing names fall back to a neutral label.
- No Room schema migration is required: the DAO adds a read-only lookup over the existing fixtures table.
- Score/phase transition classification remains fail-closed and duplicate state observations do not emit alerts.


## Explicitly embargoed LaLiga retrospective diagnostic (2027-01-01)
- Added a separate retrospective evaluator for the CC0 OpenFootball archive. It assigns an explicitly assumed result-availability time of match kickoff + a configurable embargo (default 48 hours) before constructing each historical information set.
- The assumed timestamp is a sensitivity/robustness proxy only. OpenFootball does not supply result-publication timestamps; the report labels itself `retrospective_embargo_proxy_probability_diagnostic_not_point_in_time` and cannot satisfy strict point-in-time validation or model-approval gates.
- Added a JSONL archive loader and `sportspilot-retrospective-report` CLI. CI now downloads completed LaLiga seasons 2012-13 through 2025-26, builds the archive, runs the paired 1X2 Poisson diagnostic with a 48-hour embargo and 30% chronological holdout, and publishes the JSON report as an artifact.
- Reported metrics remain probability-only (Brier, log loss, accuracy, top-label ECE and paired bootstrap intervals). No historical odds are present, so no market edge, CLV, ROI or profitability is inferred.
- The CLI and CI run are newly added and remain unverified until the new workflow completes. The challenger remains research-only; no Android recommendation path or model registry approval is changed.


## Multi-league data and model isolation (2027-01-01)
- Generalized the Python football-data.org read-only client to route standings and match requests by explicit competition code; LaLiga `PD` remains the backwards-compatible default.
- Competition codes are validated before URL construction. The existing sliding-window request budget remains enforced per client instance; callers should share one client per token to avoid accidental budget multiplication.
- Recency-weighted Poisson prediction now carries the competition code in its model identity (`...:<CODE>`) so research outputs from separate leagues cannot silently share a model cohort identifier.
- Initial candidates for adapter verification: `PD` (LaLiga), `PL` (Premier League), `BL1` (Bundesliga), `SA` (Serie A), `FL1` (Ligue 1), `DED` (Eredivisie). Code support does not assert free-tier entitlement or current API coverage; each competition must pass an authenticated read-only availability check before it is enabled in the app.
- No cross-league training, parameter pooling, or recommendation activation is authorized by this change. Calibration and chronological holdout remain separate by competition and market.
- Tests added for competition routing and malformed code rejection. Full CI is pending; no live provider coverage or multi-league APK integration is claimed.


## Competition-isolated data and evaluation (2027-01-01)
- Added a static registry for the 12 competitions listed on football-data.org Free Tier. The five other major European leagues and Eredivisie are included; provider pages state 10 requests/minute and delayed scores/schedules. This is a declared plan list, not proof of token authorization or current season coverage.
- `MatchResult` now carries `competition_code` provenance (backwards-compatible default `PD`). The API client accepts per-request competition codes while sharing one token-wide in-process request budget, and stamps every fetched match with its actual code; OpenFootball LaLiga archive stamps `PD`; JSONL loader preserves the code.
- Baseline/challenger evaluation now filters both targets and training history by exact competition code and emits competition-specific model IDs. The retrospective evaluator also accepts an explicit competition code.
- No pooled cross-league history, model weights, calibration bins or learner cohorts. The new regression test duplicates the same synthetic season under `PD` and `PL` and verifies independent evaluation routing.
- Free tier has no odds endpoint entitlement on the published plan; current season-only historical depth and delayed feeds are insufficient for a historical market-edge claim. Odds must come from a separately authorized free source and be timestamped.
- Multi-league provider wiring and registry are research/data-layer only; Android UI, production recommendations and APK are not yet connected. Full CI is pending.


## Multi-league current odds and edge coverage (2027-01-01)
- The Odds API sport keys are registered for the six priority competitions: LaLiga `soccer_spain_la_liga`, Premier League `soccer_epl`, Bundesliga `soccer_germany_bundesliga`, Serie A `soccer_italy_serie_a`, Ligue 1 `soccer_france_ligue_one`, Eredivisie `soccer_netherlands_eredivisie`.
- The collector default league list now targets those six competitions; explicit environment override remains possible. Its existing quota probe, reserve credits, quote freshness checks, exact event matching, no-vig normalization, source independence and explicit retention permission remain in force.
- The Odds API publishes 500 free credits/month for current odds across sports and bookmakers; historical odds are paid-only. A one-region, one-market (1X2) poll is the economical starting point. Credit use still depends on markets × regions and must be measured from response headers.
- The free football-data.org tier supplies delayed fixtures/results/tables for the 12 registered competitions at 10 calls/minute; it does not supply betting odds. Its current-season data cannot substitute for a long historical market dataset.
- Six-league odds and information routing is implemented in Python research/collector configuration, not yet connected to Android's visible opportunity list. No odds API key, authenticated league coverage, Bwin match identity coverage or two-source independent eligible quotes have been verified in this environment.
- Consequently no cross-league market edge, CLV or profitability claim is made. Until odds and team data are observed with timestamps, output remains research-only; no automatic recommendation promotion.


## Android multi-league data and reference consensus (2027-01-01)
- Added one Kotlin competition registry for six priority leagues (PD, PL, BL1, SA, FL1, DED) with distinct football-data.org codes and The Odds API sport keys.
- Android football-data client now fetches standings and fixtures/results for any registered league and stores competition provenance in fixture JSON and Room sportId. Existing LaLiga fixture IDs remain stable; non-PD IDs are namespaced by competition.
- Settings now offers a manual six-league sync. It performs two football-data.org calls per league and waits 15.5 seconds between league batches, keeping the 12-call run under the published 10 requests/minute free-tier limit. Per-league 403/429 failures are reported without silently falling back to another competition. No automatic polling added.
- Android Poisson research context filters target and training rows by exact competition and sportId, uses a league-specific model ID, and rejects cross-competition targets/history.
- Opportunities scanner now selects one of the six leagues, queries The Odds API EU region + h2h once per selected league (one credit), and normalizes multiple bookmaker prices. A new consensus engine requires at least two fresh, complete bookmakers, max 120s quote age and max 30s timestamp skew; fair probabilities are calculated per bookmaker and aggregated by median, with best reference price displayed separately.
- The Odds API key remains encrypted with Android Keystore. No automatic odds polling, retries or raw odds persistence. The free 500-credit quota and local 50-credit reserve remain in force. One full six-league reference sweep costs up to 6 credits; actual empty responses may cost zero per provider policy.
- Reference bookmakers from one aggregator are not independent data vendors. The consensus is a market benchmark only; it is not Bwin's executable price. Feed delay semantics and Bwin quote publication timestamps/liquidity remain unverified. No +EV or LIVE recommendation is authorized.
- This is source-level implementation only until Android unit tests, Gradle build and full CI complete. APK not built or published from this change.


## Retrospective archive diagnostics (2027-01-01)
- The OpenFootball parser now quarantines invalid calendar headers rather than coercing impossible dates. In the 2019-20 source, "Sat Feb 29" is invalid for that season and was skipped; the archive report lists invalid headers for audit.
- Latest completed research pipeline run built 4,867 source match rows, obtained 4,664 common baseline/challenger predictions, and used a 1,399-match chronological holdout with an explicitly assumed 48-hour availability embargo. This remains a retrospective proxy, not strict point-in-time validation, because the archive has no result-publication timestamps.
- Ruff and all 119 Python tests passed on the pipeline run. The report generation step succeeded, but artifact publication initially failed because the workflow passed a literal $RUNNER_TEMP path to upload-artifact; the workflow path is corrected to use runner.temp and is awaiting a fresh run.
- No Brier/log-loss comparison or profitability claim is promoted from this run until the report artifact is successfully published and inspected.
