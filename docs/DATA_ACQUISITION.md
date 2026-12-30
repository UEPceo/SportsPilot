# Sports data acquisition

SportsPilot uses provider adapters with explicit authorization, coverage, provenance, request limits and temporal semantics. The first implementation target is the official Bwin/Entain Sports API V2; its client is read-only and remains disabled until partner approval and account-issued credentials exist.

Every received record must retain:
- provider and provider record ID;
- event/sport/competition/market/selection identity;
- provider publication/update timestamp when actually supplied;
- local received-at timestamp;
- raw response version/cursor and capture batch ID;
- data license/approval reference and retention policy.

Never infer provider publication time from local receive time. A record without a provider timestamp may be usable for a live observation captured at receive time, but must not be backdated into historical model features or CLV.

Provider-specific polling constraints are mandatory. The Bwin client follows its minimum polling intervals, one-session-per-sport rule, Full/Delta semantics, next cursor and response caching requirements. Do not poll faster than documented limits. Do not scrape bookmaker websites or use session/browser automation.

A source is not production-ready until access terms, scope of use, coverage, retention, data freshness, rate limits and failure behavior are documented and approved.
