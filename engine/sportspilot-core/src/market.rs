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
    pub reference_eligible: bool,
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

#[derive(Debug, Clone, Copy)]
pub struct MarketReferenceRequest<'a> {
    pub event_id: &'a str,
    pub market_key: &'a str,
    pub selection_key: &'a str,
    pub method: DevigMethod,
    pub now_ms: i64,
    pub max_age_ms: i64,
    pub expected_outcome_count: Option<usize>,
}

pub fn aggregate_reference(
    quotes: &[MarketQuote], event_id: &str, market_key: &str, selection_key: &str,
    method: DevigMethod, now_ms: i64, max_age_ms: i64,
) -> EngineResult<MarketReference> {
    aggregate_reference_with_request(quotes, MarketReferenceRequest {
        event_id, market_key, selection_key, method, now_ms, max_age_ms,
        expected_outcome_count: None,
    })
}

/// Aggregate only complete source groups; set expected_outcome_count for markets
/// whose mutually exclusive outcome cardinality is known.
pub fn aggregate_reference_with_request(
    quotes: &[MarketQuote], request: MarketReferenceRequest<'_>,
) -> EngineResult<MarketReference> {
    if request.expected_outcome_count.is_some_and(|count| count < 2) {
        return Err(EngineError::IneligibleObservation);
    }
    use std::collections::{BTreeMap, BTreeSet};
    let MarketReferenceRequest { event_id, market_key, selection_key, method, now_ms, max_age_ms, expected_outcome_count } = request;
    if event_id.trim().is_empty() || market_key.trim().is_empty() || selection_key.trim().is_empty()
        || now_ms < 0 || max_age_ms < 0 {
        return Err(EngineError::InvalidStake);
    }
    let mut groups: BTreeMap<String, BTreeMap<String, &MarketQuote>> = BTreeMap::new();
    for q in quotes.iter().filter(|q| q.event_id == event_id && q.market_key == market_key) {
        if q.source_id.trim().is_empty() || q.selection_key.trim().is_empty() {
            return Err(EngineError::IneligibleObservation);
        }
        if !q.reference_eligible || q.observed_at_ms > now_ms || q.received_at_ms > now_ms
            || now_ms - q.received_at_ms > max_age_ms || !q.available {
            continue;
        }
        if !q.decimal_odds.is_finite() || q.decimal_odds <= 1.0
            || !q.commission_rate.is_finite() || !(0.0..1.0).contains(&q.commission_rate) {
            continue;
        }
        let source = groups.entry(q.source_id.clone()).or_default();
        match source.get(&q.selection_key) {
            Some(existing) if existing.received_at_ms >= q.received_at_ms => {},
            _ => { source.insert(q.selection_key.clone(), q); }
        }
    }
    let mut estimates = Vec::new();
    let mut source_ids = Vec::new();
    let mut newest = 0;
    let mut canonical_outcomes: Option<BTreeSet<String>> = None;
    for (source, outcomes) in groups {
        if outcomes.len() < 2 || !outcomes.contains_key(selection_key) { continue; }
        let outcome_keys: BTreeSet<String> = outcomes.keys().cloned().collect();
        if expected_outcome_count.is_some_and(|expected| outcome_keys.len() != expected) { continue; }
        if let Some(expected) = &canonical_outcomes {
            if &outcome_keys != expected { continue; }
        } else {
            canonical_outcomes = Some(outcome_keys);
        }
        let ordered: Vec<&MarketQuote> = outcomes.values().copied().collect();
        let selection_index = ordered.iter().position(|q| q.selection_key == selection_key)
            .ok_or(EngineError::IneligibleObservation)?;
        let adjusted_odds: Vec<f64> = ordered.iter().map(|q| {
            if q.is_exchange { 1.0 + (q.decimal_odds - 1.0) * (1.0 - q.commission_rate) }
            else { q.decimal_odds }
        }).collect();
        let fair = remove_vig(&adjusted_odds, method)?;
        estimates.push(fair.probabilities[selection_index]);
        source_ids.push(source);
        newest = newest.max(ordered[selection_index].received_at_ms);
    }
    if estimates.is_empty() { return Err(EngineError::IneligibleObservation); }
    // Median consensus limits the influence of a single mispriced/outlier source.
    // Keep population dispersion as a separate disagreement diagnostic.
    let mut ordered_estimates = estimates.clone();
    ordered_estimates.sort_by(f64::total_cmp);
    let middle = ordered_estimates.len() / 2;
    let consensus = if ordered_estimates.len() % 2 == 0 {
        (ordered_estimates[middle - 1] + ordered_estimates[middle]) / 2.0
    } else {
        ordered_estimates[middle]
    };
    let mean = estimates.iter().sum::<f64>() / estimates.len() as f64;
    let dispersion = (estimates.iter().map(|p| (p - mean).powi(2)).sum::<f64>() / estimates.len() as f64).sqrt();
    Ok(MarketReference { fair_probability: consensus, source_count: estimates.len(),
        source_ids, newest_received_at_ms: newest, dispersion })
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
    #[test]
    fn reference_consensus_uses_median_to_limit_single_source_outlier() {
        let mut quotes = Vec::new();
        for (source, home, draw, away) in [
            ("sharp-a", 1.90, 3.80, 4.00),
            ("sharp-b", 1.92, 3.75, 4.05),
            ("outlier", 1.20, 6.00, 9.00),
        ] {
            for (selection, odds) in [("home", home), ("draw", draw), ("away", away)] {
                quotes.push(MarketQuote { source_id: source.into(), event_id: "event-1".into(),
                    market_key: "1x2".into(), selection_key: selection.into(), decimal_odds: odds,
                    observed_at_ms: 900, received_at_ms: 950, available: true,
                    reference_eligible: true, is_exchange: false, commission_rate: 0.0 });
            }
        }
        let reference = aggregate_reference_with_request(&quotes, MarketReferenceRequest {
            event_id: "event-1", market_key: "1x2", selection_key: "home",
            method: DevigMethod::Power, now_ms: 1_000, max_age_ms: 200,
            expected_outcome_count: Some(3),
        }).unwrap();
        let mut source_probabilities = Vec::new();
        for source in ["sharp-a", "sharp-b", "outlier"] {
            let odds: Vec<f64> = quotes.iter().filter(|q| q.source_id == source)
                .map(|q| q.decimal_odds).collect();
            source_probabilities.push(remove_vig(&odds, DevigMethod::Power).unwrap().probabilities[0]);
        }
        source_probabilities.sort_by(f64::total_cmp);
        assert!((reference.fair_probability - source_probabilities[1]).abs() < 1e-12);
        assert!(reference.dispersion > 0.05);
    }

    #[test]
    fn strict_reference_rejects_consistently_incomplete_three_way_markets() {
        let mut quotes = Vec::new();
        for (source, home, away) in [("sharp-a", 1.9, 4.0), ("sharp-b", 1.95, 3.9)] {
            for (selection, odds) in [("home", home), ("away", away)] {
                quotes.push(MarketQuote { source_id: source.into(), event_id: "event-1".into(),
                    market_key: "opaque-market-id".into(), selection_key: selection.into(),
                    decimal_odds: odds, observed_at_ms: 900, received_at_ms: 950,
                    available: true, reference_eligible: true, is_exchange: false, commission_rate: 0.0 });
            }
        }
        assert_eq!(
            aggregate_reference_with_request(&quotes, MarketReferenceRequest {
                event_id: "event-1", market_key: "opaque-market-id", selection_key: "home",
                method: DevigMethod::Power, now_ms: 1_000, max_age_ms: 200,
                expected_outcome_count: Some(3),
            }),
            Err(EngineError::IneligibleObservation)
        );
    }

    #[test] fn stale_and_steam_are_distinguished() {
        assert_eq!(classify_line(100, 2_000, 1_000, 0.5, 0.55, 0.03).unwrap(), LineSignal::Stale);
        assert_eq!(classify_line(100, 100, 1_000, 0.5, 0.55, 0.03).unwrap(), LineSignal::SteamFor);
        assert_eq!(classify_line(100, 100, 1_000, 0.5, 0.44, 0.03).unwrap(), LineSignal::SteamAgainst);
    }
}

#[cfg(test)]
mod reference_tests {
    use super::*;
    #[test]
    fn reference_aggregates_only_requested_market_selection_and_ignores_stale_quotes() {
        let mut quotes = Vec::new();
        for (source, home, away) in [("sharp-a", 1.9, 4.0), ("sharp-b", 1.95, 3.9)] {
            quotes.push(MarketQuote { source_id: source.into(), event_id: "event-1".into(), market_key: "1x2".into(), selection_key: "home".into(), decimal_odds: home, observed_at_ms: 900, received_at_ms: 950, available: true, reference_eligible: true, is_exchange: false, commission_rate: 0.0 });
            quotes.push(MarketQuote { source_id: source.into(), event_id: "event-1".into(), market_key: "1x2".into(), selection_key: "away".into(), decimal_odds: away, observed_at_ms: 900, received_at_ms: 950, available: true, reference_eligible: true, is_exchange: false, commission_rate: 0.0 });
        }
        quotes.push(MarketQuote { source_id: "old".into(), event_id: "event-1".into(), market_key: "1x2".into(), selection_key: "home".into(), decimal_odds: 2.0, observed_at_ms: 100, received_at_ms: 100, available: true, reference_eligible: true, is_exchange: false, commission_rate: 0.0 });
        let r = aggregate_reference(&quotes, "event-1", "1x2", "home", DevigMethod::Power, 1_000, 200).unwrap();
        assert_eq!(r.source_count, 2);
        assert!(r.fair_probability > 0.5);
        assert_eq!(r.source_ids, vec!["sharp-a", "sharp-b"]);
    }
}