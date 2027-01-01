//! Deterministic quantitative core. No network, time, persistence or execution side effects.
pub mod android_jni;
pub mod devig;
pub mod execution;
pub mod ffi;
pub mod in_play;
pub mod learner;
pub mod ledger;
pub mod market;
pub mod paper;
pub mod pipeline;
pub mod portfolio;
pub mod probability;
pub mod reconciliation;
pub mod risk;
pub mod roulette;
pub mod strategy;
pub mod value;
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum EngineError { InvalidOdds, InvalidProbability, InvalidCost, InvalidBankroll, InvalidStake, DuplicateDecision, InsufficientBankroll, ReconciliationMismatch, IneligibleObservation }
pub type EngineResult<T> = Result<T, EngineError>;
#[cfg(test)]
mod tests {
 use crate::{probability, value};
 #[test] fn implied_and_no_vig() {
  assert!((probability::implied_probability(2.0).unwrap()-0.5).abs()<1e-12);
  let p=probability::proportional_no_vig(&[2.0,2.0]).unwrap();
  assert!((p[0]-0.5).abs()<1e-12);
 }
 #[test] fn net_ev_subtracts_cost() {
  assert!((value::net_expected_value(0.55,2.0,0.01).unwrap()-0.09).abs()<1e-12);
 }
}
