# LaLiga football intelligence

## Purpose

This module supplies time-aware, auditable football context to SportsPilot's prediction pipeline. It does not create betting signals by itself. A market edge exists only when a validated probability estimate differs from a fresh, comparable bookmaker price after uncertainty and costs.

## Primary free source: football-data.org

The permanent Free plan includes LaLiga (competition code `PD`), fixtures, delayed scores/schedules and league tables, with a limit of 10 requests/minute. It does not include live scores in the Free plan or the paid advanced trend/statistics package. The app must display: **Data provided by football-data.org**.

- Official site: https://www.football-data.org/
- API reference: https://www.football-data.org/documentation/api
- Coverage: https://www.football-data.org/coverage
- Pricing/limits: https://www.football-data.org/pricing
- Policies: https://docs.football-data.org/general/v4/policies.html
- Competition code: `PD`; 2026/27 season start year: `2026`.
- Read-only endpoints: `/v4/competitions/PD/standings?season=2026` and `/v4/competitions/PD/matches?season=2026`.
- Authentication: `X-Auth-Token`; supply locally through secret storage/environment, never commit or log it.
- Adapter: `research/sportspilot_research/football_data.py`. It validates timestamps, enforces a 10-request sliding-window budget, normalizes standings/results and derives last-N completed-match form strictly as-of a supplied decision timestamp.

The free feed is suitable for structural context and pre-match form, not low-latency in-play. Delayed scores must never be labelled live. A failed refresh leaves prior data stale with its age visible.

## Derived features

Initial deterministic features:
- league position, points, games played, W/D/L, goals for/against and goal difference;
- last-five completed matches, points per match, goals for/against per match;
- home/away sample counts (separate venue form windows are next);
- rest days, fixture congestion, postponed-match and opponent-strength adjustments (next).

A match is excluded if unfinished or kickoff is at/after the decision timestamp. The feature store must retain provider, provider record ID, received/observed timestamp, season and feature-generation version. Never overwrite historical as-of snapshots with later corrections.

## Not covered by the free feed

Do not invent xG/xGA, shots, possession, pressing intensity, injuries, suspensions, confirmed lineups, player minutes, referee, weather or travel burden. These require separate authorized sources. Check permanent free access, rate limits, timestamp semantics, retention and permitted personal use before integration. No scraping, hidden endpoints, paid trials or card-required plans.

API Ninjas is excluded: its free-plan terms restrict commercial use and prohibit using its output to develop, train, maintain or operate software/database products that compete with its services.

## Signal integration and safeguards

- Build features only from records available by the exact decision timestamp (published, observed and received).
- Keep pre-match and in-play feature pipelines separate.
- Apply per-feature freshness TTL; standings can be cached longer than injuries/lineups.
- Conflicting sources make a feature unresolved; never silently select the convenient value.
- Use opponent-adjusted and venue-aware features only with adequate samples and shrinkage.
- Avoid double-counting information already represented in market odds.
- Feature contributions require chronological walk-forward/out-of-sample ablation: baseline vs baseline + feature group.
- Record changes in log loss/Brier, calibration, net EV and CLV after costs. Do not promote on ROI alone or small samples.
- If source freshness/coverage fails, fall back to baseline or abstain.

## Current web reference snapshot (31 Dec 2026)

The official LaLiga classification page reports Barcelona first (51 points, 18 played), Real Madrid second (43/18), Atlético third (38/18), Betis fourth (31/17) and Sevilla fifth (29/17). This is only a web snapshot, not SportsPilot ingestion or a historical as-of record, so it must not be used for training.

## Next stages

1. Configure a free football-data.org token locally; run a read-only canary and verify LaLiga coverage and payload fields.
2. Persist immutable source snapshots and sync health in Room/feature store with attribution.
3. Add last-5/last-10 form, home/away strength, opponent strength, rest and congestion features.
4. Evaluate independent authorized sources for injuries, suspensions, confirmed lineups and player-level metrics.
5. Connect features to Rust prediction input only after timestamp, identity, freshness and model-version validation.
6. Run chronological walk-forward and feature ablations before any feature group influences live recommendations.
