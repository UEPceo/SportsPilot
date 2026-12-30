# Implementation status

Statuses: IMPLEMENTED, TESTED, PARTIAL, DESIGNED, BLOCKED, UNVERIFIED.

| Area | Status | Evidence / limitation |
|---|---|---|
| Repository foundation | IMPLEMENTED | Rust workspace, Android project, Python package and CI files |
| Rust probability/value | IMPLEMENTED | Decimal odds, overround, proportional no-vig, EV and conservative probability |
| Rust strategy evaluator | PARTIAL | Candidate evaluation/ranking with model eligibility, identity, quote freshness, uncertainty haircut and conservative net EV; no sport-specific models or live feed |
| Rust CI | UNVERIFIED | Latest run failed on a missing `temporal_guard` field in one risk test initializer; Python and Android passed |
| Android build | TESTED | CI Android job passed on branch head `f85eaec`; runtime not validated |
| Python research | PARTIAL | Brier metric and chronological split; no model training/promotion pipeline |
| Risk/portfolio/PAPER | PARTIAL | Kelly, drawdown breaker, risk buckets and temporal stake/loss/streak guards; no durable reservation or persistent breaker |
| Ledger/reconciliation/learner | PARTIAL | In-memory ledger and closed/reconciled learner observations; Room persistence and integrated settlement pending |
| Match intelligence | DESIGNED | Source registry and temporal/provenance contract documented; no provider credentials/adapters connected |
| Sports data providers | BLOCKED | No provider access, coverage matrix or terms approved/configured |
| Android runtime | PARTIAL | Native Compose shell; runtime, FFI, data binding and continuous operation pending |
| Continuous PAPER | DESIGNED | Not running; no validated data feed or predictive models |
| LIVE | BLOCKED | Deliberately unavailable |

No predictive skill, profitability or end-to-end operation is claimed. Latest CI run `52854107600` failed at Rust due to the missing `temporal_guard` test initializer; Python and Android passed.
