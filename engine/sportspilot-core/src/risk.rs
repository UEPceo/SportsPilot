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
    if !input.bankroll.is_finite() || input.bankroll <= 0.0
        || !input.current_exposure.is_finite() || input.current_exposure < 0.0 {
        return Err(EngineError::InvalidBankroll);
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
    if !input.net_ev.is_finite() || !config.min_net_ev.is_finite()
        || input.net_ev <= config.min_net_ev {
        return Ok(RiskDecision::Rejected { reason: "insufficient_net_ev" });
    }
    if !(0.0..=1.0).contains(&config.max_stake_fraction)
        || !(0.0..=1.0).contains(&config.max_total_exposure_fraction)
        || !(0.0..=1.0).contains(&config.fractional_kelly)
        || !config.min_stake.is_finite() || config.min_stake < 0.0
        || !config.max_stake.is_finite() || config.max_stake < config.min_stake {
        return Err(EngineError::InvalidStake);
    }
    let raw = fractional_kelly(input.probability, input.odds, 1.0)?;
    let applied = raw * config.fractional_kelly;
    let capacity = (input.bankroll * config.max_total_exposure_fraction - input.current_exposure).max(0.0);
    let stake = (input.bankroll * applied)
        .min(input.bankroll * config.max_stake_fraction)
        .min(config.max_stake)
        .min(capacity);
    if stake < config.min_stake {
        return Ok(RiskDecision::Rejected { reason: "stake_below_minimum_or_exposure_limit" });
    }
    Ok(RiskDecision::Approved { stake, raw_kelly_fraction: raw, applied_fraction: applied })
}

#[cfg(test)]
mod tests {
    use super::*;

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

    #[test]
    fn rejects_unvalidated_model() {
        let input = RiskInput {
            bankroll: 1_000.0, current_exposure: 0.0, probability: 0.6,
            odds: 2.0, net_ev: 0.1, model_validated: false,
            odds_fresh: true, market_open: true,
        };
        assert_eq!(authorize(input, config()).unwrap(),
            RiskDecision::Rejected { reason: "model_not_validated" });
    }

    #[test]
    fn sizes_stake_with_fractional_kelly_and_caps() {
        let input = RiskInput {
            bankroll: 1_000.0, current_exposure: 0.0, probability: 0.6,
            odds: 2.0, net_ev: 0.1, model_validated: true,
            odds_fresh: true, market_open: true,
        };
        match authorize(input, config()).unwrap() {
            RiskDecision::Approved { stake, .. } => assert!(stake > 0.0 && stake <= 20.0),
            other => panic!("unexpected risk decision: {other:?}"),
        }
    }
}
