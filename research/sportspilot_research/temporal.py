from __future__ import annotations

import pandas as pd


def chronological_split(
    frame: pd.DataFrame, timestamp_column: str, test_fraction: float = 0.2
) -> tuple[pd.DataFrame, pd.DataFrame]:
    """Split by timestamp without shuffling; invalid timestamps are rejected."""
    if timestamp_column not in frame:
        raise ValueError(f"missing timestamp column: {timestamp_column}")
    if not 0 < test_fraction < 1:
        raise ValueError("test_fraction must be between 0 and 1")
    timestamps = pd.to_datetime(frame[timestamp_column], utc=True, errors="coerce")
    if timestamps.isna().any():
        raise ValueError("timestamps must be valid and non-null")
    ordered = frame.assign(_sp_ts=timestamps).sort_values("_sp_ts", kind="stable")
    if len(ordered) < 2:
        raise ValueError("at least two observations are required")
    cut = max(1, min(len(ordered) - 1, int(len(ordered) * (1 - test_fraction))))
    return ordered.iloc[:cut].drop(columns="_sp_ts"), ordered.iloc[cut:].drop(columns="_sp_ts")
