# SportsPilot Android UI

## Grass-pitch visual system

- Deep pitch background: `#07150D`.
- Raised forest surfaces: `#12251A`, with secondary surfaces `#193624`.
- Main grass accent: `#8BD450` for selected navigation and primary emphasis.
- Emerald: `#35B86B` for healthy/positive states.
- Lime: `#B8E65C` reserved for especially strong positive emphasis.
- Amber: `#F3B94F` for warnings, stale data and caution.
- Red: `#F06B64` for blocked/error states and negative outcomes.
- Text: `#F2F7F0`; secondary text: `#A8B8A4`.
- Priority is communicated by semantic color, contrast and hierarchy, not by using bright colors everywhere.
- Brand lockup: footballer silhouette striking a ball with a grass-green motion arc. The vector source is `android/app/src/main/res/drawable/sportspilot_mark.xml`.

## Navigation

- **Inicio:** actual Bwin bankroll, open stake, estimated equity, settled/open bet counts, net P/L and verified opportunities.
- **Oportunidades:** candidate decisions and manual acceptance/disposition workflow.
- **Mis apuestas:** open accepted bets, manual settlement, reconciled P/L and learning diagnostics.
- **Riesgo:** complete Bwin bankroll, ledger adjustments and risk policy.
- **Lab:** ingestion/persistence counts, unresolved runtime errors and validation status.
- **Ajustes:** Bwin and The Odds API credentials, ingestion and provider controls.

## Operating semantics

- Visible mode is LIVE with recommendations and user-controlled execution. SportsPilot never places a bookmaker bet automatically.
- The dashboard does not claim that the bot is actively scanning or placing bets without a verified runtime.
- Opportunities are shown only from persisted, eligible engine decisions. No placeholder event, price, edge, profit or bankroll is generated.
- Provider credentials remain in encrypted Android Keystore storage. Technical provider controls are kept in Ajustes.
- PAPER remains internal research/validation infrastructure, not a user-facing operating mode.

## APK update policy

- Application ID remains `com.sportspilot.app`.
- Development APKs use the same cached Android debug signing key in GitHub Actions so successive CI artifacts can update the installed development build while that cache is retained.
- Debug artifacts are for sideloaded testing only, not Play Store distribution.
- A production/release track must use a private, backed-up signing key stored outside the repository. Never reuse the public development debug key for production.

## Follow-up UI work

- Add human-readable event/team labels from verified fixture identity rather than exposing internal IDs.
- Add a dedicated opportunity detail screen with model probability, market fair probability, source count, quote age, EV, stake and rejection explanations.
- Complete screenshot, font-scale, accessibility and device-size instrumentation checks.
