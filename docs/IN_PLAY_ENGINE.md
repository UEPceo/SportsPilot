# In-play position management

## Purpose
The Rust In-Play Decision Engine continuously re-evaluates an already-open position using a fresh event-state snapshot and an eligible in-play model. It emits one of four operational recommendations: add bounded exposure, close at the available cash-out value, hold to settlement, or suspend management because the evidence is stale/unavailable. A finished event transitions to verified settlement.

## Decision inputs
Each decision is tied to a position ID, monotonically increasing event sequence, observation timestamp and stable state-evidence ID. The snapshot carries match phase, minute, score, red cards, updated conditional win probability, model uncertainty, current odds, quote/model ages, market state and feed health. The probability is supplied by a sport/market-specific in-play model; the engine does not infer a probability delta directly from a goal, card or scoreline.

## Decision policy
- Conservative probability = clamp(updated probability - uncertainty_z × standard error, 0, 1).
- Expected hold value = conservative probability × original position's gross winning payout.
- Close only when a valid cash-out is available and its net value exceeds expected hold value plus the configured close advantage.
- Add only when incremental net EV at current odds after per-unit costs clears the threshold and the stake is within max-additional, bankroll-fraction and remaining event-risk capacity.
- Otherwise hold. Stale data, unhealthy feed, suspended market or stale model suspend management and prohibit additions.
- Finished events await a verified result source; no inferred settlement.

## Safety and integration status
This is deterministic recommendation logic only. It does not submit, amend or cash out bets. It must run in PAPER first and be integrated with timestamped event-state ingestion, a validated in-play model, persistent position history, an atomic exposure reservation and an authorized operator adapter before any execution capability is considered. Repeated event snapshots must be idempotent by position ID + event sequence + evidence digest. A later integration must persist every decision and its inputs for audit.

## Known limitations
The current module is a first quantitative policy layer, not a complete in-play runtime. It does not yet include sport-specific hazard models, event feed adapters, cash-out price discovery, bookmaker execution, partial-fill handling, or Kotlin/Room integration. No live performance or profitability is claimed.
