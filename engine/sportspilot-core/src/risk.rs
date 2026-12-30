use crate::{probability::validate_probability, EngineError, EngineResult};

#[derive(Debug, Clone, Copy)]
pub struct RiskConfig {
    pub fractional_kelly: f64,
    pub max_stake_fraction: f64,
    pub min_stake: f64,
    pub max_stake: f64,
    pub max_total_exposure_fraction: f64,
    pub min_net_ev: f64,
}

#[derive(Debug, Clone, Copy)]
pub struct RiskInput {
    pub bankroll: f64,
    pub current_exposure: f64,
    pub probability: f64,
    pub odds: f64,
    pub net_ev: f64,
    pub model_validated: bool,
    pub odds_fresh: bool,
    pub market_open: bool,
}

#[derive(Debug, Clone, PartialEq)]
pub enum RiskDecision {
    Approved { stake: f64, raw_kelly_fraction: f64, applied_fraction: f64 },
    Rejected { reason: &'static str },
}

pub fn fractional_kelly(probability: f64, odds: f64, fraction: f64) -> EngineResult<f64> {
    let p = validate_probability(probability)?;
    if !odds.is_finite() || odds <= 1.0 || !fraction.is_finite()
        || !(0.0..=1.0).contains(&fraction) {
        return Err(EngineError::InvalidProbability);
    }
    Ok((((p * odds - 1.0) / (odds - 1.0)) * fraction).max(0.0))
}

pub fn authorize(input: RiskInput, config: RiskConfig) -> EngineResult<RiskDecision> {
    // Validate numeric inputs and configuration before any eligibility early-return.
    if !input.bankroll.is_finite()
        || input.bankroll <= 0.0
        || !input.current_exposure.is_finite()
        || input.current_exposure < 0.0
    {
        return Err(EngineError::InvalidBankroll);
    }
    validate_probability(input.probability)?;
    if !input.odds.is_finite() || input.odds <= 1.0 {
        return Err(EngineError::InvalidOdds);
    }
    if !input.net_ev.is_finite() || !config.min_net_ev.is_finite() {
        return Err(EngineError::InvalidCost);
    }
    if !(0.0..=1.0).contains(&config.max_stake_fraction)
        || !(0.0..=1.0).contains(&config.max_total_exposure_fraction)
        || !(0.0..=1.0).contains(&config.fractional_kelly)
        || !config.min_stake.is_finite()
        || config.min_stake < 0.0
        || !config.max_stake.is_finite()
        || config.max_stake < config.min_stake
    {
        return Err(EngineError::InvalidStake);
    }

    if !input.model_validated {
        return Ok(RiskDecision::Rejected { reason: "model_not_validated" });
    }
    if !input.odds_fresh {
        return Ok(RiskDecision::Rejected { reason: "stale_odds" });
    }
    if !input.market_open {
        return Ok(RiskDecision::Rejected { reason: "market_not_open" });
    }
    if input.net_ev <= config.min_net_ev {
        return Ok(RiskDecision::Rejected { reason: "insufficient_net_ev" });
    }

    let raw = fractional_kelly(input.probability, input.odds, 1.0)?;
    let applied = raw * config.fractional_kelly;
    let capacity =
        (input.bankroll * config.max_total_exposure_fraction - input.current_exposure).max(0.0);
    let stake = (input.bankroll * applied)
        .min(input.bankroll * config.max_stake_fraction)
        .min(config.max_stake)
        .min(capacity);
    if stake < config.min_stake {
        return Ok(RiskDecision::Rejected {
            reason: "stake_below_minimum_or_exposure_limit",
        });
    }
    Ok(RiskDecision::Approved {
        stake,
        raw_kelly_fraction: raw,
        applied_fraction: applied,
    })
}

/// Context required to evaluate a proposed stake against current portfolio state.
/// This is a read-only check, not an atomic reservation.
pub struct PortfolioAuthorization<'a> {
    pub exposure: &'a crate::portfolio::Exposure,
    pub limits: crate::portfolio::PortfolioLimits,
    pub event: &'a str,
    pub sport: &'a str,
    pub market: &'a str,
    pub bookmaker: &'a str,
    /// Explicit correlation bucket; no automatic correlation inference.
    pub risk_group: &'a str,
    pub drawdown_guard: Option<DrawdownGuard>,
    pub temporal_guard: Option<TemporalRiskGuard>,
}

/// Applies portfolio limits to a stake already sized by the core risk gates.
/// The caller must serialize check-and-reserve until durable transactional
/// reservation is implemented; this method alone is not concurrency-safe.
pub fn authorize_with_portfolio(
    input: RiskInput,
    config: RiskConfig,
    portfolio: PortfolioAuthorization<'_>,
) -> EngineResult<RiskDecision> {
    if let Some(guard) = portfolio.drawdown_guard {
        if guard.is_tripped()? {
            return Ok(RiskDecision::Rejected {
                reason: "drawdown_circuit_breaker",
            });
        }
    }
    let decision = authorize(input, config)?;
    if let RiskDecision::Approved { stake, .. } = decision {
        if let Some(guard) = portfolio.temporal_guard {
            match guard.evaluate(stake)? {
                TemporalRiskStatus::Allowed => {}
                TemporalRiskStatus::StaleSnapshot => {
                    return Ok(RiskDecision::Rejected { reason: "stale_temporal_risk_snapshot" });
                }
                TemporalRiskStatus::LimitReached => {
                    return Ok(RiskDecision::Rejected { reason: "temporal_risk_limit" });
                }
            }
        }
        if !portfolio.exposure.can_add_with_risk_group(
            crate::portfolio::ExposureProposal {
                event: portfolio.event, sport: portfolio.sport, market: portfolio.market,
                bookmaker: portfolio.bookmaker, risk_group: portfolio.risk_group, stake,
            },
            portfolio.limits,
        )? {
            return Ok(RiskDecision::Rejected {
                reason: "portfolio_exposure_limit",
            });
        }
        return Ok(decision);
    }
    Ok(decision)
}

/// Drawdown circuit breaker based on peak-to-current portfolio equity.
/// Equity snapshots must include settled balance and marked open exposure.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct DrawdownGuard {
    pub peak_equity: f64,
    pub current_equity: f64,
    pub max_drawdown_fraction: f64,
}

impl DrawdownGuard {
    pub fn drawdown_fraction(self) -> EngineResult<f64> {
        if !self.peak_equity.is_finite()
            || !self.current_equity.is_finite()
            || self.peak_equity <= 0.0
            || self.current_equity < 0.0
            || self.current_equity > self.peak_equity
        {
            return Err(EngineError::InvalidBankroll);
        }
        if !self.max_drawdown_fraction.is_finite()
            || !(0.0..=1.0).contains(&self.max_drawdown_fraction)
        {
            return Err(EngineError::InvalidStake);
        }
        Ok((self.peak_equity - self.current_equity) / self.peak_equity)
    }

    pub fn is_tripped(self) -> EngineResult<bool> {
        Ok(self.drawdown_fraction()? >= self.max_drawdown_fraction)
    }
}

/// Snapshot-driven temporal guard. The caller supplies a durable, rolling-window
/// snapshot; stale snapshots fail closed. All monetary values use bankroll currency.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct TemporalRiskGuard {
    pub now_epoch_seconds: u64,
    pub snapshot_epoch_seconds: u64,
    pub max_snapshot_age_seconds: u64,
    pub stake_in_window: f64,
    pub max_stake_in_window: f64,
    pub realized_loss_in_window: f64,
    pub max_realized_loss_in_window: f64,
    pub consecutive_losses: u32,
    pub max_consecutive_losses: u32,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TemporalRiskStatus {
    Allowed,
    StaleSnapshot,
    LimitReached,
}

impl TemporalRiskGuard {
    pub fn evaluate(self, proposed_stake: f64) -> EngineResult<TemporalRiskStatus> {
        if !proposed_stake.is_finite() || proposed_stake <= 0.0
            || !self.stake_in_window.is_finite() || self.stake_in_window < 0.0
            || !self.max_stake_in_window.is_finite() || self.max_stake_in_window <= 0.0
            || !self.realized_loss_in_window.is_finite() || self.realized_loss_in_window < 0.0
            || !self.max_realized_loss_in_window.is_finite() || self.max_realized_loss_in_window <= 0.0
            || self.max_consecutive_losses == 0
        {
            return Err(EngineError::InvalidStake);
        }
        if self.snapshot_epoch_seconds > self.now_epoch_seconds {
            return Err(EngineError::InvalidBankroll);
        }
        if self.now_epoch_seconds - self.snapshot_epoch_seconds > self.max_snapshot_age_seconds {
            return Ok(TemporalRiskStatus::StaleSnapshot);
        }
        if self.stake_in_window + proposed_stake > self.max_stake_in_window
            || self.realized_loss_in_window >= self.max_realized_loss_in_window
            || self.consecutive_losses >= self.max_consecutive_losses
        {
            return Ok(TemporalRiskStatus::LimitReached);
        }
        Ok(TemporalRiskStatus::Allowed)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::portfolio::{Exposure, PortfolioLimits};

    fn config() -> RiskConfig {
        RiskConfig {
            fractional_kelly: 0.25,
            max_stake_fraction: 0.02,
            min_stake: 1.0,
            max_stake: 25.0,
            max_total_exposure_fraction: 0.10,
            min_net_ev: 0.0,
        }
    }

    fn input() -> RiskInput {
        RiskInput {
            bankroll: 1_000.0, current_exposure: 0.0, probability: 0.6,
            odds: 2.0, net_ev: 0.1, model_validated: true,
            odds_fresh: true, market_open: true,
        }
    }

    fn limits() -> PortfolioLimits {
        PortfolioLimits {
            max_total: 100.0,
            max_event: 40.0,
            max_sport: 70.0,
            max_market: 50.0,
            max_bookmaker: 60.0,
            max_risk_group: 45.0,
        }
    }

    #[test]
    fn rejects_unvalidated_model() {
        let mut candidate = input();
        candidate.model_validated = false;
        assert_eq!(authorize(candidate, config()).unwrap(),
            RiskDecision::Rejected { reason: "model_not_validated" });
    }

    #[test]
    fn sizes_stake_with_fractional_kelly_and_caps() {
        match authorize(input(), config()).unwrap() {
            RiskDecision::Approved { stake, .. } => assert!(stake > 0.0 && stake <= 20.0),
            other => panic!("unexpected risk decision: {other:?}"),
        }
    }


    #[test]
    fn temporal_guard_blocks_stake_loss_streak_and_stale_snapshots() {
        let base = TemporalRiskGuard {
            now_epoch_seconds: 10_000, snapshot_epoch_seconds: 9_990,
            max_snapshot_age_seconds: 30, stake_in_window: 90.0,
            max_stake_in_window: 100.0, realized_loss_in_window: 10.0,
            max_realized_loss_in_window: 50.0, consecutive_losses: 2,
            max_consecutive_losses: 4,
        };
        assert_eq!(base.evaluate(5.0).unwrap(), TemporalRiskStatus::Allowed);
        assert_eq!(base.evaluate(15.0).unwrap(), TemporalRiskStatus::LimitReached);
        let stale = TemporalRiskGuard { snapshot_epoch_seconds: 9_900, ..base };
        assert_eq!(stale.evaluate(1.0).unwrap(), TemporalRiskStatus::StaleSnapshot);
        let loss_limit = TemporalRiskGuard { realized_loss_in_window: 50.0, ..base };
        assert_eq!(loss_limit.evaluate(1.0).unwrap(), TemporalRiskStatus::LimitReached);
        let streak = TemporalRiskGuard { consecutive_losses: 4, ..base };
        assert_eq!(streak.evaluate(1.0).unwrap(), TemporalRiskStatus::LimitReached);
    }

    #[test]
    fn integrated_authorization_blocks_temporal_limit() {
        let exposure = Exposure::default();
        let decision = authorize_with_portfolio(input(), config(), PortfolioAuthorization {
            exposure: &exposure, limits: limits(), event: "event-1",
            sport: "football", market: "winner", bookmaker: "book-a",
            risk_group: "bucket-1", drawdown_guard: None,
            temporal_guard: Some(TemporalRiskGuard {
                now_epoch_seconds: 1_000, snapshot_epoch_seconds: 1_000,
                max_snapshot_age_seconds: 60, stake_in_window: 85.0,
                max_stake_in_window: 100.0, realized_loss_in_window: 0.0,
                max_realized_loss_in_window: 50.0, consecutive_losses: 0,
                max_consecutive_losses: 3,
            }),
        }).unwrap();
        assert_eq!(decision, RiskDecision::Rejected { reason: "temporal_risk_limit" });
    }

    #[test]
    fn drawdown_guard_trips_at_configured_threshold() {
        let guard = DrawdownGuard {
            peak_equity: 1_000.0,
            current_equity: 900.0,
            max_drawdown_fraction: 0.10,
        };
        assert_eq!(guard.drawdown_fraction().unwrap(), 0.10);
        assert!(guard.is_tripped().unwrap());
    }

    #[test]
    fn portfolio_authorization_blocks_when_drawdown_guard_is_tripped() {
        let exposure = Exposure::default();
        let decision = authorize_with_portfolio(
            input(),
            config(),
            PortfolioAuthorization {
                exposure: &exposure,
                limits: limits(),
                event: "event-1",
                sport: "football",
                market: "winner",
                bookmaker: "book-a",
                risk_group: "bucket-1",
                temporal_guard: None,
                drawdown_guard: Some(DrawdownGuard {
                    peak_equity: 1_000.0,
                    current_equity: 850.0,
                    max_drawdown_fraction: 0.10,
                }),
            },
        )
        .unwrap();
        assert_eq!(
            decision,
            RiskDecision::Rejected {
                reason: "drawdown_circuit_breaker",
            }
        );
    }

    #[test]
    fn authorize_validates_numeric_inputs_before_eligibility_gates() {
        let mut candidate = input();
        candidate.model_validated = false;
        candidate.odds = f64::NAN;
        assert_eq!(authorize(candidate, config()), Err(EngineError::InvalidOdds));
    }

    #[test]
    fn drawdown_guard_stays_open_below_threshold() {
        let guard = DrawdownGuard {
            peak_equity: 1_000.0,
            current_equity: 901.0,
            max_drawdown_fraction: 0.10,
        };
        assert!(!guard.is_tripped().unwrap());
    }

    #[test]
    fn drawdown_guard_rejects_invalid_equity_and_threshold() {
        let invalid_equity = DrawdownGuard {
            peak_equity: 0.0,
            current_equity: 0.0,
            max_drawdown_fraction: 0.10,
        };
        assert_eq!(invalid_equity.is_tripped(), Err(EngineError::InvalidBankroll));

        let invalid_threshold = DrawdownGuard {
            peak_equity: 1_000.0,
            current_equity: 900.0,
            max_drawdown_fraction: f64::NAN,
        };
        assert_eq!(invalid_threshold.is_tripped(), Err(EngineError::InvalidStake));
    }

    #[test]
    fn integrated_authorization_rejects_event_limit_breach() {
        let mut exposure = Exposure::default();
        exposure.add_with_dimensions("event-1", "football", "winner", "book-a", 35.0).unwrap();
        let decision = authorize_with_portfolio(
            input(), config(), PortfolioAuthorization {
                exposure: &exposure, limits: limits(), event: "event-1",
                sport: "football", market: "winner", bookmaker: "book-a", risk_group: "bucket-1", drawdown_guard: None, temporal_guard: None,
            },
        ).unwrap();
        assert_eq!(decision, RiskDecision::Rejected {
            reason: "portfolio_exposure_limit",
        });
    }

    #[test]
    fn integrated_authorization_approves_within_all_limits() {
        let exposure = Exposure::default();
        assert!(matches!(
            authorize_with_portfolio(
                input(), config(), PortfolioAuthorization {
                    exposure: &exposure, limits: limits(), event: "event-1",
                    sport: "football", market: "winner", bookmaker: "book-a", risk_group: "bucket-1", drawdown_guard: None,, temporal_guard: None,
                },
            ).unwrap(),
            RiskDecision::Approved { .. }
        ));
    }
}
