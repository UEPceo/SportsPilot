# Learner and decision review engine

## Eligible learning data
Only bets that are closed, settled and reconciled against the PAPER ledger may enter training. Preserve immutable prediction-time snapshots: event/market/selection, feature values and source timestamps, model ID/version, probability, odds, bookmaker, costs, decision reason, stake, settlement and reconciliation status.

## Failure taxonomy
A losing bet is not automatically a bad decision. Review separately:
- Probability: calibration/resolution error, Brier and log loss by probability bucket.
- Price/value: edge vanished, stale quote, margin/cost omission, closing-line movement.
- Information: late lineup/injury/suspension, incorrect event mapping, missing context.
- Model/process: leakage, bad feature timestamp, distribution drift, invalid model version.
- Execution/simulation: price mismatch, void/settlement mismatch, ledger discrepancy.
- Risk: concentration, correlated exposure, stake cap or circuit-breaker breach.

## Learning protocol
1. Freeze immutable chronological dataset snapshots.
2. Split by time into train, validation and untouched OOS; purge overlapping event/season leakage where needed.
3. Fit/recalibrate on train only; choose hyperparameters on validation only.
4. Compare candidate vs incumbent on identical OOS events and segments.
5. Bootstrap confidence intervals by event/day/competition, accounting for correlated selections.
6. Promote only after predeclared sample, calibration, net-return and drawdown gates pass; otherwise retain incumbent.
7. Record model version, feature schema, training data hash, code revision, metrics and approval; support rollback.

## Learning without self-deception
Separate outcome variance from decision quality. A correct positive-EV bet can lose; a negative-EV bet can win. Do not train on win/loss labels alone. Use proper scoring rules and calibration. Counterfactual review may use only information available at decision time. Track abstentions to expose selection bias. Detect drift by sport, competition, market and prediction horizon; freeze degraded segments.

## Current boundary
The Rust learner accepts unique closed/reconciled observations and computes Brier score. It does not yet train models, classify errors, detect drift or promote versions. Durable prediction snapshots and P3/P4/P5 foundations are prerequisites.
