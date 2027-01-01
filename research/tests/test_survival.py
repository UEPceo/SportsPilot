import pytest

from sportspilot_research.survival import simulate_survival


def test_survival_simulation_is_reproducible_and_stresses_half_edge():
    returns = [0.08, -0.10, 0.05, -0.08, 0.12, -0.04] * 20
    a = simulate_survival(returns, paths=500, steps=100, seed=7, edge_scale=0.5)
    b = simulate_survival(returns, paths=500, steps=100, seed=7, edge_scale=0.5)
    assert a == b
    assert 0 <= a.probability_of_ruin <= 1
    assert 0 <= a.median_max_drawdown <= 1
    assert a.fifth_percentile_terminal_bankroll > 0


def test_survival_rejects_unbounded_or_unsafe_inputs():
    with pytest.raises(ValueError):
        simulate_survival([0.1], paths=100)
    with pytest.raises(ValueError):
        simulate_survival([0.1, -0.2], stake_fraction=0.5, paths=100)
    with pytest.raises(ValueError):
        simulate_survival([0.1, -10.0], stake_fraction=0.25, paths=100)