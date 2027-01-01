//! Mega Fire Blaze Roulette descriptive statistics.
//! This module never predicts independent future spins from past frequencies.
use serde::{Deserialize, Serialize};

const POCKETS: usize = 37;

#[derive(Debug, Clone, Deserialize)]
pub struct Spin {
    pub pocket: u8,
    #[serde(default)]
    pub fire_numbers: Vec<u8>,
    #[serde(default)]
    pub timestamp_ms: i64,
    #[serde(default)]
    pub source: String,
    #[serde(default)]
    pub confidence: f64,
    #[serde(default)]
    pub confirmed: bool,
}

#[derive(Debug, Clone, Serialize)]
pub struct NumberStat {
    pub number: u8,
    pub count: u64,
    pub observed_rate: f64,
    pub expected_count: f64,
    pub wilson_low: f64,
    pub wilson_high: f64,
    pub deviation_z: f64,
}

#[derive(Debug, Clone, Serialize)]
pub struct Analysis {
    pub spins: usize,
    pub excluded_unconfirmed: usize,
    pub pocket_counts: Vec<u64>,
    pub fire_counts: Vec<u64>,
    pub number_stats: Vec<NumberStat>,
    pub chi_square: f64,
    pub chi_square_p_value: Option<f64>,
    pub chi_square_valid: bool,
    pub theoretical_probability: f64,
    pub base_straight_up_net_ev: f64,
    pub fire_observations: usize,
    pub note: String,
}

fn wilson(k: u64, n: u64) -> (f64, f64) {
    if n == 0 { return (0.0, 1.0); }
    let z = 1.959_963_984_540_054_f64;
    let nf = n as f64;
    let p = k as f64 / nf;
    let d = 1.0 + z*z/nf;
    let center = (p + z*z/(2.0*nf))/d;
    let half = z*((p*(1.0-p)/nf + z*z/(4.0*nf*nf)).sqrt())/d;
    ((center-half).max(0.0), (center+half).min(1.0))
}

// Regularized upper incomplete gamma Q(a,x), used for chi-square survival probability.
fn gamma_q(a: f64, x: f64) -> f64 {
    if x <= 0.0 { return 1.0; }
    if a <= 0.0 { return f64::NAN; }
    let gln = ln_gamma(a);
    if x < a + 1.0 {
        let mut ap = a;
        let mut sum = 1.0/a;
        let mut del = sum;
        for _ in 0..10_000 {
            ap += 1.0;
            del *= x/ap;
            sum += del;
            if del.abs() < sum.abs()*1e-14 { break; }
        }
        let p = sum*(-x + a*x.ln() - gln).exp();
        (1.0-p).clamp(0.0,1.0)
    } else {
        let tiny = 1e-300;
        let mut b = x + 1.0 - a;
        let mut c = 1.0/tiny;
        let mut d = 1.0/b.max(tiny);
        let mut h = d;
        for i in 1..10_000 {
            let fi = i as f64;
            let an = -fi*(fi-a);
            b += 2.0;
            d = an*d+b;
            if d.abs() < tiny { d = tiny; }
            c = b+an/c;
            if c.abs() < tiny { c = tiny; }
            d = 1.0/d;
            let delta = d*c;
            h *= delta;
            if (delta-1.0).abs() < 1e-14 { break; }
        }
        ( (-x + a*x.ln() - gln).exp()*h ).clamp(0.0,1.0)
    }
}

// Lanczos log-gamma approximation.
fn ln_gamma(z: f64) -> f64 {
    let c: [f64; 8] = [
        676.5203681218851, -1259.1392167224028, 771.3234287776531,
        -176.6150291621406, 12.507343278686905, -0.13857109526572012,
        9.984_369_578_019_572e-6, 1.5056327351493116e-7
    ];
    if z < 0.5 {
        return std::f64::consts::PI.ln()
            - (std::f64::consts::PI*z).sin().ln() - ln_gamma(1.0-z);
    }
    let zm = z-1.0;
    let mut x = 0.999_999_999_999_809_9;
    for (i, v) in c.iter().enumerate() { x += v/(zm+i as f64+1.0); }
    let t = zm+7.5;
    0.5*(2.0*std::f64::consts::PI).ln() + (zm+0.5)*t.ln()-t+x.ln()
}

pub fn analyze(spins: &[Spin]) -> Result<Analysis, &'static str> {
    let mut counts = vec![0_u64; POCKETS];
    let mut fire = vec![0_u64; POCKETS];
    let mut accepted = 0_usize;
    let mut excluded = 0_usize;
    let mut fire_observations = 0_usize;

    for s in spins {
        if s.pocket as usize >= POCKETS { return Err("pocket_out_of_range"); }
        if !s.confirmed || !s.confidence.is_finite() || s.confidence < 0.0 || s.confidence > 1.0 {
            excluded += 1;
            continue;
        }
        counts[s.pocket as usize] += 1;
        accepted += 1;
        let mut seen = [false; POCKETS];
        for n in &s.fire_numbers {
            if *n as usize >= POCKETS { return Err("fire_number_out_of_range"); }
            if !seen[*n as usize] {
                fire[*n as usize] += 1;
                fire_observations += 1;
                seen[*n as usize] = true;
            }
        }
    }

    let n = accepted as f64;
    let p0 = 1.0/POCKETS as f64;
    let expected = n*p0;
    let chi = if accepted == 0 { 0.0 } else {
        counts.iter().map(|c| {
            let d = *c as f64-expected;
            d*d/expected
        }).sum()
    };
    // Pearson chi-square asymptotics are not reported when any expected cell count is < 5.
    let chi_valid = expected >= 5.0;
    let p_value = if chi_valid { Some(gamma_q(18.0, chi/2.0)) } else { None };
    let number_stats = (0..POCKETS).map(|i| {
        let c = counts[i];
        let (lo,hi) = wilson(c, accepted as u64);
        let rate = if accepted == 0 { 0.0 } else { c as f64/n };
        let sd = (n*p0*(1.0-p0)).sqrt();
        NumberStat {
            number: i as u8, count: c, observed_rate: rate,
            expected_count: expected, wilson_low: lo, wilson_high: hi,
            deviation_z: if sd > 0.0 {(c as f64-expected)/sd} else {0.0},
        }
    }).collect();

    Ok(Analysis {
        spins: accepted, excluded_unconfirmed: excluded,
        pocket_counts: counts, fire_counts: fire, number_stats,
        chi_square: chi, chi_square_p_value: p_value, chi_square_valid: chi_valid,
        theoretical_probability: p0,
        // Playtech's stated 29:1 straight-up payout; excludes Fire feature payouts.
        base_straight_up_net_ev: 30.0*p0-1.0,
        fire_observations,
        note: "Descriptive only. Past frequency does not alter the next spin probability. P-value is exploratory and must be adjusted for repeated testing; Fire feature EV is not included.".to_string(),
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    fn spin(p: u8) -> Spin {
        Spin { pocket:p, fire_numbers:vec![], timestamp_ms:0, source:"test".into(), confidence:1.0, confirmed:true }
    }
    #[test] fn fair_reference_and_payout_are_explicit() {
        let a = analyze(&[]).unwrap();
        assert_eq!(a.spins,0);
        assert!((a.theoretical_probability-1.0/37.0).abs()<1e-12);
        assert!((a.base_straight_up_net_ev+7.0/37.0).abs()<1e-12);
    }
    #[test] fn counts_and_unconfirmed_exclusion() {
        let mut s=spin(7); s.fire_numbers=vec![7,12,12];
        let mut u=spin(7); u.confirmed=false;
        let a=analyze(&[s,u]).unwrap();
        assert_eq!(a.spins,1); assert_eq!(a.excluded_unconfirmed,1);
        assert_eq!(a.pocket_counts[7],1); assert_eq!(a.fire_counts[12],1);
        assert!(a.chi_square_p_value.is_none());
    }
    #[test] fn invalid_pocket_is_rejected() {
        assert_eq!(analyze(&[spin(37)]).unwrap_err(),"pocket_out_of_range");
    }
}
