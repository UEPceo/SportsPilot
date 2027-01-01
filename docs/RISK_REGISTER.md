# Risk register

| Risk | Severity | Current control / residual exposure |
|---|---|---|
| No authorized Bwin Sports API credentials or partner approval | Critical | Bwin acquisition and recommendation eligibility remain blocked; no scraping or unauthorized access. Android/Python clients are not validated against a real authorized account. |
| No approved predictive model or verified results feed | Critical | No production model is registered/approved and no validated result adapter is available. The visible LIVE workflow remains manual-only; no real recommendations or profitability claims. |
| No genuine historical market snapshot dataset | Critical | The JSONL benchmark is an offline evaluator only. No CLV, model-vs-market edge, ROI or OOS advantage can be claimed until licensed, timestamped market snapshots and reconciled outcomes exist. |
| Market source independence and provenance | High | Candidate reference requires multiple sources and complete 1X2 outcomes; provider identity, ownership/dependence and source semantics still require independent verification. A source count alone does not prove independence. |
| Persistent ledger and migration integrity | High | Room transactions implement reservations, settlement and reconciliation. Full migration-chain instrumentation, device validation, crash-recovery and orphan-state recovery remain incomplete. |
| Atomic execution-quote freshness | Medium | Current Bwin quotes are durably mirrored into the manual-execution Room database before the research/display database is updated; acceptance rechecks the exact latest mirrored quote inside the same Room transaction as the stake debit. Residual limitation: this proves the latest persisted provider observation, not a bookmaker fill or an unobserved quote change between provider capture and persistence. |
| Correlated portfolio exposure | High | Explicit risk-group limits and conservative legacy bucket are enforced; correlation is not inferred automatically. A validated cross-event/market correlation model and multi-bucket concentration policy remain absent. |
| Android background execution and feed freshness | High | WorkManager uses network constraints and backoff, but periodic work is not real-time and Android may defer or stop execution. Foreground/push strategy, restart recovery and physical-device soak tests remain outstanding. |
| In-play recommendations | High | Rust policy and persistence primitives exist, but no approved in-play model, verified event-state feed or cash-out quote adapter is connected. No continuous in-play decision capability is claimed. |
| Odds API quota and reference suitability | High | Integration is user-triggered and constrained to the free quota. Delay, coverage, bookmaker availability, licensing/retention rights and actual latency must be verified before reference eligibility is enabled. Reference odds are not execution odds. |
| Temporal leakage, overfitting and selection bias | High | As-of cutoffs, chronological validation primitives, bootstrap intervals and segment reports exist. Upstream feature provenance, full walk-forward generation, failed/void outcomes and untouched OOS evidence still need audit. |
| Synthetic or incomplete data mistaken for real evidence | High | Fixtures are test-only and documentation prohibits performance claims. Reports must be generated only from traceable provider/user data and must disclose sample size and coverage. |
| Python research/CI reproducibility | Medium | Ruff import-spacing policy has been corrected in the latest commit; CI run #190 must confirm lint and tests. Pinning/lockfile and dependency security review remain open. |
| Android migration/instrumentation reliability | Medium | The full manual-ledger v1→v5 migration chain and targeted quote/risk/settlement instrumentation tests are covered in CI. Physical-device validation and prolonged crash/restart soak remain outstanding. |
| Secrets and provider data handling | High | Provider keys are designed for Android Keystore storage and are not to be pasted into chat. Retention rights for external raw odds responses are unverified, so persistence remains disabled. |

## Release gates

- No betting recommendation without an approved model, fresh identity-matched Bwin execution quote, authorized provider access and passing risk/ledger gates.
- No production model promotion without chronological walk-forward and untouched OOS evidence, calibration, net-of-cost performance, CLV and uncertainty intervals.
- No CI/release claim until the exact commit has green Rust, Python and Android jobs, including instrumentation tests.
- No APK delivery claim until the artifact is uploaded by CI and its package/signature/build provenance are verified.
