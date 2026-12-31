# In-play position management

The Rust decision core evaluates an open position using an in-play probability, uncertainty, current odds, transaction costs, quote freshness, event-state freshness and available risk capacity. It returns add exposure, close (only if a cash-out quote is supplied), hold or suspend. It never executes a bookmaker action.

## Android persistence and model separation
Room v7 stores normalized event-state snapshots with source identity, provider sequence, observation/receipt timestamps and a SHA-256 evidence identity. Unique event+sequence constraints reject conflicting duplicate updates and the ingestion boundary rejects out-of-order state.

Model registry records now carry an explicit `modelKind` (`pre_match` by default or `in_play`). A live probability can be persisted only if its model version is approved, explicitly marked `in_play`, matches sport/market, has been trained before prediction time, and is bound to the exact event-state sequence and evidence hash.

The provider-neutral monitor coordinator accepts normalized event updates and an injected in-play model interface. It persists each exact-sequence prediction before invoking position management. The position-management repository loads open PAPER positions, the exact-sequence prediction and current quote, calls Rust through JNI and stores each recommendation idempotently. Recommendations do not mutate PAPER stake, ledger, exposure or settlement. Cash-out remains unavailable until a provider exposes an authorized, timestamped cash-out quote.

## Remaining integration gates
No provider-specific live score adapter or approved in-play probability model implementation is claimed here. The Bwin fixtures client currently handles fixture/market/price data; it does not yet map a verified live scoreboard schema into the normalized event-state contract. A provider adapter must be implemented against approved documentation and credentials. A sport/market in-play model must pass independent chronological OOS calibration and net-value validation before it can be approved. A user-started Android foreground service now polls Bwin's in-play fixtures and scoreboards using the documented 2-second per-sport/endpoint cadence, shared request locks and global rate limiter. It captures state and prices only; it does not yet invoke a validated in-play model. Android's dataSync foreground-service limits and battery use must be monitored. Until those are present, this code is a persisted integration boundary, not a continuous live monitor.
