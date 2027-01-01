use crate::{probability::validate_probability,EngineError,EngineResult};
#[derive(Debug,Clone,Copy,PartialEq)]
pub struct ValueAssessment{pub probability:f64,pub odds:f64,pub costs_per_unit:f64,pub gross_ev:f64,pub net_ev:f64,pub fair_odds:f64,pub break_even_probability:f64}
pub fn net_expected_value(p:f64,o:f64,c:f64)->EngineResult<f64>{let p=validate_probability(p)?;if !o.is_finite()||o<=1.0{return Err(EngineError::InvalidOdds)}if !c.is_finite()||!(0.0..1.0).contains(&c){return Err(EngineError::InvalidCost)}Ok(p*(o-1.0)-(1.0-p)-c)}
pub fn assess(p:f64,o:f64,c:f64)->EngineResult<ValueAssessment>{let p=validate_probability(p)?;let net=net_expected_value(p,o,c)?;Ok(ValueAssessment{probability:p,odds:o,costs_per_unit:c,gross_ev:p*(o-1.0)-(1.0-p),net_ev:net,fair_odds:if p>0.0{1.0/p}else{f64::INFINITY},break_even_probability:(1.0+c)/o})}
pub fn conservative_probability(p:f64,se:f64,z:f64)->EngineResult<f64>{let p=validate_probability(p)?;if !se.is_finite()||se<0.0||!z.is_finite()||z<0.0{return Err(EngineError::InvalidProbability)}Ok((p-z*se).clamp(0.0,1.0))}
