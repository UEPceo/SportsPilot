# Rust ↔ Android quantitative boundary

## Purpose

Android must not reimplement probability, value or stake sizing. The Rust crate is the authoritative implementation. Android sends a JSON request through JNI and receives a deterministic JSON decision.

## Request contract

```json
{
  "event_id": "provider-scoped fixture id",
  "sport": "football",
  "market_id": "provider-scoped market id",
  "selection_id": "provider-scoped selection id",
  "bookmaker_id": "bwin",
  "model_id": "registered model identifier",
  "model_version": "immutable model version",
  "model_eligible": false,
  "probability": 0.5,
  "probability_standard_error": 0.02,
  "uncertainty_z": 1.96,
  "decimal_odds": 2.0,
  "costs_per_unit": 0.02,
  "quote_observed_at_ms": 1730000000000,
  "now_ms": 1730000001000,
  "max_quote_age_ms": 5000,
  "min_net_ev": 0.02,
  "bankroll": 1000.0,
  "current_exposure": 0.0,
  "fractional_kelly": 0.25,
  "max_stake_fraction": 0.02,
  "min_stake": 1.0,
  "max_stake": 25.0,
  "max_total_exposure_fraction": 0.1,
  "market_open": true
}
```

All timestamps are Unix epoch milliseconds. Costs, bankroll, exposure and stake must use the same currency/unit. The model eligibility flag must only be true when a separately governed model registry has approved the exact model/version for that sport and market. The current repository does not yet provide that registry or validated predictive models, so the production caller must fail closed.

## Response

A response has status approved, rejected or error. Approval includes conservative probability, net EV, quote age and a stake sized by Rust fractional Kelly and risk caps. Rejections carry a stable reason. This FFI does not reserve portfolio exposure, persist a bet, settle an outcome or enable LIVE.

## Native build

cargo-ndk builds libsportspilot_core.so for Android arm64-v8a and x86_64; Gradle packages the libraries from android/app/src/main/jniLibs. Local builds require Rust, cargo-ndk and Android NDK 27.2.12479018 (or a compatible NDK). CI installs both targets and the pinned NDK package.

## Remaining integration gates

- Durable model registry and prediction provenance.
- Atomic portfolio reservation and durable PAPER ledger transaction.
- Persisted PAPER lifecycle and settlement/reconciliation.
- Native-device smoke tests and authorized Bwin feed validation.
- LIVE remains unavailable.
