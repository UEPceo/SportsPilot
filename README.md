# SportsPilot

Android-native quantitative sports value-betting research and PAPER simulation system.

**Initial operating mode:** continuous PAPER. **LIVE:** disabled and not implemented for execution.

## Status

This repository is being initialized from the SportsPilot master specification. See [`docs/ROADMAP.md`](docs/ROADMAP.md) and [`docs/STATUS.md`](docs/STATUS.md) for verified implementation status. Synthetic fixtures are explicitly labeled and must never be represented as bookmaker observations.

## Architecture

- `android/`: native Kotlin/Jetpack Compose application and local runtime.
- `engine/`: deterministic Rust quantitative core.
- `research/`: offline Python research and validation.
- `docs/`: architecture, safety, quantitative methodology, and roadmap.
- `.github/workflows/`: continuous integration.

No real-money betting, bookmaker automation, credential collection, or deployment is performed by this project.