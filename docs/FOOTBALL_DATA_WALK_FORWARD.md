# Walk-forward validation for football-data.org

The walk-forward report evaluates the LaLiga Poisson venue baseline and fits a
single multiclass temperature calibrator on an earlier chronological block.
The final block is held out and is never used to fit the calibrator.

## Input

The input is UTF-8 JSONL with one normalized football-data.org match per line.
Every record must contain exactly these fields:

- match_id: positive integer
- utc_date: timezone-aware ISO-8601 kickoff timestamp
- status: provider match status
- matchday: integer or null
- home_team_id, away_team_id: integer or null
- home_team, away_team: team names
- home_goals, away_goals: integer or null
- last_updated: timezone-aware provider lastUpdated timestamp or null

Records without last_updated are excluded from temporal training/evaluation.
For each target fixture, only finished prior matches whose provider lastUpdated
is at or before the target kickoff are allowed into its information set. This
is deliberately conservative. Provider lastUpdated is a source-side timestamp,
not a captured local receipt timestamp; it does not prove complete historical
availability. Immutable snapshots with received_at/published_at are still
required for production-grade point-in-time replay.

## Run

Install the research package with development dependencies, then run:

```bash
python -m pip install -e ".[dev]"
sportspilot-walk-forward-report --input data/laliga_matches.jsonl --output reports/laliga_walk_forward.json
```

Defaults require at least 300 calibration predictions and 100 untouched test
predictions. Lower thresholds may be used for software tests only, never to
claim model readiness. The report includes raw and calibrated holdout Brier,
log loss, accuracy, reliability bins, temperature, sample sizes and excluded
record counts.

## Interpretation and limits

This is probability validation only. It does not contain bookmaker odds, no-vig
market probabilities, execution prices, commission, accepted stakes, settlement
or cash-flow reconciliation. It therefore cannot establish positive EV, CLV,
yield or profitability. Do not promote the calibrator or the Poisson baseline
to the production ModelRegistry based on this report alone. Compare against a
contemporaneous multi-source market benchmark and run separate net-return
validation before promotion.
