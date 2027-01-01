//! Stable JSON request/response boundary for the Android JNI adapter.
//! The Rust core remains the sole owner of value and risk calculations.
use crate::risk::{authorize, RiskConfig, RiskDecision, RiskInput};
use crate::strategy::{evaluate, RejectionReason, StrategyCandidate, StrategyDecision};
use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Deserialize)]
pub struct EvaluateRequest {
    pub event_id: String,
    pub sport: String,
    pub market_id: String,
    pub selection_id: String,
    pub bookmaker_id: String,
    pub model_id: String,
    pub model_version: String,
    pub model_eligible: bool,
    pub probability: f64,
    pub probability_standard_error: f64,
    pub uncertainty_z: f64,
    pub decimal_odds: f64,
    pub costs_per_unit: f64,
    pub quote_observed_at_ms: i64,
    pub now_ms: i64,
    pub max_quote_age_ms: i64,
    pub min_net_ev: f64,
    pub bankroll: f64,
    pub current_exposure: f64,
    pub fractional_kelly: f64,
    pub max_stake_fraction: f64,
    pub min_stake: f64,
    pub max_stake: f64,
    pub max_total_exposure_fraction: f64,
    pub market_open: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct EvaluateResponse {
    pub status: &'static str,
    pub reason: Option<String>,
    pub conservative_probability: Option<f64>,
    pub net_ev: Option<f64>,
    pub quote_age_ms: Option<i64>,
    pub stake: Option<f64>,
}

impl EvaluateResponse {
    fn rejected(reason: impl Into<String>) -> Self {
        Self {
            status: "rejected",
            reason: Some(reason.into()),
            conservative_probability: None,
            net_ev: None,
            quote_age_ms: None,
            stake: None,
        }
    }
}

pub fn evaluate_request(request: EvaluateRequest) -> EvaluateResponse {
    let candidate = StrategyCandidate {
        event_id: &request.event_id,
        sport: &request.sport,
        market_id: &request.market_id,
        selection_id: &request.selection_id,
        bookmaker_id: &request.bookmaker_id,
        model_id: &request.model_id,
        model_version: &request.model_version,
        model_eligible: request.model_eligible,
        probability: request.probability,
        probability_standard_error: request.probability_standard_error,
        uncertainty_z: request.uncertainty_z,
        decimal_odds: request.decimal_odds,
        costs_per_unit: request.costs_per_unit,
        quote_observed_at_ms: request.quote_observed_at_ms,
        now_ms: request.now_ms,
        max_quote_age_ms: request.max_quote_age_ms,
        min_net_ev: request.min_net_ev,
    };
    let (assessment, conservative_probability, quote_age_ms) = match evaluate(&candidate) {
        Ok(StrategyDecision::Eligible {
            assessment,
            conservative_probability,
            quote_age_ms,
        }) => (assessment, conservative_probability, quote_age_ms),
        Ok(StrategyDecision::Rejected(reason)) => {
            return EvaluateResponse::rejected(match reason {
                RejectionReason::IneligibleModel => "model_not_eligible",
                RejectionReason::MissingIdentity => "missing_identity",
                RejectionReason::FutureQuote => "future_quote",
                RejectionReason::StaleQuote => "stale_quote",
                RejectionReason::BelowNetEdge => "below_net_edge",
            });
        }
        Err(_) => return EvaluateResponse::rejected("invalid_strategy_input"),
    };

    let risk_input = RiskInput {
        bankroll: request.bankroll,
        current_exposure: request.current_exposure,
        probability: conservative_probability,
        odds: request.decimal_odds,
        net_ev: assessment.net_ev,
        model_validated: request.model_eligible,
        odds_fresh: quote_age_ms <= request.max_quote_age_ms,
        market_open: request.market_open,
    };
    let risk_config = RiskConfig {
        fractional_kelly: request.fractional_kelly,
        max_stake_fraction: request.max_stake_fraction,
        min_stake: request.min_stake,
        max_stake: request.max_stake,
        max_total_exposure_fraction: request.max_total_exposure_fraction,
        min_net_ev: request.min_net_ev,
    };
    match authorize(risk_input, risk_config) {
        Ok(RiskDecision::Approved { stake, .. }) => EvaluateResponse {
            status: "approved",
            reason: None,
            conservative_probability: Some(conservative_probability),
            net_ev: Some(assessment.net_ev),
            quote_age_ms: Some(quote_age_ms),
            stake: Some(stake),
        },
        Ok(RiskDecision::Rejected { reason }) => EvaluateResponse::rejected(reason),
        Err(_) => EvaluateResponse::rejected("invalid_risk_input"),
    }
}

pub fn evaluate_json(input: &str) -> String {
    let result = std::panic::catch_unwind(|| {
        let request = serde_json::from_str::<EvaluateRequest>(input)
            .map_err(|_| "invalid_request")?;
        serde_json::to_string(&evaluate_request(request)).map_err(|_| "serialization_error")
    });
    match result {
        Ok(Ok(json)) => json,
        _ => r#"{"status":"error","reason":"invalid_request"}"#.to_owned(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn request() -> EvaluateRequest {
        EvaluateRequest {
            event_id: "event-1".into(),
            sport: "football".into(),
            market_id: "winner".into(),
            selection_id: "home".into(),
            bookmaker_id: "bwin".into(),
            model_id: "football-1x2".into(),
            model_version: "v1".into(),
            model_eligible: true,
            probability: 0.60,
            probability_standard_error: 0.01,
            uncertainty_z: 1.0,
            decimal_odds: 2.0,
            costs_per_unit: 0.01,
            quote_observed_at_ms: 9_900,
            now_ms: 10_000,
            max_quote_age_ms: 500,
            min_net_ev: 0.02,
            bankroll: 1_000.0,
            current_exposure: 0.0,
            fractional_kelly: 0.25,
            max_stake_fraction: 0.02,
            min_stake: 1.0,
            max_stake: 25.0,
            max_total_exposure_fraction: 0.10,
            market_open: true,
        }
    }

    #[test]
    fn valid_request_is_sized_by_rust_risk_engine() {
        let response = evaluate_request(request());
        assert_eq!(response.status, "approved");
        assert!(response.stake.unwrap() >= 1.0);
        assert!((response.net_ev.unwrap() - 0.17).abs() < 1e-12);
    }

    #[test]
    fn ineligible_model_fails_closed() {
        let mut input = request();
        input.model_eligible = false;
        assert_eq!(evaluate_request(input).reason.as_deref(), Some("model_not_eligible"));
    }

    #[test]
    fn closed_market_fails_closed() {
        let mut input = request();
        input.market_open = false;
        assert_eq!(evaluate_request(input).reason.as_deref(), Some("market_not_open"));
    }

    #[test]
    fn invalid_json_fails_closed() {
        assert!(evaluate_json("{not-json").contains(r#""status":"error""#));
    }
}
