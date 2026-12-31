# LIVE manual execution, bankroll, ledger, reconciliation and learning

## Operating boundary
The only user-facing operating mode is LIVE with manual execution. SportsPilot may recommend a wager, but the user independently places it in Bwin's official application/site and records the price and stake actually accepted. SportsPilot never submits bets, automates bookmaker websites or moves funds. Internal PAPER/shadow components remain available only for research, deterministic testing and reconciliation; they are not an operating mode in the UI. A recommendation is blocked unless authorized Bwin prices and an approved model are available.

## Complete lifecycle
1. A currently eligible internal candidate is selected; its source and model evidence must be verified before it can be presented as a LIVE recommendation. Its event, market, selection, bookmaker, conservative model probability, reference price and authorized stake are immutable inputs to the manual record.
2. The opportunity card exposes `He apostado`. After the user has independently placed the wager in Bwin, the confirmation panel requires the actual accepted odds and stake. The actual-odds field starts blank intentionally; the reference/recommended price is never copied into it. The user can cancel without writing an execution. The minimum acceptable odds are computed from conservative probability and the 2% minimum net-EV floor. The repository revalidates all inputs and captures the exact quote key, Bwin source, observed price and receipt timestamp. The quote must be open, identity-matched and no older than 30 seconds; the final manual ledger transaction rechecks that persisted quote evidence and the accepted price against the minimum. This does not constitute bookmaker-side execution confirmation; accepted price/stake remain user-attested. The Risk Engine applies exposure caps by event/sport/market/bookmaker/explicit risk group/portfolio, plus rolling 24-hour and seven-day loss budgets and a four-consecutive-loss stop. Net EV and slippage are recalculated from the actual accepted price.
3. If no bet was placed, a disposition is recorded with one of `not_placed`, `price_below_minimum`, `price_changed`, `bookmaker_rejected`, `expired` or `user_skipped`. The optional observed price is preserved. A decision can have only one accepted execution or one disposition.
4. An accepted bet remains open until the user records `won`, `lost`, `void` or `push` and supplies a result-source identifier. The source identifier is user-supplied evidence metadata; the app does not independently verify the external source.
5. Settlement atomically changes the execution state, appends an audit event and a settlement-return ledger entry. For won/lost outcomes, it also appends a manual learner observation. Void/push outcomes are accounted for financially but excluded from binary calibration.
6. Analytics reconcile the manual ledger, report conversion, open/settled stake, net profit, realized ROI, average slippage and Brier score from persisted learner observations.

## Accounting isolation
The complete Bwin bankroll baseline, manual executions, dispositions, events, cash-flow ledger and learner observations live in `sportspilot_manual_execution.db`, separate from internal PAPER research data. The user enters the full Bwin account balance once. Stake debits and settlement returns update the account balance through an append-only signed ledger. Deposits, withdrawals or externally corrected balance changes must be recorded as signed, reason-tagged adjustments; the baseline is never silently overwritten.

## Idempotency and transaction safety
One decision can be accepted or disposed only once. Execution and disposition tables have unique decision keys. Acceptance inserts the execution, audit event and stake debit in one Room transaction. Settlement updates the execution and inserts its audit event, return entry and (for binary outcomes) learner observation in one Room transaction. Duplicate or invalid transitions fail closed. Schema migration 1→2 adds the disposition, ledger and learner tables and the prediction identity field.

## Bankroll and Risk Engine

- The entered amount is the full Bwin account bankroll, not a smaller sub-budget.
- Available balance is opening bankroll plus all signed ledger movements. Open stakes have already been debited from this balance and are also reported as a separate exposure measure.
- Equity is available balance plus open stake exposure.
- Initial policy: 0.25× Kelly, maximum 2% equity per wager, 5% equity per event and 20% aggregate open exposure. These are conservative starting guardrails, not empirically optimized parameters.
- Stake is the minimum of fractional-Kelly sizing, the single-wager cap, remaining event cap, remaining aggregate exposure cap and available balance.
- The Room transaction rechecks available balance, per-wager, per-event and aggregate exposure limits before accepting a recorded execution. Duplicate or stale reservations fail closed.
- The balance input initializes the account. Later deposits/withdrawals are signed ledger adjustments with a mandatory reason. The app does not claim to synchronize the Bwin wallet automatically.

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
- The feature does not prove profitability. Prospective data, sufficient sample size, uncertainty intervals and independent validation are still required. No validated model or authorized live Bwin feed has yet been confirmed, so this code must not be interpreted as a weekend-ready source of betting recommendations.
