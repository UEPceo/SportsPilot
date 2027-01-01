use crate::{ledger::Ledger,EngineError,EngineResult};
pub fn reconcile(ledger:&Ledger,independent_balance:f64,tolerance:f64)->EngineResult<()>{if !independent_balance.is_finite()||!tolerance.is_finite()||tolerance<0.0{return Err(EngineError::ReconciliationMismatch)}if (ledger.balance()-independent_balance).abs()>tolerance{return Err(EngineError::ReconciliationMismatch)}Ok(())}
