# Implementation status

Statuses: IMPLEMENTED, TESTED, PARTIAL, DESIGNED, BLOCKED, UNVERIFIED.

| Area | Status | Evidence / limitation |
|---|---|---|
| Repository foundation | IMPLEMENTED | Rust workspace, Android project, Python package and CI |
| Rust probability/value | IMPLEMENTED | Odds, overround, no-vig, EV and conservative probability |
| Rust strategy evaluator | PARTIAL | Eligibility, identity, quote freshness, uncertainty haircut and net-EV ranking; no predictive sport models or live feed |
| Python match diagnostic | PARTIAL | As-of feature filtering, source provenance, stale/future/late exclusion, missing-field and conflict reporting; no provider clients or persistence |\n| Python decision review | PARTIAL | Evidence-backed multi-label review; separates outcome variance from process defects; not connected to persisted bets or model retraining |
| Python research | PARTIAL | Brier metric and chronological split; no model training/promotion pipeline |
| Risk/portfolio/PAPER | PARTIAL | Kelly, drawdown, risk buckets and temporal stake/loss/streak guards; no durable reservation or persistent breaker |
| Ledger/reconciliation/learner | PARTIAL | In-memory ledger and closed/reconciled observations; Room persistence and integrated settlement pending |
| Sports data providers | BLOCKED | No credentials, source-specific adapters or approved coverage/terms matrix connected |
| Android runtime | PARTIAL | Compose shell; runtime, FFI and continuous operation pending |
| Continuous PAPER | DESIGNED | No validated end-to-end feed/model/runtime |
| LIVE | BLOCKED | Deliberately unavailable |

Latest completed CI run `52862184773` (commit `5b1b22d`) failed Rust on a ledger test assertion; Python passed and Android status was still running at the last inspection. The faulty assertion was corrected in commit `2934d16`; a further decision-review change is in `642f328`. No Actions run has yet been returned for those two commits, so their CI status is UNVERIFIED. No profitability or end-to-end operation is claimed.
