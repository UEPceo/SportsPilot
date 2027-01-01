import pytest

from sportspilot_research.latency import summarize_latency


def test_latency_profile_reports_tail_and_stale_rates():
    result = summarize_latency([10, 20, 30, 200], [50, 100, 2_000, 10], quote_age_budget_ms=500, latency_budget_ms=100)
    assert result.sample_size == 4
    assert result.p99_ms > result.p50_ms
    assert result.stale_quote_rate == 0.25
    assert result.over_budget_rate == 0.25


def test_latency_profile_rejects_misaligned_samples():
    with pytest.raises(ValueError):
        summarize_latency([10], [10, 20], quote_age_budget_ms=10, latency_budget_ms=10)