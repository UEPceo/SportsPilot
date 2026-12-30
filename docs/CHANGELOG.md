# Changelog

## Unreleased
- Added official Bwin/Entain Sports API V2 read-only clients for Python research and Android runtime.
- Added Android Keystore AES-GCM credential storage, explicit partner-approval gate and manual current-offer sync.
- Added provider-neutral Bwin event/market/selection normalization with received-at provenance; no provider quote timestamp is fabricated.
- Live connectivity remains blocked pending Entain written approval and account-issued AccessId/AccessIdToken.
- Added log loss, calibration bins and expected calibration error alongside Brier score.
- Added reconciled closed-prediction dataset, segmented evaluation and evidence-backed decision review integration.
- Added deterministic bootstrap quality gates for minimum sample, calibration and net yield.
- Added paired out-of-sample model comparison with identical event cohorts and controlled promotion criteria.
- These are offline research primitives; no persistent registry, live data integration or profitability claim is included.

## 0.1.0 — Repository foundation
- Initialized SportsPilot repository.
- Added Rust quantitative primitives, Android Compose shell, Python research package and CI workflow.
- Added architecture and status documentation.
- No external data integration, real-money execution or profitability claims.


## Unreleased — model registry and prediction provenance
- Added Room v2 model registry with immutable model/version identity, explicit approval/revocation and out-of-sample/calibration/net-yield gates.
- Added persisted feature snapshots with source provenance, as-of timestamps, SHA-256 integrity and idempotent storage.
- Added prediction persistence tied to approved model versions, feature snapshots and exact quote identity; the database transaction rechecks all references.
- Changed the Rust evaluation gateway to load approved persisted predictions instead of accepting caller-supplied probabilities or eligibility flags.
- Added approval-policy and feature-snapshot integrity tests; CI now runs Android unit tests before packaging.
- No model has been registered or approved; no prediction generator, live Bwin account, PAPER ledger or LIVE execution is claimed.
- Separated canonical sport/market model scope from provider-specific event-scoped market IDs to prevent per-event model identity fragmentation.
