# Historical edge dataset and report

The research CLI reads a normalized JSON Lines dataset. Each non-empty line represents one unique 1X2 event and must contain exactly these fields:

- `event_id`: stable canonical event identifier.
- `decision_at`: timezone-aware ISO-8601 decision timestamp.
- `model_probabilities`: three probabilities ordered home, draw, away.
- `market_probabilities`: contemporaneous multi-source no-vig probabilities in the same order.
- `outcome`: integer 0 (home), 1 (draw), or 2 (away).
- `model_trained_until`: timezone-aware model training cutoff, strictly before decision time.
- `market_observed_at`: timezone-aware market observation, no later than decision time.
- `market_source_count`: at least two independent market sources.
- `market_max_age_seconds`: maximum permitted market-reference age.
- `segments`: non-empty object of string labels, for example season and matchday.

Example invocation:

```bash
python -m sportspilot_research.edge_report --input data/walk_forward_1x2.jsonl --output reports/edge.json
```

The report contains aggregate multiclass Brier/log-loss comparisons, paired event-cluster bootstrap intervals, and segment-level scores with explicit underpowered flags. Bootstrap iteration count, confidence level, deterministic seed and minimum segment size are configurable.

The loader rejects malformed records, duplicate JSON keys, duplicate events, missing/unknown fields, naive timestamps, future/stale market observations, training cutoffs at/after decision time, invalid probability vectors and incomplete segment labels. Error messages include the source line number.

This is an offline evaluator, not a data acquisition service. It does not create historical odds, fetch match results, infer source independence or certify upstream feature provenance. The market probabilities must be genuinely contemporaneous and no-vig; event labels must be independently sourced and temporally aligned. A passing report is not, by itself, proof of profitable edge or approval for operational use.
