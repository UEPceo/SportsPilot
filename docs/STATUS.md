# Implementation status

Statuses: IMPLEMENTED, TESTED, PARTIAL, DESIGNED, BLOCKED, UNVERIFIED.

| Area | Status | Evidence / limitation |
|---|---|---|
| Repository foundation | IMPLEMENTED | Rust workspace, Android project, Python package and CI |
| Rust probability/value | IMPLEMENTED | Odds, overround, no-vig, EV and conservative probability |
| Rust strategy evaluator | PARTIAL | Eligibility, identity, quote freshness, uncertainty haircut and net-EV ranking; no predictive sport models or live feed |
| Python match diagnostic | PARTIAL | As-of feature filtering, source provenance, stale/future/late exclusion, missing-field and conflict reporting; no provider clients or persistence |
| Bwin Sports API V2 | PARTIAL | Android/Python read-only clients; Android Keystore; Room persistence for sports/events/markets/current odds/snapshots/sync cursor; WorkManager periodic ingestion with backoff; no approved account credentials or real API validation |
| Python decision review | PARTIAL | Evidence-backed multi-label review, now connected to closed-prediction research records; not connected to persisted PAPER bets |
| Python quantitative metrics | PARTIAL | Brier, log loss, calibration bins and ECE; no real-data calibration evidence |
| Segmented learner | PARTIAL | Reconciled closed records segmented by sport, market, model and version; no persistent dataset or training pipeline |
| Quality and promotion gates | PARTIAL | Minimum sample, calibration and bootstrap yield gate; paired OOS comparison for Brier/log loss/yield; no persistent model registry or automatic promotion |
| Risk/portfolio/PAPER | PARTIAL | Kelly, drawdown, risk buckets and temporal stake/loss/streak guards; no durable reservation or persistent breaker |
| Ledger/reconciliation | PARTIAL | In-memory ledger; Room provider-data persistence exists, but betting ledger, settlement and balance reconciliation remain pending |
| Sports data providers | BLOCKED | No Entain partner approval or credentials; only offline/mocked tests available |
| Android runtime | PARTIAL | Compose shell, WorkManager ingestion, Room data and JNI gateway; model registry, durable PAPER lifecycle and foreground low-latency session pending |
| Continuous PAPER | BLOCKED | Background quote ingestion is scheduled, but no validated sport model or Rust FFI risk authorization; no simulated bets are created |
| LIVE | BLOCKED | Deliberately unavailable |

The Android Bwin setup, persistent scheduled ingestion and initial Rust JNI boundary are implemented but not validated against an authorized Bwin account or physical Android device. WorkManager's periodic interval is at least 15 minutes; this is not a real-time feed. No real Bwin requests, live odds, end-to-end PAPER betting flow or profitability are claimed.
