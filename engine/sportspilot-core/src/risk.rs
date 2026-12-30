use crate::{probability::validate_probability,EngineError,EngineResult};
#[derive(Debug,Clone,Copy)]pub struct RiskConfig{pub fractional_kelly:f64,pub max_stake_fraction:f64,pub min_stake:f64,pub max_stake:f64,pub max_total_exposure_fraction:f64,pub min_net_ev:f64}
#[derive(Debug,Clone,PartialEq)]pub enum RiskDecision{Approved{stake:f64,raw_kelly_fraction:f64,applied_fraction:f64},Rejected{reason:&'static str}}
pub fn fractional_kelly(p:f64,o:f64,f:f64)->EngineResult<f64>{let p=validate_probability(p)?;if !o.is_finite()||o<=1.0||!f.is_finite()||!(0.0..=1.0).contains(&f){return Err(EngineError::InvalidProbability)}Ok((((p*o-1.0)/(o-1.0))*f).max(0.0))}
pub fn authorize(bankroll:f64,exposure:f64,p:f64,odds:f64,net_ev:f64,c:RiskConfig,model_valid:bool,fresh:bool,open:bool)->EngineResult<RiskDecision>{
 if !bankroll.is_finite()||bankroll<=0.0||!exposure.is_finite()||exposure<0.0{return Err(EngineError::InvalidBankroll)}
 if !model_valid{return Ok(RiskDecision::Rejected{reason:"model_not_validated"})}if !fresh{return Ok(RiskDecision::Rejected{reason:"stale_odds"})}if !open{return Ok(RiskDecision::Rejected{reason:"market_not_open"})}if !net_ev.is_finite()||net_ev<=c.min_net_ev{return Ok(RiskDecision::Rejected{reason:"insufficient_net_ev"})}
 if !(0.0..=1.0).contains(&c.max_stake_fraction)||!(0.0..=1.0).contains(&c.max_total_exposure_fraction)||!(0.0..=1.0).contains(&c.fractional_kelly)||c.min_stake<0.0||c.max_stake<c.min_stake{return Err(EngineError::InvalidStake)}
 let raw=fractional_kelly(p,odds,1.0)?;let applied=raw*c.fractional_kelly;let capacity=(bankroll*c.max_total_exposure_fraction-exposure).max(0.0);let stake=(bankroll*applied).min(bankroll*c.max_stake_fraction).min(c.max_stake).min(capacity);
 if stake<c.min_stake{return Ok(RiskDecision::Rejected{reason:"stake_below_minimum_or_exposure_limit"})}Ok(RiskDecision::Approved{stake,raw_kelly_fraction:raw,applied_fraction:applied})
}
