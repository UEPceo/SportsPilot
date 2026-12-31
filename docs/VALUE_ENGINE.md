# Value and recommendation engine

## Decision contract

The recommendation engine is a fail-closed eligibility and ranking layer. It is not a prediction model and does not create probabilities from standings, form or market prices. It consumes an independently produced probability from a model whose validation/approval state is supplied by the model registry.

For decimal odds O, model probability p and expected costs c expressed as a fraction of stake:

- Gross expected profit per unit stake: p(O - 1) - (1 - p)
- Net expected profit per unit stake: p(O - 1) - (1 - p) - c
- Break-even probability: (1 + c) / O

For a fixed-odds sportsbook, c must contain only evidenced incremental costs; do not apply exchange commission to a sportsbook price. Cost semantics must be consistent across Rust, Kotlin and Python.

## Conservative probability

The current conservative bound is p_lower = clamp(p - z * SE, 0, 1). It is a deliberately conservative approximation, not a calibrated confidence interval unless the model's standard error and z policy have been validated. A model must not be marked eligible solely because it returns a probability.

## Eligibility gates

A candidate is rejected unless all numeric inputs are valid, all event/market/selection/bookmaker/model identifiers are present, the model is eligible, the quote timestamp is not in the future, the quote is within its configured age, and conservative net EV strictly exceeds the configured minimum. Invalid numeric inputs are errors even if another eligibility gate would reject the candidate.

The market-reference and execution pipeline adds independent gates: complete outcomes, multiple independent reference sources, source allowlisting, reference freshness/delay eligibility, dispersion, market edge, price deterioration, request latency, market status, circuit-breaker state and Risk Engine authorization. The standalone strategy primitive does not replace these pipeline gates.

## Ranking and duplicate control

Eligible opportunities are ordered by conservative net EV, then gross EV, quote freshness and stable identity tie-breakers. Duplicate event/market/selection/bookmaker candidates in one ranking batch fail closed instead of inflating the opportunity list. Ranking is not a stake allocator; portfolio exposure and atomic reservation remain mandatory downstream.

## Limits and validation requirements

The strategy does not guarantee an optimal or profitable recommendation. Before a model/market segment can be considered production-eligible, validate calibration, Brier score, log loss, closing-line value, net yield after costs, uncertainty coverage and stability using chronological walk-forward/out-of-sample data. Use event-clustered uncertainty intervals and include voids, losses, stale quotes, rejected bets and unsellable/unavailable outcomes where relevant. No feature or model is promoted based only on in-sample fit.

The standard-error source and z policy are not calibrated and must be supplied by a validated model before eligibility. No current model is approved by this document. LIVE recommendations remain gated by actual authorized bookmaker quotes and independent evidence.
