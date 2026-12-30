# Validation methodology

Use chronological train/test boundaries, rolling or expanding walk-forward evaluation, strict feature-availability timestamps and immutable dataset snapshots. Report Brier, clipped log loss, calibration bins and expected calibration error, net yield with bootstrap confidence intervals, drawdown, CLV where a valid close is available, sample sizes and cost sensitivity. Segment results by sport, market, model and model version; never pool segments in a way that hides weak cohorts.

Model promotion must compare incumbent and challenger on the exact same out-of-sample event cohort and outcomes. Require minimum sample size, improvement in both Brier and log loss, and a bounded lower confidence limit for net-yield regression. Promotion reports are gates, not evidence of profitability. Keep thresholds pre-registered and do not tune them on the final holdout.

Do not shuffle time series or use future information. Exclude unsettled and unreconciled bets from learner updates; retain them in operational review as unresolved evidence. Separate outcome variance from process defects. Synthetic fixtures validate software behavior only and are not evidence of predictive skill or profitability.
