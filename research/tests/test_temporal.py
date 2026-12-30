import pandas as pd
import pytest

from sportspilot_research.temporal import chronological_split


def test_split_is_chronological_without_shuffle():
    frame = pd.DataFrame({"time": ["2025-01-03", "2025-01-01", "2025-01-02"], "x": [3, 1, 2]})
    train, test = chronological_split(frame, "time", 1 / 3)
    assert train["x"].tolist() == [1, 2]
    assert test["x"].tolist() == [3]


def test_invalid_timestamp_is_rejected():
    with pytest.raises(ValueError):
        chronological_split(pd.DataFrame({"time": ["bad"]}), "time")
