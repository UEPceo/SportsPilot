# LaLiga historical results archive

SportsPilot can reconstruct a reproducible LaLiga results archive from the
OpenFootball Spain repository:

- Source: https://github.com/openfootball/espana
- Competition file: `{season}/1-liga.txt`
- Coverage in the importer: 2012/13 through 2026/27 (the current season is partial).
- Source licence: CC0 1.0 Universal (see upstream `LICENSE.md`).

Generate the normalized JSONL file from a network-enabled research environment:

```bash
python -m sportspilot_research.openfootball_archive \
  --output data/la_liga_openfootball.jsonl
```

The importer records match identity, competition season (by source file),
matchday, team names and stable normalized team IDs, Spanish local kickoff
converted to UTC, and full-time score. It skips unplayed fixtures. It sorts
records chronologically and rejects duplicate match identities.

## Temporal-integrity limitation

The upstream archive does **not** provide a trustworthy result-publication
timestamp or the time at which SportsPilot captured the result. Consequently,
the importer writes `last_updated: null` rather than fabricating one.
The existing strict walk-forward builder excludes these records from its
point-in-time information sets. They may be used for historical descriptive
statistics and exploratory model development, but not as proof of leakage-free
historical calibration or market edge.

For strict walk-forward validation, SportsPilot must accumulate immutable
provider snapshots containing at least `published_at` (or provider
`lastUpdated`) and local `received_at`, in addition to the match kickoff and
result. A conservative synthetic timestamp is not an acceptable substitute.

Team IDs are deterministic hashes of normalized source names. The same club
may appear under different historical display names; a reviewed alias/canonical
team registry is required before longitudinal team-level features are treated
as authoritative. Always inspect season row counts and unresolved aliases
before research use.

The archive contains results only. It does not provide bookmaker prices,
closing-line snapshots, injuries, lineups, xG or executable odds. No profitability
or betting-edge conclusion can be drawn from it alone.
