# SportsPilot Android UI

## Visual system

- Dark navy foundation (#071321) and elevated blue-slate surfaces (#112238).
- Cyan accent (#19B7F2) for navigation and primary actions.
- Green is reserved for positive realized P/L and healthy states; amber is used for warnings.
- High-contrast typography, consistent rounded cards, short labels and compact numerical summaries.
- Brand lockup: custom footballer silhouette striking a ball, cyan motion arc, and the SportsPilot wordmark. The vector source is `android/app/src/main/res/drawable/sportspilot_mark.xml`; the Compose mark is rendered as vector paths for scalable layout.

## Navigation

- **Inicio:** actual Bwin bankroll, open stake, estimated equity, settled/open bet counts, net P/L and verified opportunities. Empty states explain why a signal is not available; no sample figures are fabricated.
- **Oportunidades:** candidate decisions and manual acceptance/disposition workflow.
- **Mis apuestas:** open accepted bets, manual settlement, reconciled P/L and learning diagnostics.
- **Riesgo:** complete Bwin bankroll, ledger adjustments and risk policy.
- **Lab:** ingestion/persistence counts, unresolved runtime errors and validation status.
- **Ajustes:** Bwin and The Odds API credentials, ingestion and provider controls.

## Operating semantics

- The visible mode is LIVE with recommendations and user-controlled execution. SportsPilot never places a bookmaker bet automatically.
- The dashboard says **Modo manual**, not “Bot activo”, unless a future verified runtime state explicitly supports that claim.
- Opportunities are shown only from persisted, eligible engine decisions. No placeholder event, price, edge, profit or bankroll is generated.
- Provider credentials remain in encrypted Android Keystore storage. Technical provider controls are kept in Ajustes rather than the primary dashboard.
- PAPER remains internal research/validation infrastructure, not a user-facing operating mode.

## Follow-up UI work

- Add human-readable event/team labels from verified fixture identity rather than exposing internal IDs.
- Add a dedicated opportunity detail screen with model probability, market fair probability, source count, quote age, EV, stake and rejection explanations.
- Add accessible icon assets and launcher/adaptive icon variants using the same vector brand mark.
- Complete screenshot, font-scale, dark-mode, accessibility and device-size instrumentation checks.
