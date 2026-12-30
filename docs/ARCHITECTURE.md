# Architecture
SportsPilot is an Android-hosted quantitative research and PAPER simulation app. Kotlin owns Android lifecycle, UI, local persistence, scheduling and notifications. Rust owns deterministic decision math and domain invariants. Python is offline-only for research, training and evaluation.

Dependency direction: provider adapters -> normalized observations -> models/calibration -> value -> risk -> portfolio -> PAPER decision -> ledger/settlement -> reconciliation -> learner. The learner consumes only closed and reconciled observations. Candidate models require independent validation before promotion.

This repository is a foundation, not a complete autonomous system. No external bookmaker feed, validated prediction model, JNI bridge, Room database or continuous runtime is claimed as integrated.
