# Manual execution and reconciliation

## Purpose
SportsPilot may prepare and evaluate an opportunity in PAPER, but it does not place a real-money bet. The user places the bet independently in the bookmaker's official application/site and records the actual accepted price and stake in SportsPilot.

## Separation of accounting domains
Manual execution records are stored in the dedicated `sportspilot_manual_execution.db` database. They do not debit or credit the PAPER bankroll, alter PAPER exposure, or change the simulated PAPER decision. This prevents real-money observations from contaminating the simulated ledger.

## Acceptance gate
A manual execution can be recorded only against an existing open PAPER decision. The minimum acceptable odds are derived from the conservative probability and a 2% minimum net-EV floor (with an explicit commission assumption). The accepted decimal odds must meet or exceed this computed threshold; the UI does not let the user lower it. The accepted stake cannot exceed the stake authorized by the PAPER risk decision. Inputs must be finite and valid. Net EV is recalculated from the conservative probability, accepted odds and explicit commission rate; the default commission is zero for a fixed-odds sportsbook and must not be assumed for an exchange.

## Audit and idempotency
One manual execution is allowed per PAPER decision. The execution ID is a deterministic SHA-256 digest of the decision key. State changes are accompanied by append-only audit events. Duplicate submissions fail closed. The accepted odds, accepted stake, reference odds, minimum odds, slippage and net EV are preserved.

## Settlement
Manual settlement requires an explicit outcome and non-empty result source identifier. Won/lost/void/push are supported. Gross return and net profit are calculated from the accepted stake and accepted odds. The settlement does not mutate PAPER ledger or exposure.

## Important limitations
- This is a manual evidence capture path, not a bookmaker integration or autonomous execution adapter.
- The user must verify the accepted price and stake in the bookmaker before recording them.
- No credentials, browser automation, scraping, session manipulation or payment activity is used.
- Manual outcomes must be based on a verified result source; no outcome is inferred.
- The feature does not establish profitability. Execution slippage, missed opportunities, rejection rate and realized net ROI require prospective evidence.
