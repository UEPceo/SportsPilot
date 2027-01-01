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
