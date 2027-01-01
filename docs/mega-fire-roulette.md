# Mega Fire Blaze Roulette module

This feature is scoped to the Mega Fire Blaze Roulette table at Bwin. It is an observational/research tool, not an automated betting system.

## Current implementation

- Deterministic Rust analysis for a 37-pocket European wheel.
- Persistent local SQLite spin log, including winning pocket, Fire numbers, timestamp, source, confidence and confirmation state.
- Confirmed observations only enter the frequency and chi-square analysis. Invalid pockets are rejected.
- Per-pocket counts, observed rates, Wilson intervals, standardized deviations and an exploratory chi-square goodness-of-fit p-value.
- Base straight-up expected return uses the published 29:1 payout and is explicitly labelled as excluding Fire feature bonuses.
- Android MediaProjection capture after explicit per-session system consent, using one virtual display (required on Android 14+) feeding both on-device OCR and an H.264/MP4 encoder.
- On-device ML Kit OCR scans labelled latest-result lines and adjacent number lines, plus labelled Fire-number lines; a candidate winner and detected Fire numbers are exposed with OCR confidence and source text, but are not written to the confirmed history until the operator approves them.
- Optional system overlay refreshes the confirmed frequency leaders and current OCR candidate, with a clear non-prediction warning.
- Manual result entry and Fire-number entry remain available for validated data collection.

## Statistical interpretation

For a fair 37-pocket wheel, each pocket has probability 1/37 on every spin. Historical frequency rankings do not alter the next-spin probability. A chi-square p-value is exploratory: repeated rolling-window tests require multiplicity correction, and any claimed wheel bias requires a pre-registered hypothesis, a sufficiently large independent sample, and prospective/out-of-sample validation.

The straight-up net EV at 29:1, excluding Fire bonuses, is 30/37 - 1 = -7/37 (approximately -18.92%). Do not use this as the full Mega Fire game EV: the Fire feature and its bonus payout distribution must be modelled separately from the base wheel.

## Known gaps / acceptance gates

- OCR is wired end-to-end, but the result parser currently requires a visible label such as “último resultado”, “número ganador” or “last number” on the same text line as the number. Bwin's exact UI layout must be validated on the target device; a screenshot is needed to tune parsing/ROI if the label and number are separated.
- OCR candidates remain pending until user confirmation; fully automatic acceptance is intentionally not enabled because false positives would corrupt the sample.
- Fire-feature event and multiplier capture are not yet modelled as a complete payout ledger. The base straight-up EV is not a full-game EV.
- Recording/overlay must be validated on the target Samsung device and against Bwin's actual in-app/browser rendering. Protected surfaces may appear black or be omitted by Android.
- The MP4 currently resides in SportsPilot's app-private external files directory. Export/share UX is a follow-up.
- No number is labelled as having an increased future probability based on a hot/cold streak.

## Android permissions and lifecycle

MediaProjection requires Android's per-session consent and a foreground service of type `mediaProjection`. The user can stop capture through the persistent notification or Android's system projection controls. Overlay display separately requires the user-granted `SYSTEM_ALERT_WINDOW` special access. Capture and overlay are optional and can run without automatic betting or remote transmission.
