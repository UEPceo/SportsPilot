# Match intelligence data contract

The Python research package implements an as-of diagnostic builder in `sportspilot_research.match_intelligence`.

- `SourceCapability` records declared sport/competition/data coverage, update cadence, historical depth, request limit and licensed use. A capability declaration is not proof of a configured credential or live access.
- `FeatureObservation` requires event/feature/provider identity and timezone-aware published, observed and received timestamps. Optional validity end is also timezone-aware.
- `build_match_diagnostic` filters by exact event identity, excludes records published/observed/received after the decision timestamp, rejects expired and stale records, and reports missing required features.
- Conflicting eligible values from different providers are surfaced explicitly. The builder does not silently choose one as ground truth; any conflict makes the diagnostic ineligible for strategy use.

This is a provider-neutral validation boundary, not a connected provider adapter. Network clients, credentials, rate-limit enforcement, raw payload persistence, event mapping and source-specific parsing remain to be implemented. All historical replays must use the exact information set available at decision time.
