use crate::{EngineError,EngineResult};
pub fn implied_probability(odds:f64)->EngineResult<f64>{if !odds.is_finite()||odds<=1.0{return Err(EngineError::InvalidOdds)}Ok(1.0/odds)}
pub fn overround(odds:&[f64])->EngineResult<f64>{if odds.is_empty(){return Err(EngineError::InvalidOdds)}Ok(odds.iter().try_fold(0.0,|s,o|implied_probability(*o).map(|p|s+p))?-1.0)}
pub fn proportional_no_vig(odds:&[f64])->EngineResult<Vec<f64>>{if odds.is_empty(){return Err(EngineError::InvalidOdds)}let raw:Vec<f64>=odds.iter().map(|o|implied_probability(*o)).collect::<EngineResult<_>>()?;let sum:f64=raw.iter().sum();if !sum.is_finite()||sum<=0.0{return Err(EngineError::InvalidProbability)}Ok(raw.into_iter().map(|p|p/sum).collect())}
pub fn validate_probability(p:f64)->EngineResult<f64>{if !p.is_finite()||!(0.0..=1.0).contains(&p){return Err(EngineError::InvalidProbability)}Ok(p)}
