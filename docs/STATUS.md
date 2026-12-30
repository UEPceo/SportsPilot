# Implementation status

Statuses: IMPLEMENTED, TESTED, PARTIAL, DESIGNED, BLOCKED, UNVERIFIED.

| Area | Status | Evidence / limitation |
|---|---|---|
| Repository foundation | IMPLEMENTED | Rust workspace, Android project, Python package and CI |
| Rust probability/value | IMPLEMENTED | Odds, overround, no-vig, EV and conservative probability |
| Rust strategy evaluator | PARTIAL | Eligibility, identity, quote freshness, uncertainty haircut and net-EV ranking; no predictive sport models or live feed |
| Python match diagnostic | PARTIAL | As-of feature filtering, source provenance, stale/future/late exclusion, missing-field and conflict reporting; no provider clients or persistence |
| Python decision review | PARTIAL | Evidence-backed multi-label review, now connected to closed-prediction research records; not connected to persisted PAPER bets |
| Python quantitative metrics | PARTIAL | Brier, log loss, calibration bins and ECE; no real-data calibration evidence |
| Segmented learner | PARTIAL | Reconciled closed records segmented by sport, market, model and version; no persistent dataset or training pipeline |
| Quality and promotion gates | PARTIAL | Minimum sample, calibration and bootstrap yield gate; paired OOS comparison for Brier/log loss/yield; no persistent model registry or automatic promotion |
| Risk/portfolio/PAPER | PARTIAL | Kelly, drawdown, risk buckets and temporal stake/loss/streak guards; no durable reservation or persistent breaker |
| Ledger/reconciliation | PARTIAL | In-memory ledger; Room persistence and integrated settlement pending |
| Sports data providers | BLOCKED | No credentials, source-specific adapters or approved coverage/terms matrix connected |
| Android runtime | PARTIAL | Compose shell; runtime, FFI and continuous operation pending |
| Continuous PAPER | DESIGNED | No validated end-to-end feed/model/runtime |
| LIVE | BLOCKED | Deliberately unavailable |

The latest completed CI run before the current learner block was 52863037543 on commit 261fd80: Rust and Python passed; Android was still running at the last inspection. The current learner/validation implementation has not yet been pushed or tested by CI. No profitability or end-to-end operation is claimed.
