# SportsPilot

Android-native quantitative sports value-betting research and PAPER simulation system.

**Target operating mode:** continuous PAPER. **Current runtime:** stopped / not yet integrated. **LIVE:** disabled; no real-money execution implementation exists.

## Repository layout
- `android/`: Kotlin + Jetpack Compose application shell.
- `engine/sportspilot-core/`: deterministic Rust probability, value, risk, portfolio, PAPER, ledger, reconciliation and learner primitives.
- `research/`: offline Python metrics and chronological validation utilities.
- `docs/`: architecture, quantitative methodology, security, roadmap and verified status.
- `.github/workflows/ci.yml`: Rust, Python and Android CI jobs.

## Development
- Rust: `cargo fmt --all`, `cargo clippy --workspace --all-targets -- -D warnings`, `cargo test --workspace`.
- Python: `python -m pip install -e ".[dev]"`, `pytest -q`, `ruff check research`.
- Android: `gradle assembleDebug` (Gradle 8.9+, JDK 17, Android SDK).

See [docs/STATUS.md](docs/STATUS.md) for what is implemented versus partial, designed or blocked. Synthetic fixtures are not real bookmaker observations and cannot establish profitability.

No unauthorized bookmaker access, scraping, credential extraction, real-money execution or deployment is performed.
