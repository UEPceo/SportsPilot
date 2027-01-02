//! Mega Fire Blaze Roulette descriptive statistics.
//! This module never predicts independent future spins from past frequencies.
use serde::{Deserialize, Serialize};
use std::collections::VecDeque;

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
    #[serde(default)]
    pub fire_confirmed: bool,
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
pub struct FireNumberStat {
    pub number: u8,
    pub fire_hits: u64,
    pub observed_rate: f64,
    pub posterior_rate: f64,
    pub wilson_low: f64,
    pub wilson_high: f64,
    pub familywise_wilson_low: f64,
    pub familywise_wilson_high: f64,
    pub lift_vs_baseline: f64,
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
    pub fire_baseline_probability: f64,
    pub fire_number_stats: Vec<FireNumberStat>,
    pub edge_screen: EdgeScreen,
    pub note: String,
}

fn wilson_with_z(k: u64, n: u64, z: f64) -> (f64, f64) {
    if n == 0 { return (0.0, 1.0); }
    let nf = n as f64;
    let p = k as f64 / nf;
    let d = 1.0 + z*z/nf;
    let center = (p + z*z/(2.0*nf))/d;
    let half = z*((p*(1.0-p)/nf + z*z/(4.0*nf*nf)).sqrt())/d;
    ((center-half).max(0.0), (center+half).min(1.0))
}

fn wilson(k: u64, n: u64) -> (f64, f64) {
    wilson_with_z(k, n, 1.959_963_984_540_054_f64)
}

// Bonferroni-adjusted two-sided 95% family-wise intervals for 37 pockets.
// z=3.21 is slightly conservative for alpha/37 and avoids false discovery
// from simply ranking the most extreme of 37 noisy estimates.
fn wilson_familywise(k: u64, n: u64) -> (f64, f64) {
    wilson_with_z(k, n, 3.21)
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


#[derive(Debug, Clone, Serialize)]
pub struct EdgeScreen {
    pub status: String,
    pub candidate_number: Option<u8>,
    pub discovery_spins: usize,
    pub holdout_spins: usize,
    pub holdout_hits: usize,
    pub holdout_rate: f64,
    pub holdout_wilson_low: f64,
    pub holdout_wilson_high: f64,
    pub conservative_straight_up_net_ev: f64,
    pub actionable: bool,
    pub reason: String,
}

pub fn analyze(spins: &[Spin]) -> Result<Analysis, &'static str> {
    let mut counts = vec![0_u64; POCKETS];
    let mut fire = vec![0_u64; POCKETS];
    let mut accepted = 0_usize;
    let mut excluded = 0_usize;
    let mut fire_observations = 0_usize;
    let mut chronological = Vec::<u8>::new();

    for s in spins {
        if s.pocket as usize >= POCKETS { return Err("pocket_out_of_range"); }
        if !s.confirmed || !s.confidence.is_finite() || s.confidence < 0.0 || s.confidence > 1.0 {
            excluded += 1;
            continue;
        }
        counts[s.pocket as usize] += 1;
        chronological.push(s.pocket);
        accepted += 1;
        for n in &s.fire_numbers {
            if *n as usize >= POCKETS { return Err("fire_number_out_of_range"); }
        }
        if s.fire_confirmed {
            fire_observations += 1;
            let mut seen = [false; POCKETS];
            for n in &s.fire_numbers {
                if !seen[*n as usize] {
                    fire[*n as usize] += 1;
                    seen[*n as usize] = true;
                }
            }
        }
    }

    // Fire incidence is analysed separately from winning-pocket frequency.
    // Unknown/unverified Fire OCR rows are excluded, never interpreted as zero.
    let fire_trials = fire_observations as f64;
    let fire_total = fire.iter().sum::<u64>() as f64;
    let fire_baseline_probability = if fire_trials > 0.0 {
        (fire_total / (fire_trials * POCKETS as f64)).clamp(0.0, 1.0)
    } else { 0.0 };
    // Weak Beta prior (effective sample size 74) shrinks noisy per-pocket rates
    // toward the observed table-wide Fire incidence; this is ranking for review,
    // not a forecast. Wilson intervals remain unshrunk and expose uncertainty.
    let prior_strength = 74.0;
    let fire_number_stats = (0..POCKETS).map(|i| {
        let hits = fire[i];
        let observed_rate = if fire_observations > 0 { hits as f64 / fire_trials } else { 0.0 };
        let posterior_rate = if fire_observations > 0 {
            (hits as f64 + fire_baseline_probability * prior_strength)
                / (fire_trials + prior_strength)
        } else { 0.0 };
        let (wilson_low, wilson_high) = wilson(hits, fire_observations as u64);
        let (familywise_wilson_low, familywise_wilson_high) =
            wilson_familywise(hits, fire_observations as u64);
        FireNumberStat {
            number: i as u8,
            fire_hits: hits,
            observed_rate,
            posterior_rate,
            wilson_low,
            wilson_high,
            familywise_wilson_low,
            familywise_wilson_high,
            lift_vs_baseline: if fire_baseline_probability > 0.0 {
                observed_rate / fire_baseline_probability - 1.0
            } else { 0.0 },
        }
    }).collect::<Vec<_>>();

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
    // Chronological discovery/holdout split: choose one candidate on the first half,
    // then evaluate that frozen candidate only on the later untouched half.
    // The holdout is not used to rank candidates or tune parameters.
    let split = chronological.len() / 2;
    let discovery = &chronological[..split];
    let holdout = &chronological[split..];
    let mut discovery_counts = [0_u64; POCKETS];
    for pocket in discovery { discovery_counts[*pocket as usize] += 1; }
    let candidate = (0..POCKETS)
        .max_by(|a,b| discovery_counts[*a].cmp(&discovery_counts[*b]).then_with(|| b.cmp(a)));
    let (candidate_hits, holdout_low, holdout_high, holdout_rate) = if let Some(number) = candidate {
        let hits = holdout.iter().filter(|p| **p as usize == number).count() as u64;
        let (lo, hi) = wilson(hits, holdout.len() as u64);
        (hits as usize, lo, hi, if holdout.is_empty() { 0.0 } else { hits as f64 / holdout.len() as f64 })
    } else { (0, 0.0, 1.0, 0.0) };
    // A straight-up at 29:1 needs p > 1/30 to have positive gross EV.
    // This screen is deliberately non-actionable: a historical split is not prospective replication.
    let edge_screen = EdgeScreen {
        status: if discovery.len() >= 500 && holdout.len() >= 1_000 && holdout_low > 1.0/30.0 {
            "candidate_requires_prospective_replication".to_string()
        } else { "no_bet_insufficient_evidence".to_string() },
        candidate_number: candidate.map(|n| n as u8),
        discovery_spins: discovery.len(),
        holdout_spins: holdout.len(),
        holdout_hits: candidate_hits,
        holdout_rate,
        holdout_wilson_low: holdout_low,
        holdout_wilson_high: holdout_high,
        conservative_straight_up_net_ev: 30.0 * holdout_low - 1.0,
        actionable: false,
        reason: "A discovery/holdout split can screen one frozen candidate, but cannot authorize a bet. Require a pre-registered prospective replication on later untouched spins, stable table/session identity, verified payout rules and complete Fire-feature EV.".to_string(),
    };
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
        fire_baseline_probability,
        fire_number_stats,
        edge_screen,
        note: "Descriptive only. Past frequency does not alter the next spin probability. P-value is exploratory and must be adjusted for repeated testing; Fire feature EV is not included.".to_string(),
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    fn spin(p: u8) -> Spin {
        Spin { pocket:p, fire_numbers:vec![], timestamp_ms:0, source:"test".into(), confidence:1.0, confirmed:true, fire_confirmed:false }
    }
    #[test] fn fair_reference_and_payout_are_explicit() {
        let a = analyze(&[]).unwrap();
        assert_eq!(a.spins,0);
        assert!((a.theoretical_probability-1.0/37.0).abs()<1e-12);
        assert!((a.base_straight_up_net_ev+7.0/37.0).abs()<1e-12);
    }
    #[test] fn counts_and_unconfirmed_exclusion() {
        let mut s=spin(7); s.fire_numbers=vec![7,12,12]; s.fire_confirmed=true;
        let mut u=spin(7); u.confirmed=false;
        let a=analyze(&[s,u]).unwrap();
        assert_eq!(a.spins,1); assert_eq!(a.excluded_unconfirmed,1);
        assert_eq!(a.pocket_counts[7],1); assert_eq!(a.fire_counts[12],1);
        assert!(a.chi_square_p_value.is_none());
    }


    #[test]
    fn fire_rank_uses_only_verified_rows_and_shrinks_small_samples() {
        let mut data = Vec::new();
        for i in 0..40 {
            let mut row = spin((i % 37) as u8);
            row.fire_confirmed = true;
            row.fire_numbers = if i < 12 { vec![7, 11] } else { vec![3, 9] };
            data.push(row);
        }
        let mut unknown = spin(5);
        unknown.fire_numbers = vec![7];
        unknown.fire_confirmed = false;
        data.push(unknown);

        let a = analyze(&data).unwrap();
        assert_eq!(a.fire_observations, 40);
        assert_eq!(a.fire_number_stats[7].fire_hits, 12);
        assert_eq!(a.fire_number_stats[11].fire_hits, 12);
        assert_eq!(a.fire_number_stats[5].fire_hits, 0);
        assert!(a.fire_number_stats[7].posterior_rate > a.fire_baseline_probability);
        assert!(a.fire_number_stats[7].wilson_low < a.fire_number_stats[7].observed_rate);
        assert!(a.fire_number_stats[7].wilson_high > a.fire_number_stats[7].observed_rate);
        assert!(a.fire_number_stats[7].familywise_wilson_low <= a.fire_number_stats[7].wilson_low);
        assert!(a.fire_number_stats[7].familywise_wilson_high >= a.fire_number_stats[7].wilson_high);
    }

    #[test]
    fn unverified_fire_ocr_is_not_counted_as_a_zero_fire_observation() {
        let mut unknown = spin(12);
        unknown.fire_numbers = vec![];
        unknown.fire_confirmed = false;
        let mut verified = spin(12);
        verified.fire_numbers = vec![3, 9];
        verified.fire_confirmed = true;
        let a = analyze(&[unknown, verified]).unwrap();
        assert_eq!(a.spins, 2);
        assert_eq!(a.fire_observations, 1);
        assert_eq!(a.fire_counts[3], 1);
        assert_eq!(a.fire_counts[9], 1);
    }
    #[test]
    fn discovery_holdout_never_authorizes_bet_without_prospective_replication() {
        let mut data = Vec::new();
        // Strong artificial pocket-7 bias in both halves, used only to test the screen.
        for i in 0..4_000 {
            let pocket = if i % 2 == 0 { 7 } else { (i % 36) as u8 };
            data.push(spin(pocket));
        }
        let a = analyze(&data).unwrap();
        assert_eq!(a.edge_screen.candidate_number, Some(7));
        assert!(a.edge_screen.holdout_spins >= 1_000);
        assert!(a.edge_screen.holdout_wilson_low > 1.0/30.0);
        assert!(!a.edge_screen.actionable);
        assert_eq!(a.edge_screen.status, "candidate_requires_prospective_replication");
    }

    #[test]
    fn insufficient_sample_never_produces_actionable_recommendation() {
        let a = analyze(&(0..100).map(|i| spin((i % 37) as u8)).collect::<Vec<_>>()).unwrap();
        assert_eq!(a.edge_screen.status, "no_bet_insufficient_evidence");
        assert!(!a.edge_screen.actionable);
    }
    #[test] fn invalid_pocket_is_rejected() {
        assert_eq!(analyze(&[spin(37)]).unwrap_err(),"pocket_out_of_range");
    }
}



#[derive(Debug, Clone, Deserialize)]
pub struct SimulationConfig {
    #[serde(default = "default_sim_spins")] pub spins: usize,
    #[serde(default = "default_pick_count")] pub picks: usize,
    #[serde(default = "default_fire_min")] pub fire_min: usize,
    #[serde(default = "default_fire_max")] pub fire_max: usize,
    #[serde(default = "default_seed")] pub seed: u64,
    #[serde(default = "default_warmup")] pub warmup: usize,
    #[serde(default = "default_window_size")] pub window_size: usize,
}
fn default_sim_spins() -> usize { 1_000 }
fn default_pick_count() -> usize { 5 }
fn default_fire_min() -> usize { 2 }
fn default_fire_max() -> usize { 3 }
fn default_seed() -> u64 { 0x5350_4f52_5453_5049 }
fn default_warmup() -> usize { 100 }
fn default_window_size() -> usize { 100 }

#[derive(Debug, Clone, Serialize)]
pub struct SimulationReport {
    pub simulated_spins: usize,
    pub warmup_spins: usize,
    pub window_size: usize,
    pub picks_per_spin: usize,
    pub fire_count_min: usize,
    pub fire_count_max: usize,
    pub seed: u64,
    pub winner_hits: usize,
    pub winner_hit_rate: f64,
    pub winner_hit_wilson_low: f64,
    pub winner_hit_wilson_high: f64,
    pub random_winner_baseline: f64,
    pub fire_hits: usize,
    pub fire_hit_rate: f64,
    pub random_fire_baseline: f64,
    pub any_fire_revealed_rate: f64,
    pub observed_wheel_counts: Vec<u64>,
    pub note: String,
}

struct SimRng(u64);
impl SimRng {
    fn next(&mut self) -> u64 {
        // xorshift64*: deterministic, reproducible simulation only; not cryptographic.
        let mut x = self.0;
        x ^= x >> 12; x ^= x << 25; x ^= x >> 27;
        self.0 = x;
        x.wrapping_mul(0x2545_F491_4F6C_DD1D)
    }
    fn below(&mut self, n: usize) -> usize { (self.next() % n as u64) as usize }
}

pub fn simulate(config: &SimulationConfig) -> Result<SimulationReport, &'static str> {
    if config.spins == 0 || config.spins > 1_000_000 { return Err("invalid_simulation_spin_count"); }
    if config.picks == 0 || config.picks > 37 { return Err("invalid_pick_count"); }
    if config.fire_min > config.fire_max || config.fire_max > 36 { return Err("invalid_fire_count_range"); }
    if config.warmup > 100_000 { return Err("invalid_warmup"); }
    if config.window_size == 0 || config.window_size > 100_000 { return Err("invalid_window_size"); }
    let actual_seed = if config.seed == 0 { default_seed() } else { config.seed };
    let mut rng = SimRng(actual_seed);
    let mut counts = [0_u64; POCKETS];
    let mut history = VecDeque::<usize>::new();
    let mut hits = 0_usize;
    let mut fire_hits = 0_usize;
    let mut any_fire = 0_usize;
    let mut evaluated = 0_usize;

    for turn in 0..(config.warmup + config.spins) {
        let winner = rng.below(POCKETS);
        let fire_count = if config.fire_min == config.fire_max { config.fire_min }
            else { config.fire_min + rng.below(config.fire_max - config.fire_min + 1) };
        let mut fires = [false; POCKETS];
        let mut assigned = 0;
        while assigned < fire_count {
            let n = rng.below(POCKETS);
            if !fires[n] { fires[n] = true; assigned += 1; }
        }

        if turn >= config.warmup {
            // Historical-frequency strategy, strictly using prior spins (no look-ahead).
            // Deterministic tie-break by pocket number.
            let mut ranked: Vec<usize> = (0..POCKETS).collect();
            ranked.sort_by(|a,b| counts[*b].cmp(&counts[*a]).then_with(|| a.cmp(b)));
            let selected = &ranked[..config.picks];
            if selected.contains(&winner) { hits += 1; }
            if selected.iter().any(|n| fires[*n]) { fire_hits += 1; }
            if fires.iter().any(|v| *v) { any_fire += 1; }
            evaluated += 1;
        }
        counts[winner] += 1;
        history.push_back(winner);
        if history.len() > config.window_size {
            if let Some(oldest) = history.pop_front() { counts[oldest] -= 1; }
        }
    }

    let (lo, hi) = wilson(hits as u64, evaluated as u64);
    let fire_range = config.fire_max - config.fire_min + 1;
    let random_fire_baseline = (config.fire_min..=config.fire_max).map(|fire_count| {
        1.0 - (0..config.picks).map(|i| (37.0-fire_count as f64-i as f64)/(37.0-i as f64)).product::<f64>()
    }).sum::<f64>() / fire_range as f64;
    Ok(SimulationReport {
        simulated_spins: evaluated, warmup_spins: config.warmup, window_size: config.window_size, picks_per_spin: config.picks,
        fire_count_min: config.fire_min, fire_count_max: config.fire_max, seed: actual_seed,
        winner_hits: hits, winner_hit_rate: hits as f64/evaluated as f64,
        winner_hit_wilson_low: lo, winner_hit_wilson_high: hi,
        random_winner_baseline: config.picks as f64/37.0,
        fire_hits, fire_hit_rate: fire_hits as f64/evaluated as f64,
        random_fire_baseline, any_fire_revealed_rate: any_fire as f64/evaluated as f64,
        observed_wheel_counts: counts.to_vec(),
        note: "Synthetic null test: each winner is independent uniform 0..36; Fire numbers are independently sampled without replacement. Picks use prior-frequency ranking only. This is not a forecast or evidence of real Bwin edge; Fire-count range is an explicit simulation assumption, not a verified game rule.".to_string(),
    })
}

#[cfg(test)]
mod simulation_tests {
    use super::*;
    #[test] fn thousand_spin_simulation_is_reproducible_and_bounded() {
        let cfg = SimulationConfig { spins: 1_000, picks: 5, fire_min: 2, fire_max: 3, seed: 42, warmup: 100, window_size: 100 };
        let a = simulate(&cfg).unwrap();
        let b = simulate(&cfg).unwrap();
        assert_eq!(a.winner_hits, b.winner_hits);
        assert_eq!(a.fire_hits, b.fire_hits);
        assert_eq!(a.simulated_spins, 1_000);
        assert!((0.0..=1.0).contains(&a.winner_hit_rate));
        assert!((0.0..=1.0).contains(&a.fire_hit_rate));
        assert_eq!(a.observed_wheel_counts.iter().sum::<u64>(), 100);
        assert_eq!(a.window_size, 100);
    }
    #[test] fn simulation_rejects_invalid_configuration() {
        assert_eq!(simulate(&SimulationConfig { spins:0, ..Default::default() }).unwrap_err(),"invalid_simulation_spin_count");
    }
}
impl Default for SimulationConfig {
    fn default() -> Self { Self { spins:default_sim_spins(), picks:default_pick_count(), fire_min:default_fire_min(), fire_max:default_fire_max(), seed:default_seed(), warmup:default_warmup(), window_size:default_window_size() } }
}
