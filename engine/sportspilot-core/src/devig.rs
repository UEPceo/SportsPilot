use crate::{EngineError, EngineResult};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DevigMethod { Proportional, Power, Shin }

#[derive(Debug, Clone, PartialEq)]
pub struct FairProbabilities {
    pub probabilities: Vec<f64>,
    pub overround: f64,
    pub method: DevigMethod,
    pub parameter: Option<f64>,
}

pub fn remove_vig(odds: &[f64], method: DevigMethod) -> EngineResult<FairProbabilities> {
    if odds.len() < 2 { return Err(EngineError::InvalidOdds); }
    let raw: Vec<f64> = odds.iter().map(|o| {
        if !o.is_finite() || *o <= 1.0 { return Err(EngineError::InvalidOdds); }
        Ok(1.0 / *o)
    }).collect::<EngineResult<_>>()?;
    let sum: f64 = raw.iter().sum();
    if !sum.is_finite() || sum <= 0.0 { return Err(EngineError::InvalidProbability); }
    let (probabilities, parameter) = match method {
        DevigMethod::Proportional => (raw.iter().map(|p| p / sum).collect::<Vec<_>>(), None),
        DevigMethod::Power => {
            let mut low = 0.0;
            let mut high = 64.0;
            for _ in 0..160 {
                let mid = (low + high) / 2.0;
                let total: f64 = raw.iter().map(|p| p.powf(mid)).sum();
                if total > 1.0 { low = mid; } else { high = mid; }
            }
            let exponent = (low + high) / 2.0;
            (raw.iter().map(|p| p.powf(exponent)).collect(), Some(exponent))
        }
        DevigMethod::Shin => {
            let mut low = 0.0;
            let mut high = 0.999_999;
            for _ in 0..160 {
                let z = (low + high) / 2.0;
                let total: f64 = raw.iter().map(|q| shin_probability(*q, sum, z)).sum();
                if total > 1.0 { low = z; } else { high = z; }
            }
            let z = (low + high) / 2.0;
            (raw.iter().map(|q| shin_probability(*q, sum, z)).collect(), Some(z))
        }
    };
    let total: f64 = probabilities.iter().sum();
    if probabilities.iter().any(|p| !p.is_finite() || *p < 0.0) || (total - 1.0).abs() > 1e-8 {
        return Err(EngineError::InvalidProbability);
    }
    Ok(FairProbabilities { probabilities, overround: sum - 1.0, method, parameter })
}

fn shin_probability(q: f64, sum: f64, z: f64) -> f64 {
    ((z * z + 4.0 * (1.0 - z) * q * q / sum).sqrt() - z) / (2.0 * (1.0 - z))
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn proportional_power_and_shin_are_normalized() {
        let odds = [1.91, 3.55, 4.2];
        for method in [DevigMethod::Proportional, DevigMethod::Power, DevigMethod::Shin] {
            let fair = remove_vig(&odds, method).unwrap();
            assert!((fair.probabilities.iter().sum::<f64>() - 1.0).abs() < 1e-8);
            assert!(fair.probabilities.iter().all(|p| *p > 0.0 && *p < 1.0));
            assert!(fair.overround > 0.0);
        }
    }
    #[test] fn rejects_invalid_or_incomplete_market() {
        assert_eq!(remove_vig(&[2.0], DevigMethod::Power), Err(EngineError::InvalidOdds));
        assert_eq!(remove_vig(&[2.0, f64::NAN], DevigMethod::Shin), Err(EngineError::InvalidOdds));
    }
}
