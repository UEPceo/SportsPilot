# Reconciliation
The independent balance invariant is initial bankroll + settlement returns - stakes + adjustments. Every settlement and ledger posting must be idempotent and atomic. Historical entries are append-only; corrections use compensating adjustments. The current Rust module provides a basic in-memory balance comparison only.
