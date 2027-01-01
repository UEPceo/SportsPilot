# Learner engine

The research learner accepts only closed predictions with a reconciled settlement. It rejects duplicate bet identifiers, preserves model/version and sport/market dimensions, and produces segmented Brier, log-loss, calibration and net-yield summaries. Closed decisions are also passed through the evidence-backed review taxonomy; unreconciled records remain reviewable but are excluded from learning.

## Quality gates

A deterministic bootstrap estimates a confidence interval for net yield. A quality report is eligible only when the minimum sample is met, expected calibration error is within policy, and the lower yield confidence bound clears the configured floor. Thresholds are policy inputs, not evidence that a model is profitable. Reports must retain sample size and uncertainty.

## Model promotion

The promotion comparator requires incumbent and challenger to be evaluated on the exact same out-of-sample event cohort with identical outcomes. It uses paired bootstrap yield differences and minimum improvements in Brier and log loss. Any failed gate blocks promotion. The comparator does not train models, mutate a registry, or automatically deploy a challenger; it returns an auditable decision report.

These are offline research primitives. Durable decision snapshots, Room persistence, Rust/Kotlin FFI, live data providers and production learner orchestration remain separate integration work.
