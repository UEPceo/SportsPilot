# SportsPilot multi-league market reference architecture

## Supported priority competitions

| football-data.org | The Odds API sport key | Display name |
|---|---|---|
| PD | soccer_spain_la_liga | LaLiga |
| PL | soccer_epl | Premier League |
| BL1 | soccer_germany_bundesliga | Bundesliga |
| SA | soccer_italy_serie_a | Serie A |
| FL1 | soccer_france_ligue_one | Ligue 1 |
| DED | soccer_netherlands_eredivisie | Eredivisie |

One registry drives the Android scanner, football-data ingestion and odds requests. Each match carries the football-data competition code in its raw record; Room sportId namespaces the league; model identity is suffixed by competition. No cross-league pooling is allowed in the current Poisson research baseline.

## Free provider policy

### football-data.org
The free tier covers 12 competitions, delayed scores/schedules and 10 requests/minute. A manual six-league sync performs two calls per league (standings and matches), spacing each league batch by 15.5 seconds. The user must initiate it. A 403/429 or empty response is reported per league; no fallback league is substituted.

### The Odds API
The user's existing key is stored encrypted by Android Keystore. Free tier advertises 500 credits/month. GET /sports is a zero-credit catalogue check; one EU-region h2h request for one soccer competition costs one credit and returns all available bookmakers for that region. A six-league scan therefore costs up to six credits, with the current 50-credit reserve leaving at most 450 credits available to this feature. No automatic odds polling, automatic retry or raw quote retention is enabled.

The Android scanner requires at least two distinct bookmaker quotes, each with a complete 1X2 market, market timestamp no older than 120 seconds, and no more than 30 seconds skew between bookmaker timestamps. It de-vigs each bookmaker's 1X2 prices independently, aggregates fair probabilities by median and shows the best reference price separately. This identifies market/model disagreement; because all bookmaker prices are delivered through one aggregator, it is not two independent data vendors.

## What counts as an opportunity

The current scanner compares a league-specific research Poisson estimate against the multi-book reference consensus. It labels a 2 percentage-point probability gap and 2% indicative EV as a research candidate only. The EV is calculated against the best reference bookmaker price, not Bwin's executable price. This is not a betting recommendation, not net EV after the user's actual bookmaker costs, and not a claim of profitability.

To promote an opportunity into a user-facing LIVE/manual recommendation, SportsPilot still requires:
- an approved, calibrated, out-of-sample model for that exact competition and market;
- authorized Bwin access and a current executable quote for the same event/selection;
- verified timestamp semantics and source freshness;
- applicable commission/fees and market limits;
- two independent reference sources or a separately justified benchmark policy;
- exact event/market mapping, risk checks and auditable evidence.

## Free independent secondary source candidate

Betfair Exchange API offers a free Delayed App Key for development/private customers, but the delayed data is variable (1–180 second snapshots). It requires a Betfair account, application key and session token; Spanish Exchange access is available to registered Spanish Exchange customers. It is suitable for a separate delayed research benchmark if the user later supplies/authorizes the credentials, not for current executable odds or time-critical LIVE signals. No Betfair integration or credentials are assumed by this change.

## Operational use

1. In Ajustes → Conexiones, save the existing football-data.org token and choose “actualizar seis ligas”.
2. Save The Odds API key and check its catalogue.
3. In Oportunidades, choose one of the six competition chips and manually query “cuotas EU”.
4. Treat the results as research-only until the full model and executable Bwin gates above are met.

No provider key is embedded in source, no key is printed to logs, and no APK is published until CI and signing compatibility are verified.
