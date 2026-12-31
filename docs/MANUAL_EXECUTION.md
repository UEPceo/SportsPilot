# Manual execution, ledger, reconciliation and learning

## Operating boundary
SportsPilot prepares opportunities and risk limits in PAPER. The user independently places any real-money bet in the bookmaker's official application/site and then records the price and stake that the bookmaker actually accepted. SportsPilot does not automate bookmaker websites, submit bets, handle credentials or move funds. LIVE remains disabled.

## Complete lifecycle
1. A currently open PAPER decision is selected. Its event, market, selection, bookmaker, conservative model probability, reference price and authorized stake are immutable inputs to the manual record.
2. On acceptance, the user enters the minimum acceptable odds (computed from conservative probability and the 2% minimum net-EV floor), actual accepted odds and actual accepted stake. The repository revalidates all inputs, rejects prices below the floor and stakes above the PAPER authorization, then recalculates net EV and slippage.
3. If no bet was placed, a disposition is recorded with one of `not_placed`, `price_below_minimum`, `price_changed`, `bookmaker_rejected`, `expired` or `user_skipped`. The optional observed price is preserved. A decision can have only one accepted execution or one disposition.
4. An accepted bet remains open until the user records `won`, `lost`, `void` or `push` and supplies a result-source identifier. The source identifier is user-supplied evidence metadata; the app does not independently verify the external source.
5. Settlement atomically changes the execution state, appends an audit event and a settlement-return ledger entry. For won/lost outcomes, it also appends a manual learner observation. Void/push outcomes are accounted for financially but excluded from binary calibration.
6. Analytics reconcile the manual ledger, report conversion, open/settled stake, net profit, realized ROI, average slippage and Brier score from persisted learner observations.

## Accounting isolation
Manual executions, dispositions, events, ledger entries and learner observations live in `sportspilot_manual_execution.db`, separate from the PAPER database. Manual stake debits and settlement returns form an append-only signed cash-flow ledger. They never alter PAPER balance, PAPER exposure, PAPER settlements or PAPER learner observations.

## Idempotency and transaction safety
One decision can be accepted or disposed only once. Execution and disposition tables have unique decision keys. Acceptance inserts the execution, audit event and stake debit in one Room transaction. Settlement updates the execution and inserts its audit event, return entry and (for binary outcomes) learner observation in one Room transaction. Duplicate or invalid transitions fail closed. Schema migration 1→2 adds the disposition, ledger and learner tables and the prediction identity field.

## Quantitative definitions
- `net_EV = p_conservative × (accepted_odds − 1) × (1 − commission) − (1 − p_conservative)`.
- Minimum odds are derived so net EV is at least 2%; commission defaults to zero for a fixed-odds sportsbook and must not be invented.
- `slippage = accepted_odds / reference_odds − 1`; negative values indicate price deterioration.
- `realized_ROI = total settled net profit / total stake on settled bets`. Open stakes are reported separately and are not included in the ROI denominator.
- Conversion is accepted executions divided by accepted executions plus explicitly recorded dispositions. It is not a full funnel conversion metric until all detected opportunities are dispositioned.
- Brier score uses only persisted manual learner observations for settled won/lost outcomes and the conservative probability captured at decision time. The analytics reconciliation checks that every binary settled execution has exactly one matching learner observation. Void/push outcomes are excluded.

## Learner policy
Manual learner observations are persisted separately and are used for calibration diagnostics. They do not automatically retrain, approve or promote a model. No learner update is permitted from an open, un-settled, void/push, duplicate or unreconciled observation. Promotion still requires independent chronological walk-forward/OOS validation, adequate sample size and net profitability after costs.

## Limitations
- Manual price/stake/result capture is user-attested; there is no bookmaker confirmation API or automatic result-source verification.
- The manual ledger tracks cash-flow deltas for recorded bets; it is not an authoritative bookmaker wallet balance.
- The feature does not prove profitability. Prospective data, sufficient sample size, uncertainty intervals and independent validation are still required.
