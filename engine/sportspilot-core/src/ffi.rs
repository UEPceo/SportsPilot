//! Versioned JSON boundary for the Android PAPER decision pipeline.
use crate::{
    devig::DevigMethod,
    execution::{preflight, CircuitBreaker, HealthSnapshot, PreflightDecision, PreflightPolicy, PreflightRequest},
    market::{aggregate_reference, MarketQuote},
    risk::{authorize, RiskConfig, RiskDecision, RiskInput},
    strategy::{evaluate, RejectionReason, StrategyCandidate, StrategyDecision},
};
use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Deserialize)]
pub struct MarketQuoteInput {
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
impl From<MarketQuoteInput> for MarketQuote {
    fn from(q: MarketQuoteInput) -> Self {
        Self { source_id:q.source_id, event_id:q.event_id, market_key:q.market_key,
            selection_key:q.selection_key, decimal_odds:q.decimal_odds,
            observed_at_ms:q.observed_at_ms, received_at_ms:q.received_at_ms,
            available:q.available, is_exchange:q.is_exchange, commission_rate:q.commission_rate }
    }
}
#[derive(Debug, Clone, Deserialize)]
pub struct EvaluateRequest {
    pub event_id: String, pub sport: String, pub market_id: String, pub selection_id: String,
    pub bookmaker_id: String, pub model_id: String, pub model_version: String, pub model_eligible: bool,
    pub probability: f64, pub probability_standard_error: f64, pub uncertainty_z: f64,
    pub decimal_odds: f64, pub expected_odds: f64, pub costs_per_unit: f64,
    pub quote_observed_at_ms: i64, pub now_ms: i64, pub max_quote_age_ms: i64,
    pub request_latency_ms: u64, pub max_request_latency_ms: u64, pub max_price_deterioration: f64,
    pub minimum_market_edge: f64, pub maximum_reference_dispersion: f64,
    pub devig_method: String, pub market_quotes: Vec<MarketQuoteInput>,
    pub min_net_ev: f64, pub bankroll: f64, pub current_exposure: f64,
    pub fractional_kelly: f64, pub max_stake_fraction: f64, pub min_stake: f64,
    pub max_stake: f64, pub max_total_exposure_fraction: f64, pub market_open: bool,
    pub consecutive_losses: u32, pub intraday_drawdown: f64, pub weekly_drawdown: f64,
    pub feed_error_rate: f64, pub balance_discrepancy: f64,
    pub max_consecutive_losses: u32, pub max_intraday_drawdown: f64,
    pub max_weekly_drawdown: f64, pub max_feed_error_rate: f64,
    pub max_balance_discrepancy: f64,
}
#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct EvaluateResponse {
    pub status: &'static str, pub reason: Option<String>,
    pub conservative_probability: Option<f64>, pub fair_probability: Option<f64>,
    pub market_edge: Option<f64>, pub reference_source_count: Option<usize>,
    pub reference_dispersion: Option<f64>, pub net_ev: Option<f64>,
    pub quote_age_ms: Option<i64>, pub stake: Option<f64>,
}
impl EvaluateResponse {
    fn rejected(reason: impl Into<String>) -> Self {
        Self { status:"rejected", reason:Some(reason.into()), conservative_probability:None,
            fair_probability:None, market_edge:None, reference_source_count:None,
            reference_dispersion:None, net_ev:None, quote_age_ms:None, stake:None }
    }
}
fn parse_devig(value: &str) -> Option<DevigMethod> {
    match value { "proportional" => Some(DevigMethod::Proportional),
        "power" => Some(DevigMethod::Power), "shin" => Some(DevigMethod::Shin), _ => None }
}
pub fn evaluate_request(request: EvaluateRequest) -> EvaluateResponse {
    let candidate = StrategyCandidate {
        event_id:&request.event_id, sport:&request.sport, market_id:&request.market_id,
        selection_id:&request.selection_id, bookmaker_id:&request.bookmaker_id,
        model_id:&request.model_id, model_version:&request.model_version,
        model_eligible:request.model_eligible, probability:request.probability,
        probability_standard_error:request.probability_standard_error, uncertainty_z:request.uncertainty_z,
        decimal_odds:request.decimal_odds, costs_per_unit:request.costs_per_unit,
        quote_observed_at_ms:request.quote_observed_at_ms, now_ms:request.now_ms,
        max_quote_age_ms:request.max_quote_age_ms, min_net_ev:request.min_net_ev,
    };
    let (assessment, conservative_probability, quote_age_ms) = match evaluate(&candidate) {
        Ok(StrategyDecision::Eligible { assessment, conservative_probability, quote_age_ms }) =>
            (assessment, conservative_probability, quote_age_ms),
        Ok(StrategyDecision::Rejected(reason)) => return EvaluateResponse::rejected(match reason {
            RejectionReason::IneligibleModel=>"model_not_eligible", RejectionReason::MissingIdentity=>"missing_identity",
            RejectionReason::FutureQuote=>"future_quote", RejectionReason::StaleQuote=>"stale_quote",
            RejectionReason::BelowNetEdge=>"below_net_edge" }),
        Err(_) => return EvaluateResponse::rejected("invalid_strategy_input"),
    };
    let method = match parse_devig(&request.devig_method) {
        Some(method) => method, None => return EvaluateResponse::rejected("unsupported_devig_method"),
    };
    let quotes: Vec<MarketQuote> = request.market_quotes.into_iter().map(Into::into).collect();
    let reference = match aggregate_reference(&quotes, &request.event_id, &request.market_id,
        &request.selection_id, method, request.now_ms, request.max_quote_age_ms) {
        Ok(value) if value.source_count >= 2 => value,
        _ => return EvaluateResponse::rejected("insufficient_fresh_market_sources"),
    };
    if !request.maximum_reference_dispersion.is_finite() || request.maximum_reference_dispersion < 0.0
        || reference.dispersion > request.maximum_reference_dispersion {
        return EvaluateResponse::rejected("reference_dispersion_too_high");
    }
    let market_edge = conservative_probability - reference.fair_probability;
    if !request.minimum_market_edge.is_finite() || !(0.0..1.0).contains(&request.minimum_market_edge)
        || market_edge < request.minimum_market_edge {
        return EvaluateResponse::rejected("market_edge_below_threshold");
    }
    let preflight = match preflight(PreflightRequest {
        model_probability:request.probability, uncertainty_haircut:request.probability-conservative_probability,
        latest_odds:request.decimal_odds, expected_odds:request.expected_odds,
        costs_per_unit:request.costs_per_unit, quote_age_ms, request_latency_ms:request.request_latency_ms,
        market_open:request.market_open,
    }, PreflightPolicy { minimum_net_ev:request.min_net_ev, max_quote_age_ms:request.max_quote_age_ms,
        max_price_deterioration:request.max_price_deterioration,
        max_request_latency_ms:request.max_request_latency_ms }) {
        Ok(PreflightDecision::Proceed { conservative_probability, net_ev, .. }) => (conservative_probability, net_ev),
        Ok(PreflightDecision::Abort { reason }) => return EvaluateResponse::rejected(reason),
        Err(_) => return EvaluateResponse::rejected("invalid_preflight_input"),
    };
    let breaker = CircuitBreaker { max_consecutive_losses:request.max_consecutive_losses,
        max_intraday_drawdown:request.max_intraday_drawdown, max_weekly_drawdown:request.max_weekly_drawdown,
        max_feed_error_rate:request.max_feed_error_rate, max_balance_discrepancy:request.max_balance_discrepancy };
    let health = HealthSnapshot { consecutive_losses:request.consecutive_losses,
        intraday_drawdown:request.intraday_drawdown, weekly_drawdown:request.weekly_drawdown,
        feed_error_rate:request.feed_error_rate, balance_discrepancy:request.balance_discrepancy };
    if !matches!(breaker.evaluate(health), Ok(crate::execution::CircuitState::Armed)) {
        return EvaluateResponse::rejected("circuit_breaker_tripped_or_invalid");
    }
    let (conservative_probability, net_ev) = preflight;
    let risk_input = RiskInput { bankroll:request.bankroll, current_exposure:request.current_exposure,
        probability:conservative_probability, odds:request.decimal_odds, net_ev,
        model_validated:request.model_eligible, odds_fresh:quote_age_ms<=request.max_quote_age_ms,
        market_open:request.market_open };
    let risk_config = RiskConfig { fractional_kelly:request.fractional_kelly,
        max_stake_fraction:request.max_stake_fraction, min_stake:request.min_stake,
        max_stake:request.max_stake, max_total_exposure_fraction:request.max_total_exposure_fraction,
        min_net_ev:request.min_net_ev };
    match authorize(risk_input, risk_config) {
        Ok(RiskDecision::Approved { stake, .. }) => EvaluateResponse { status:"approved", reason:None,
            conservative_probability:Some(conservative_probability), fair_probability:Some(reference.fair_probability),
            market_edge:Some(market_edge), reference_source_count:Some(reference.source_count),
            reference_dispersion:Some(reference.dispersion), net_ev:Some(net_ev),
            quote_age_ms:Some(quote_age_ms), stake:Some(stake) },
        Ok(RiskDecision::Rejected { reason }) => EvaluateResponse::rejected(reason),
        Err(_) => EvaluateResponse::rejected("invalid_risk_input"),
    }
}
pub fn evaluate_json(input: &str) -> String {
    let result = std::panic::catch_unwind(|| {
        let request = serde_json::from_str::<EvaluateRequest>(input).map_err(|_| "invalid_request")?;
        serde_json::to_string(&evaluate_request(request)).map_err(|_| "serialization_error")
    });
    match result { Ok(Ok(json))=>json, _=>r#"{"status":"error","reason":"invalid_request"}"#.to_owned() }
}
