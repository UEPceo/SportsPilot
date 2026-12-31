use crate::{devig::{remove_vig, DevigMethod}, EngineError, EngineResult};

#[derive(Debug, Clone, PartialEq)]
pub struct MarketQuote {
    pub source_id: String,
    pub event_id: String,
    pub market_key: String,
    pub selection_key: String,
    pub decimal_odds: f64,
    pub observed_at_ms: i64,
    pub received_at_ms: i64,
    pub available: bool,
    pub is_exchange: bool,
    pub commission_rate: f64,
}

#[derive(Debug, Clone, PartialEq)]
pub struct MarketReference {
    pub fair_probability: f64,
    pub source_count: usize,
    pub source_ids: Vec<String>,
    pub newest_received_at_ms: i64,
    pub dispersion: f64,
}

pub fn aggregate_reference(quotes: &[MarketQuote], method: DevigMethod, now_ms: i64, max_age_ms: i64) -> EngineResult<MarketReference> {
    if now_ms < 0 || max_age_ms < 0 { return Err(EngineError::InvalidStake); }
    let mut groups: std::collections::BTreeMap<String, Vec<&MarketQuote>> = std::collections::BTreeMap::new();
    for q in quotes {
        if q.event_id.trim().is_empty() || q.market_key.trim().is_empty() || q.selection_key.trim().is_empty() || q.source_id.trim().is_empty() {
            return Err(EngineError::IneligibleObservation);
        }
        if q.observed_at_ms > now_ms || q.received_at_ms > now_ms { continue; }
        if now_ms - q.received_at_ms > max_age_ms || !q.available { continue; }
        if !q.decimal_odds.is_finite() || q.decimal_odds <= 1.0 || !q.commission_rate.is_finite() || !(0.0..1.0).contains(&q.commission_rate) {
            continue;
        }
        groups.entry(q.source_id.clone()).or_default().push(q);
    }
    let mut estimates = Vec::new();
    let mut source_ids = Vec::new();
    let mut newest = 0;
    for (source, rows) in groups {
        let first = rows[0];
        let same_market: Vec<&MarketQuote> = rows.into_iter().filter(|q| q.event_id == first.event_id && q.market_key == first.market_key).collect();
        let outcomes: Vec<f64> = same_market.iter().map(|q| q.decimal_odds).collect();
        if outcomes.len() < 2 { continue; }
        let fair = remove_vig(&outcomes, method)?;
        if let Some(index) = same_market.iter().position(|q| q.selection_key == first.selection_key) {
            let selected = &same_market[index];
            let commission_adjusted = fair.probabilities[index];
            estimates.push(commission_adjusted);
            source_ids.push(source);
            newest = newest.max(selected.received_at_ms);
        }
    }
    if estimates.is_empty() { return Err(EngineError::IneligibleObservation); }
    let mean = estimates.iter().sum::<f64>() / estimates.len() as f64;
    let dispersion = (estimates.iter().map(|p| (p - mean).powi(2)).sum::<f64>() / estimates.len() as f64).sqrt();
    Ok(MarketReference { fair_probability: mean, source_count: estimates.len(), source_ids, newest_received_at_ms: newest, dispersion })
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct ClvMeasurement {
    pub entry_odds: f64,
    pub closing_fair_probability: f64,
    pub closing_fair_odds: f64,
    pub clv_fraction: f64,
    pub clv_probability_points: f64,
}

pub fn calculate_clv(entry_odds: f64, closing_fair_probability: f64) -> EngineResult<ClvMeasurement> {
    if !entry_odds.is_finite() || entry_odds <= 1.0 { return Err(EngineError::InvalidOdds); }
    if !closing_fair_probability.is_finite() || !(0.0..1.0).contains(&closing_fair_probability) { return Err(EngineError::InvalidProbability); }
    let entry_implied = 1.0 / entry_odds;
    let closing_odds = 1.0 / closing_fair_probability;
    Ok(ClvMeasurement {
        entry_odds,
        closing_fair_probability,
        closing_fair_odds: closing_odds,
        clv_fraction: entry_odds / closing_odds - 1.0,
        clv_probability_points: closing_fair_probability - entry_implied,
    })
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum LineSignal { Stable, Stale, SteamAgainst, SteamFor, InsufficientHistory }

pub fn classify_line(now_ms: i64, quote_age_ms: i64, max_age_ms: i64, entry_fair_probability: f64, current_fair_probability: f64, steam_threshold: f64) -> EngineResult<LineSignal> {
    if now_ms < 0 || quote_age_ms < 0 || max_age_ms < 0 || !entry_fair_probability.is_finite() || !current_fair_probability.is_finite() || !(0.0..1.0).contains(&entry_fair_probability) || !(0.0..1.0).contains(&current_fair_probability) || !steam_threshold.is_finite() || !(0.0..1.0).contains(&steam_threshold) {
        return Err(EngineError::InvalidProbability);
    }
    if quote_age_ms > max_age_ms { return Ok(LineSignal::Stale); }
    let move_size = current_fair_probability - entry_fair_probability;
    if move_size >= steam_threshold { return Ok(LineSignal::SteamFor); }
    if move_size <= -steam_threshold { return Ok(LineSignal::SteamAgainst); }
    Ok(LineSignal::Stable)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn clv_positive_when_closing_fair_price_shortens() {
        let clv = calculate_clv(2.2, 0.5).unwrap();
        assert!((clv.clv_fraction - 0.1).abs() < 1e-12);
        assert!(clv.clv_probability_points > 0.0);
    }
    #[test] fn stale_and_steam_are_distinguished() {
        assert_eq!(classify_line(100, 2_000, 1_000, 0.5, 0.55, 0.03).unwrap(), LineSignal::Stale);
        assert_eq!(classify_line(100, 100, 1_000, 0.5, 0.55, 0.03).unwrap(), LineSignal::SteamFor);
        assert_eq!(classify_line(100, 100, 1_000, 0.5, 0.44, 0.03).unwrap(), LineSignal::SteamAgainst);
    }
}
