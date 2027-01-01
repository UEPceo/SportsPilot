use crate::{EngineError, EngineResult};

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct PreflightPolicy {
    pub minimum_net_ev: f64,
    pub max_quote_age_ms: i64,
    pub max_price_deterioration: f64,
    pub max_request_latency_ms: u64,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct PreflightRequest {
    pub model_probability: f64,
    pub uncertainty_haircut: f64,
    pub latest_odds: f64,
    pub expected_odds: f64,
    pub costs_per_unit: f64,
    pub quote_age_ms: i64,
    pub request_latency_ms: u64,
    pub market_open: bool,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum PreflightDecision {
    Proceed { conservative_probability: f64, net_ev: f64, max_stake_odds: f64 },
    Abort { reason: &'static str },
}

pub fn preflight(request: PreflightRequest, policy: PreflightPolicy) -> EngineResult<PreflightDecision> {
    if !request.model_probability.is_finite() || !(0.0..=1.0).contains(&request.model_probability)
        || !request.uncertainty_haircut.is_finite() || !(0.0..1.0).contains(&request.uncertainty_haircut)
        || !request.latest_odds.is_finite() || request.latest_odds <= 1.0
        || !request.expected_odds.is_finite() || request.expected_odds <= 1.0
        || !request.costs_per_unit.is_finite() || !(0.0..1.0).contains(&request.costs_per_unit)
        || !policy.minimum_net_ev.is_finite() || !policy.max_price_deterioration.is_finite()
        || !(0.0..1.0).contains(&policy.max_price_deterioration) || policy.max_quote_age_ms < 0 {
        return Err(EngineError::InvalidCost);
    }
    if !request.market_open { return Ok(PreflightDecision::Abort { reason: "market_closed" }); }
    if request.quote_age_ms < 0 || request.quote_age_ms > policy.max_quote_age_ms { return Ok(PreflightDecision::Abort { reason: "quote_stale" }); }
    if request.request_latency_ms > policy.max_request_latency_ms { return Ok(PreflightDecision::Abort { reason: "latency_budget_exceeded" }); }
    if request.latest_odds < request.expected_odds * (1.0 - policy.max_price_deterioration) {
        return Ok(PreflightDecision::Abort { reason: "price_deteriorated" });
    }
    let conservative_probability = (request.model_probability - request.uncertainty_haircut).max(0.0);
    let net_ev = conservative_probability * request.latest_odds - 1.0 - request.costs_per_unit;
    if net_ev < policy.minimum_net_ev { return Ok(PreflightDecision::Abort { reason: "edge_below_execution_threshold" }); }
    Ok(PreflightDecision::Proceed { conservative_probability, net_ev, max_stake_odds: request.latest_odds })
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum CircuitState { Armed, Tripped }

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct CircuitBreaker {
    pub max_consecutive_losses: u32,
    pub max_intraday_drawdown: f64,
    pub max_weekly_drawdown: f64,
    pub max_feed_error_rate: f64,
    pub max_balance_discrepancy: f64,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct HealthSnapshot {
    pub consecutive_losses: u32,
    pub intraday_drawdown: f64,
    pub weekly_drawdown: f64,
    pub feed_error_rate: f64,
    pub balance_discrepancy: f64,
}

impl CircuitBreaker {
    pub fn evaluate(self, h: HealthSnapshot) -> EngineResult<CircuitState> {
        let limits = [self.max_intraday_drawdown, self.max_weekly_drawdown, self.max_feed_error_rate];
        let values = [h.intraday_drawdown, h.weekly_drawdown, h.feed_error_rate];
        if self.max_consecutive_losses == 0 || limits.iter().any(|v| !v.is_finite() || !(0.0..=1.0).contains(v))
            || !self.max_balance_discrepancy.is_finite() || self.max_balance_discrepancy < 0.0
            || values.iter().any(|v| !v.is_finite() || !(0.0..=1.0).contains(v))
            || !h.balance_discrepancy.is_finite() || h.balance_discrepancy < 0.0 {
            return Err(EngineError::InvalidStake);
        }
        Ok(if h.consecutive_losses >= self.max_consecutive_losses
            || h.intraday_drawdown >= self.max_intraday_drawdown
            || h.weekly_drawdown >= self.max_weekly_drawdown
            || h.feed_error_rate >= self.max_feed_error_rate
            || h.balance_discrepancy > self.max_balance_discrepancy {
            CircuitState::Tripped
        } else { CircuitState::Armed })
    }
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct ExecutionTelemetry {
    pub decision_at_ms: i64,
    pub quote_received_at_ms: i64,
    pub preflight_at_ms: i64,
    pub response_at_ms: Option<i64>,
    pub requested_odds: f64,
    pub accepted_odds: Option<f64>,
    pub requested_stake: f64,
    pub accepted_stake: Option<f64>,
    pub commission: f64,
    pub operator_latency_ms: Option<u64>,
}

impl ExecutionTelemetry {
    pub fn validate(self) -> EngineResult<()> {
        if self.decision_at_ms < 0 || self.quote_received_at_ms < 0 || self.preflight_at_ms < self.decision_at_ms
            || self.quote_received_at_ms > self.preflight_at_ms || !self.requested_odds.is_finite() || self.requested_odds <= 1.0
            || !self.requested_stake.is_finite() || self.requested_stake <= 0.0
            || !self.commission.is_finite() || self.commission < 0.0 {
            return Err(EngineError::InvalidStake);
        }
        if let Some(response) = self.response_at_ms {
            if response < self.preflight_at_ms { return Err(EngineError::InvalidStake); }
        }
        if let Some(odds) = self.accepted_odds {
            if !odds.is_finite() || odds <= 1.0 { return Err(EngineError::InvalidOdds); }
        }
        if let Some(stake) = self.accepted_stake {
            if !stake.is_finite() || stake < 0.0 || stake > self.requested_stake { return Err(EngineError::InvalidStake); }
        }
        Ok(())
    }
    pub fn partial_fill_fraction(self) -> EngineResult<Option<f64>> {
        self.validate()?;
        Ok(self.accepted_stake.map(|stake| stake / self.requested_stake))
    }
    pub fn quote_to_preflight_latency_ms(self) -> EngineResult<u64> {
        self.validate()?;
        Ok((self.preflight_at_ms - self.quote_received_at_ms) as u64)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn req() -> PreflightRequest { PreflightRequest { model_probability:0.6, uncertainty_haircut:0.01, latest_odds:2.0, expected_odds:2.0, costs_per_unit:0.01, quote_age_ms:100, request_latency_ms:50, market_open:true } }
    fn policy() -> PreflightPolicy { PreflightPolicy { minimum_net_ev:0.05, max_quote_age_ms:500, max_price_deterioration:0.03, max_request_latency_ms:200 } }
    #[test] fn preflight_rechecks_edge_after_price_change() { assert!(matches!(preflight(req(),policy()).unwrap(),PreflightDecision::Proceed{..})); let mut r=req();r.latest_odds=1.7;assert_eq!(preflight(r,policy()).unwrap(),PreflightDecision::Abort{reason:"price_deteriorated"}); }
    #[test] fn circuit_breaker_trips_on_feed_or_balance_anomaly() { let b=CircuitBreaker{max_consecutive_losses:4,max_intraday_drawdown:0.08,max_weekly_drawdown:0.15,max_feed_error_rate:0.1,max_balance_discrepancy:0.01};let h=HealthSnapshot{consecutive_losses:0,intraday_drawdown:0.01,weekly_drawdown:0.02,feed_error_rate:0.2,balance_discrepancy:0.0};assert_eq!(b.evaluate(h).unwrap(),CircuitState::Tripped); }
    #[test] fn telemetry_captures_partial_fill_and_latency() { let t=ExecutionTelemetry{decision_at_ms:10,quote_received_at_ms:11,preflight_at_ms:20,response_at_ms:Some(50),requested_odds:2.0,accepted_odds:Some(1.98),requested_stake:10.0,accepted_stake:Some(4.0),commission:0.2,operator_latency_ms:Some(30)};assert_eq!(t.partial_fill_fraction().unwrap(),Some(0.4));assert_eq!(t.quote_to_preflight_latency_ms().unwrap(),9); }
}
