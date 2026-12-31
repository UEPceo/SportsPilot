# SportsPilot

Android-native quantitative sports value-betting assistant with manual LIVE execution.

**Target operating mode:** LIVE recommendations; the user places every wager manually in the bookmaker official app/site and records the accepted price and stake. SportsPilot does not automate bookmaker websites, submit bets or move funds. Internal shadow/PAPER components are retained only for deterministic research, testing and reconciliation and are not an operating mode in the UI.

## Repository layout
- `android/`: Kotlin + Jetpack Compose application, Room persistence, authorized read-only Bwin ingestion, manual execution and bankroll controls.
- `engine/sportspilot-core/`: Rust probability, value, risk, portfolio, execution-preflight, in-play and FFI components.
- `research/`: Python data collection/research, quantitative metrics and chronological validation utilities.
- `docs/`: architecture, quantitative methodology, security, roadmap and implementation status.
- `.github/workflows/ci.yml`: Rust, Python and Android CI jobs.

## Development
- Rust: `cargo fmt --all`, `cargo clippy --workspace --all-targets -- -D warnings`, `cargo test --workspace`.
- Python: `python -m pip install -e ".[dev]"`, `pytest -q`, `ruff check research`.
- Android: `gradle testDebugUnitTest assembleDebug` (JDK 17, Android SDK and configured NDK).

See [docs/STATUS.md](docs/STATUS.md) for what is implemented versus partial, designed or blocked. Synthetic fixtures are not real bookmaker observations and cannot establish profitability.

No paid services or dependencies are required by the current implementation. No unauthorized bookmaker access, scraping, credential extraction, real-money execution or deployment is performed. A working LIVE recommendation feed still requires authorized provider access and an independently validated model; the current code must not be interpreted as ready to recommend real-money bets.
