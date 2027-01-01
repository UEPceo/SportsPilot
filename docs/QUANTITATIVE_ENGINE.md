# Quantitative engine
Rust is the source of truth for deterministic probability, value and risk calculations. Inputs are validated for finiteness and domain constraints. Floating-point functions are initial research primitives; monetary persistence should use integer minor units or fixed-point decimal representations at the application boundary.

No-vig currently supports proportional normalization only. Shin and power methods are future implementations and must not be silently approximated by proportional normalization.
