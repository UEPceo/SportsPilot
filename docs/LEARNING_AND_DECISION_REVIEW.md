# Decision review implementation

The research package provides `review_closed_decision`, a deterministic evidence classifier. It deliberately separates outcome variance from process defects: a losing bet with no evidenced defect is labelled `outcome_variance`, while a winning bet can still expose stale pricing, incomplete costs, temporal leakage or other process failures.

Findings are independent and may coexist. The classifier does not infer injuries, model miscalibration or causal impact from a result; it requires explicit evidence fields from the immutable decision snapshot and reconciliation pipeline. Aggregate probability quality remains a model-level question measured with Brier/log loss and calibration by segment.

This is a review primitive, not an autonomous learner or model updater. It does not change model weights, stake sizing, live decisions or promotion status.
