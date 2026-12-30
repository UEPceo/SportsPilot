# Implementation status

Statuses: IMPLEMENTED, TESTED, PARTIAL, DESIGNED, BLOCKED, UNVERIFIED.

| Area | Status | Evidence / limitation |
|---|---|---|
| Repository foundation | IMPLEMENTED | Rust workspace, Android project, Python package and CI files committed |
| Rust probability/value | IMPLEMENTED | Decimal odds, overround, proportional no-vig, EV and conservative probability primitives |
| Rust CI | TESTED | `cargo fmt`, Clippy with warnings denied, and workspace tests passed on branch head `f9514c4` |
| Android build | TESTED | `gradle assembleDebug` passed on branch head `f9514c4`; this is a build check, not runtime validation |
| Python research | PARTIAL | Brier metric and chronological split exist; CI Ruff currently fails on import ordering, pytest was skipped |
| Rust risk/portfolio/PAPER | PARTIAL | Kelly gate, drawdown circuit breaker, explicit risk-bucket cap and snapshot-driven temporal stake/loss/streak guards; no durable reservation or persistent breaker state yet |
| Ledger/reconciliation/learner | PARTIAL | In-memory reference primitives; persistence and settlement integration pending |
| Android | PARTIAL | Native Compose shell; runtime, navigation and data binding pending |
| Bwin data | BLOCKED | No authorized feed verified |
| JNI/UniFFI | DESIGNED | Not implemented |
| Continuous PAPER | DESIGNED | Not running; no validated data feed or models |
| LIVE | BLOCKED | Deliberately unavailable |

No real odds, predictive skill, profitability or end-to-end operation are claimed. The latest CI run for `fa45a16` failed at Rust Clippy because the portfolio authorization function exceeded the argument-count lint; Python and Android jobs passed. The follow-up fix is pending CI verification.
