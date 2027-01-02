# Mega Fire Blaze Roulette module

This feature is scoped to the Mega Fire Blaze Roulette table at Bwin. It is an observational/research tool, not an automated betting system.

## Current implementation

- Deterministic Rust analysis for a 37-pocket European wheel.
- Persistent local SQLite spin log, including winning pocket, Fire numbers, timestamp, source, confidence and confirmation state.
- Confirmed observations only enter the frequency and chi-square analysis. Invalid pockets are rejected.
- Per-pocket counts, observed rates, Wilson intervals, standardized deviations and an exploratory chi-square goodness-of-fit p-value.
- Base straight-up expected return uses the published 29:1 payout and is explicitly labelled as excluding Fire feature bonuses.
- Android MediaProjection capture after explicit per-session system consent, using one virtual display (required on Android 14+) feeding both on-device OCR and an H.264/MP4 encoder.
- On-device ML Kit OCR is tuned to the supplied Bwin screenshots: it reads the bottom horizontal history strip (leftmost item = newest settled result, then older results left-to-right) and the large Fire reveal glyphs in the upper central video panel. It uses normalized screen regions and element bounding boxes rather than generic text labels. The newest result, ordered history signature and Fire candidates are exposed for operator confirmation.
- Optional system overlay refreshes the confirmed frequency leaders and current OCR candidate, with a clear non-prediction warning.
- Manual result entry and Fire-number entry remain available for validated data collection.
- Deterministic 1,000-spin null simulation exposed through Rust/JNI and the Android Mega Fire screen. It generates uniform independent winning pockets, samples 2–3 Fire numbers per spin without replacement, uses a 100-spin warm-up, then evaluates a five-number historical-frequency selection using only prior outcomes. It reports winner hit rate, Wilson 95% interval, exact random-selection baseline, Fire coverage rate and its exact random baseline. Seed is fixed for reproducibility.

## Statistical interpretation

For a fair 37-pocket wheel, each pocket has probability 1/37 on every spin. Historical frequency rankings do not alter the next-spin probability. A chi-square p-value is exploratory: repeated rolling-window tests require multiplicity correction, and any claimed wheel bias requires a pre-registered hypothesis, a sufficiently large independent sample, and prospective/out-of-sample validation.

The straight-up net EV at 29:1, excluding Fire bonuses, is 30/37 - 1 = -7/37 (approximately -18.92%). The simulation's 2–3 Fire numbers per spin are a configurable test assumption inferred from the sample screenshots, not an asserted Bwin rule; the exact Fire generation and payout model still need official game rules. Do not use this as the full Mega Fire game EV: the Fire feature and its bonus payout distribution must be modelled separately from the base wheel.

## Known gaps / acceptance gates

- OCR region coordinates are calibrated from the three supplied 709×1536 Bwin screenshots. The bottom history strip is read at approximately 80.5–87.5% of screen height; the newest item is the leftmost number. The screenshots show (a) history starting `28, 9, 35, 12, 26, 35, 25, 31, 15, 33, 12`; (b) a Fire reveal `21, 22` while that prior history is still displayed; and (c) a settled result `14` with Fire reveal `20, 14, 31` and history starting `14, 28, 9, 35, 12, 26, 35, 25, 31, 15, 33`. The parser now baselines the existing history and only publishes a new result when the history signature changes, preventing the old latest number from being paired with a mid-spin Fire reveal. Fire candidates are read from large glyphs in the upper central reveal panel. Browser zoom, orientation, display scaling, or a Bwin UI redesign can shift these regions; physical-device validation remains required.
- OCR candidates remain pending until user confirmation; fully automatic acceptance is intentionally not enabled because false positives would corrupt the sample.
- Fire-feature event and multiplier capture are not yet modelled as a complete payout ledger. The base straight-up EV is not a full-game EV.
- Recording/overlay must be validated on the target Samsung device and against Bwin's actual in-app/browser rendering. Protected surfaces may appear black or be omitted by Android.
- The MP4 currently resides in SportsPilot's app-private external files directory. Export/share UX is a follow-up.
- No number is labelled as having an increased future probability based on a hot/cold streak.
- The 1,000-spin simulation is a synthetic null benchmark, not a real-world predictive validation. It cannot establish a betting edge; its purpose is regression testing and measuring whether a historical-frequency heuristic beats its random baseline under a fair-wheel null.

## Android permissions and lifecycle

MediaProjection requires Android's per-session consent and a foreground service of type `mediaProjection`. The user can stop capture through the persistent notification or Android's system projection controls. Overlay display separately requires the user-granted `SYSTEM_ALERT_WINDOW` special access. Capture and overlay are optional and can run without automatic betting or remote transmission.


## Simulation benchmark protocol (v2)
The simulation now supports a rolling lookback window. Each evaluated spin's candidate set is selected using only outcomes available before that spin; after evaluation, the new winner is added and the oldest observation is removed when the configured window is exceeded. This prevents look-ahead leakage.

The Android comparison panel evaluates 25 configurations: pick counts 1, 3, 5, 7 and 10 crossed with windows 25, 50, 100, 250 and 500. Each configuration runs 100 warm-up spins and 1,000 evaluated spins with the same deterministic seed, so candidate configurations see the same synthetic winner/Fire sequence (paired comparison). Results must be compared to each configuration's own random baseline, not to raw hit rates across different pick counts. This remains a single-seed exploratory comparison; robust conclusions require multiple independent seeds and untouched holdout sequences.

The simulator is a null model. A historical-frequency strategy should not deliver stable out-of-sample lift on independent uniform outcomes. A higher observed rate in one 1,000-spin run can be ordinary sampling noise; use Wilson intervals and independent seeds before changing the production selector.


## Bias-search protocol (prospective)
The null benchmark is not evidence about the real Bwin wheel. Real-world bias screening uses only confirmed, deduplicated observations from the same table/session identity and preserves chronological order. Do not mix tables, game variants, sessions with unknown resets, OCR candidates, or unconfirmed outcomes.

The current global Pearson chi-square screen is only reported when every expected pocket count is at least five (at least 185 confirmed spins for 37 pockets). Its p-value is exploratory: it does not identify a predictive pocket and does not correct for repeated looks at the data. A low p-value in a repeatedly inspected rolling sample is not sufficient to bet.

Pre-register a fixed discovery batch and a separate confirmation batch before examining results. Screen the discovery batch once; if it suggests non-uniformity, freeze the candidate hypothesis and test it on a later untouched batch. Require effect size, uncertainty, operational stability and prospective replication. Do not rank 37 pockets and then report the most extreme one without multiplicity correction. Never use the same sample both to discover and confirm a bias.

The UI must continue to label frequency leaders as descriptive. No number is promoted to a suggested bet from historical counts alone. An exploitable bias claim requires a persistent, independently replicated physical/mechanical or RNG deviation and a complete net-payoff model including the Fire rules, stake limits and all costs.


## Data integrity and session isolation (v3)
- SQLite schema v2 adds a session identifier and a unique event key. Re-confirming the same OCR event in the same capture session is ignored rather than counted twice.
- Existing v1 databases are migrated in place: prior records receive the `legacy` session label and stable legacy event keys. No user data is intentionally discarded.
- A capture session receives a fresh local session identifier when MediaProjection starts. OCR-confirmed records carry that identifier.
- The current analysis selects the most recently recorded session and does not pool counts across different capture sessions. Manual records use the `manual` session label.
- Session isolation is essential: mixing different tables, game variants or sessions can manufacture apparent non-uniformity. A future UI step should let the operator explicitly choose a session before analysis; current default is latest session only.


## Edge-screen engine (v4)
The Rust analysis now performs a chronological 50/50 discovery/holdout split over confirmed observations. It selects exactly one candidate pocket using the discovery half, freezes that candidate, and evaluates it once on the later holdout half. It reports the holdout hit rate, Wilson 95% interval and conservative straight-up EV lower bound at 29:1. The gross break-even probability is 1/30 (3.333...%); a candidate's holdout lower confidence bound must exceed this threshold before it can even be labelled for prospective replication. The screen requires at least 500 discovery spins and 1,000 holdout spins.

This is deliberately not a bet recommendation. A chronological split within a recorded history is vulnerable to session changes, repeated analysis and non-stationarity. Even a positive holdout screen remains `candidate_requires_prospective_replication`, with `actionable=false`. Before any recommendation can be enabled, the frozen candidate must pass a pre-registered prospective replication on later untouched spins from the same verified table/game configuration, with a complete and official Fire-feature payout model and positive conservative net EV after all costs. Otherwise the engine returns `no_bet_insufficient_evidence`.

The UI displays the frozen candidate, discovery/holdout sample sizes, holdout hit rate, Wilson lower bound, conservative base-game EV and explicit non-actionable status. It does not convert the historically hottest number into a suggested bet.


## Data integrity hardening (SQLite v3)
- Manual entries now carry an explicit manual-session identifier. The operator can start a new session; analysis and overlay leaders remain scoped to the latest session.
- SQLite v3 adds `fire_confirmed` independently from winner confirmation. An OCR frame with no Fire numbers detected is retained as unknown Fire evidence, not silently counted as a confirmed zero-Fire observation.
- Fire OCR values can be reviewed and corrected before the operator confirms the winning pocket. The Rust analysis counts Fire observations only when this independent evidence flag is true.
- Migration v2→v3 defaults historical Fire evidence to unverified because prior schema versions did not preserve whether an empty Fire list meant “none” or “not detected”. Winner history is preserved.
- Instrumentation coverage verifies v2→v3 migration, preservation of old spins, the new Fire evidence flag, and session-scoped export.

## Fire ranking: multiple-comparison control (v5)
The per-pocket Fire incidence report now exposes both ordinary Wilson 95% intervals and Bonferroni-adjusted family-wise intervals across all 37 pockets. The adjusted intervals are deliberately wider and reduce the chance of mistaking the largest of 37 noisy estimates for a real effect. Ranking remains exploratory; the intervals do not establish temporal predictability, causal wheel bias or positive net EV. Any candidate must be frozen before prospective collection and tested on a later untouched sample. The current ranking is not a betting signal.
