# Roadmap

## Operating policy
Continuous PAPER is the target configuration, not a claim that the current build is running continuously. LIVE remains disabled. No real-money execution or bookmaker automation is in scope.

## P0 — Foundation
- [x] Initialize repository, Rust workspace, Android Compose app, Python package and CI definition.
- [ ] Verify CI jobs and add Gradle wrapper.
## P1 — Quantitative core
- [x] Decimal odds, implied probability, overround, proportional no-vig.
- [x] Gross/net EV, conservative probability, fractional Kelly gates.
- [x] Initial event/sport exposure and PAPER idempotency primitives.
- [ ] Property tests, alternative no-vig, correlation-aware risk.
## P2 — Persistence
- [ ] Room schema/migrations, append-only ledger, atomic stake/settlement, idempotency, audit log and reconciliation.
## P3 — Android
- [x] Native Compose shell.
- [ ] Dashboard, opportunities, bets, performance, settings, runtime recovery and Rust FFI.
## P4 — Data acquisition
- [ ] Authorized provider-neutral adapter, Bwin feasibility, quote freshness and history.
## P5 — Discovery
- [ ] Dynamic sports/events/markets and eligibility state machine.
## P6 — Models/value
- [ ] Sport/market models, calibration, uncertainty, registry and promotion gates.
## P7 — PAPER
- [ ] Integrated cycle, durable simulated bets, settlement and notifications.
## P8 — Validation/learning
- [x] Initial Brier and chronological split primitives.
- [ ] Walk-forward/OOS, bootstrap, CLV, segment stability and controlled learner.
## P9 — LIVE
- [ ] BLOCKED until legal/provider, quantitative and operational requirements are independently verified.
