# Competitive strategy engine

## Objective
Select only opportunities with positive conservative net expected value (EV), using probability after an uncertainty haircut and after explicit per-unit costs. The strategy ranks eligible opportunities; it does not place bets or allocate bankroll.

## Decision pipeline
1. Normalize event, market, selection and bookmaker identities.
2. Require an eligible model/version and a quote whose source timestamp is not in the future and whose age is within the market-specific freshness limit.
3. Validate probability, uncertainty, odds, costs and minimum net-EV threshold.
4. Compute conservative probability: p_lower = clamp(p_model - z * standard_error, 0, 1).
5. Compute net EV using conservative probability and known costs. Unknown mandatory costs or incomplete market identity block eligibility upstream.
6. Rank eligible candidates by conservative net EV, breaking ties by fresher quote.
7. Pass the candidate to Risk Engine and portfolio authorization. Ranking never bypasses risk controls.

## Research path
Start with interpretable per-sport/per-market baselines. Add feature-based models only when they beat the baseline on chronological OOS data. Compare calibration, Brier/log loss, net ROI, CLV, drawdown and coverage with confidence intervals and segment results. Use market-implied no-vig probabilities as a benchmark, not ground truth. Never infer edge from raw hit rate.

## Current implementation boundary
The Rust core includes a deterministic candidate evaluator and ranking primitive: model eligibility, identity, quote freshness, uncertainty-adjusted probability and minimum net EV. Sport-specific predictive models, live feeds, bookmaker execution, staking, persistence and validated profitability are not implemented. Risk Engine remains a separate mandatory gate.


## Multiclass calibration
For mutually exclusive markets such as football 1X2, calibrate the complete probability vector rather than fitting independent one-vs-rest probabilities and leaving the vector unnormalized. Temperature scaling applies one fitted scalar to log probabilities and renormalizes with softmax. Fit only on observations strictly before the decision cutoff, require all classes and a sufficient sample, and evaluate calibration on a later untouched chronological window. A calibration utility is not evidence that a production model is approved; model registry gates and OOS validation remain mandatory.


## Interpretable football 1X2 baseline
The research package now includes a venue-aware independent-Poisson baseline. It estimates home and away goal intensities from completed historical fixtures, shrinks venue-specific attack and concession rates toward league scoring priors, and converts the joint goal grid into normalized home/draw/away probabilities. Every fixture is evaluated strictly as-of the decision timestamp. The output retains history counts, training sample size, cutoff and model identity. This is a benchmark for later feature models, not an approved production predictor; it must be compared chronologically against no-vig market probabilities and simpler league priors before any promotion.


## Walk-forward edge benchmark and segmentation

- The paired 1X2 benchmark scores model probabilities against a contemporaneous multi-source no-vig market reference using multiclass Brier score and log loss, with event-cluster bootstrap intervals for aggregate differences.
- Segment reporting accepts explicit event labels (for example season, matchday, competition, home/away/favourite profile or market segment) and calculates the same paired scores within each group.
- Every segment is retained in the report. Groups below the configured minimum sample are marked underpowered rather than silently discarded or treated as evidence of edge.
- Segment labels must come from the same historical event records used to construct the walk-forward observations. The evaluator does not fetch results, construct market consensus, prove source independence, or prove that upstream features were leakage-free.
- No historical market snapshot dataset is currently verified. Until timestamped odds and result records are available, reports can only be exercised with fixtures/tests and cannot establish predictive advantage or profitability.
