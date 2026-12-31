# Edge, execution and operational survival

## Operating principle

SportsPilot separates three quantities: model edge (probability versus a fair market reference), executable edge (re-quoted price after costs and latency), and realized edge (settled, reconciled net result). A theoretical discrepancy is not an executable opportunity.

## Market probability and vig removal

The Rust core provides proportional, power and Shin de-vigging for complete mutually exclusive outcomes. Inputs must belong to one event, one canonical market and one coherent source snapshot. Exchange prices are adjusted for commission before de-vigging. Incomplete outcome sets are not a valid reference market. Multi-source aggregation returns the mean fair probability, source count and dispersion; it is not a substitute for source-quality weighting or sharp-bookmaker validation.

## Probability calibration

Python includes a Platt calibration fit over a timestamp-bounded calibration sample. The fitted calibrator can only score prediction timestamps strictly after its training cutoff. The fitter requires both outcome classes and a configurable minimum sample. It is an initial calibration layer; calibration fitting must be performed on a dedicated chronological calibration window, separate from model fitting and final OOS evaluation. Calibration parameters and sample fingerprints must be registered before any promotion.

## CLV and line movement

CLV is measured against a de-vigged closing probability: closing fair odds = 1 / closing fair probability; CLV fraction = entry odds / closing fair odds - 1. Positive CLV means the entry price beat the fair close. Track both probability-point and price-based CLV, segmented by sport, market, source, time-to-start and execution latency. Do not treat CLV as proof of profit; it is a diagnostic requiring a large, pre-registered sample.

Line classification distinguishes stale observations from moves in favor/against the selection. Steam classification needs a sequence of timestamped observations in production; the current core helper compares entry and current fair probabilities and does not infer a move from a single quote.

## Execution preflight and latency

Before any simulated order, the caller must obtain a fresh quote and re-evaluate the conservative probability, all costs, price deterioration, market-open state and latency budget. The preflight gate aborts on stale quotes, closed markets, excessive latency, price deterioration or insufficient net EV. Execution telemetry models quote receipt, decision, preflight, response, requested/accepted odds, requested/accepted stake, commission and partial-fill fraction. Python latency profiling reports p50/p95/p99, maximum quote-to-preflight latency, stale-quote rate and latency-budget breach rate.

SportsPilot has no authorized automated bookmaker execution adapter. These contracts are for PAPER/shadow measurement only. A timeout must be represented as an unknown outcome and reconciled by stable client idempotency key and operator ticket identity before any retry; the current execution contract does not itself implement that state machine.

## Exposure and circuit breakers

Existing portfolio risk buckets require explicit caller-supplied correlation groups; correlation is not inferred. Circuit-breaker primitives cover consecutive losses, intraday/weekly drawdown, feed error rate and balance discrepancy. Production requires durable snapshots, persistent tripped state, manual re-arm and atomic reservation. No process-local check can guarantee cross-worker concurrency safety.

## Bankroll survival

The Python bootstrap simulator samples historical net per-unit outcomes and shifts the sample mean halfway toward zero (`edge_scale=0.5`) while preserving observed dispersion. It reports terminal bankroll quantiles, probability of crossing a configurable ruin threshold, and maximum drawdown quantiles. This is a stress test, not a forecast; it is only meaningful with representative, reconciled observations and realistic stake/availability constraints.

## Required evidence before promotion

- Complete multi-outcome markets and independently validated provider identities.
- Source timestamp, receive timestamp, event timestamp, clock-skew monitoring and quote age distributions.
- OOS probability calibration (Brier, log loss, ECE), uncertainty intervals and segment stability.
- Positive CLV on a pre-registered sample and separate executable-edge accounting.
- Measured quote-to-preflight and operator latency distributions, stale-line rate, rejection rate, partial-fill rate and price slippage.
- Net settled results including commission, taxes/fees, voids, rejected/partial orders and bankroll reconciliation.
- Monte Carlo stress tests at half the estimated edge, with drawdown and ruin limits fixed before evaluation.

No thresholds in this document establish profitability. LIVE remains disabled.