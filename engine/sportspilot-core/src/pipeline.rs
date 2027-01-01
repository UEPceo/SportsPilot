use crate::{
    devig::DevigMethod,
    execution::{preflight, CircuitBreaker, HealthSnapshot, PreflightDecision, PreflightPolicy, PreflightRequest},
    ledger::{Ledger, LedgerEntry, LedgerEntryKind},
    market::{aggregate_reference_with_request, MarketQuote, MarketReference, MarketReferenceRequest},
    paper::{PaperBet, PaperBook},
    portfolio::{Exposure, PortfolioLimits},
    risk::{authorize_with_portfolio, PortfolioAuthorization, RiskConfig, RiskDecision, RiskInput},
    EngineError, EngineResult,
};

#[derive(Debug, Clone)]
pub struct PipelineCandidate<'a> {
    pub idempotency_key: &'a str,
    pub event_id: &'a str,
    pub sport: &'a str,
    pub market_id: &'a str,
    pub selection_id: &'a str,
    pub bookmaker_id: &'a str,
    pub risk_group: &'a str,
    pub quotes: &'a [MarketQuote],
    pub devig_method: DevigMethod,
    pub now_ms: i64,
    pub max_quote_age_ms: i64,
    pub model_probability: f64,
    pub uncertainty_haircut: f64,
    pub expected_odds: f64,
    pub latest_odds: f64,
    pub costs_per_unit: f64,
    pub request_latency_ms: u64,
    pub market_open: bool,
    pub minimum_market_edge: f64,
    pub maximum_reference_dispersion: f64,
}

#[derive(Debug, Clone, PartialEq)]
pub enum PipelineDecision {
    Recorded { stake: f64, net_ev: f64, market_edge: f64, reference: MarketReference },
    Rejected { reason: &'static str },
}

pub struct PaperPipeline {
    pub ledger: Ledger,
    pub paper_book: PaperBook,
    pub exposure: Exposure,
    pub risk_config: RiskConfig,
    pub portfolio_limits: PortfolioLimits,
    pub preflight_policy: PreflightPolicy,
    pub circuit_breaker: CircuitBreaker,
}

impl PaperPipeline {
    pub fn new(
        initial_bankroll: f64, risk_config: RiskConfig, portfolio_limits: PortfolioLimits,
        preflight_policy: PreflightPolicy, circuit_breaker: CircuitBreaker,
    ) -> EngineResult<Self> {
        Ok(Self { ledger: Ledger::new(initial_bankroll)?, paper_book: PaperBook::default(),
            exposure: Exposure::default(), risk_config, portfolio_limits, preflight_policy, circuit_breaker })
    }

    /// Executes the full deterministic PAPER decision path. This in-memory core is
    /// not a durable reservation; Android must persist the same transition in one Room transaction.
    pub fn evaluate_and_record(&mut self, candidate: PipelineCandidate<'_>, health: HealthSnapshot) -> EngineResult<PipelineDecision> {
        if candidate.idempotency_key.trim().is_empty() || candidate.event_id.trim().is_empty()
            || candidate.sport.trim().is_empty() || candidate.market_id.trim().is_empty()
            || candidate.selection_id.trim().is_empty() || candidate.bookmaker_id.trim().is_empty()
            || candidate.risk_group.trim().is_empty() || candidate.now_ms < 0 {
            return Err(EngineError::InvalidStake);
        }
        if self.paper_book.get(candidate.idempotency_key).is_some() {
            return Ok(PipelineDecision::Rejected { reason: "duplicate_idempotency_key" });
        }
        if self.circuit_breaker.evaluate(health)? == crate::execution::CircuitState::Tripped {
            return Ok(PipelineDecision::Rejected { reason: "circuit_breaker_tripped" });
        }
        // Current SportsPilot candidate scope is 1X2: require home, draw and away
        // from every source before de-vigging, even if all sources omit the same leg.
        let reference = match aggregate_reference_with_request(candidate.quotes, MarketReferenceRequest {
            event_id: candidate.event_id, market_key: candidate.market_id,
            selection_key: candidate.selection_id, method: candidate.devig_method,
            now_ms: candidate.now_ms, max_age_ms: candidate.max_quote_age_ms,
            expected_outcome_count: Some(3),
        }) {
            Ok(value) => value, Err(_) => return Ok(PipelineDecision::Rejected { reason: "market_reference_unavailable" }),
        };
        if reference.source_count < 2 { return Ok(PipelineDecision::Rejected { reason: "insufficient_reference_sources" }); }
        if reference.dispersion > candidate.maximum_reference_dispersion {
            return Ok(PipelineDecision::Rejected { reason: "reference_dispersion_too_high" });
        }
        let conservative_probability = candidate.model_probability - candidate.uncertainty_haircut;
        if !conservative_probability.is_finite() || !(0.0..1.0).contains(&conservative_probability)
            || !candidate.minimum_market_edge.is_finite() || !(0.0..1.0).contains(&candidate.minimum_market_edge) {
            return Err(EngineError::InvalidProbability);
        }
        let market_edge = conservative_probability - reference.fair_probability;
        if market_edge < candidate.minimum_market_edge {
            return Ok(PipelineDecision::Rejected { reason: "market_edge_below_threshold" });
        }
        let quote_age_ms = candidate.now_ms - reference.newest_received_at_ms;
        let preflight_result = preflight(PreflightRequest {
            model_probability: candidate.model_probability, uncertainty_haircut: candidate.uncertainty_haircut,
            latest_odds: candidate.latest_odds, expected_odds: candidate.expected_odds,
            costs_per_unit: candidate.costs_per_unit, quote_age_ms,
            request_latency_ms: candidate.request_latency_ms, market_open: candidate.market_open,
        }, self.preflight_policy)?;
        let (conservative_probability, net_ev) = match preflight_result {
            PreflightDecision::Proceed { conservative_probability, net_ev, .. } => (conservative_probability, net_ev),
            PreflightDecision::Abort { reason } => return Ok(PipelineDecision::Rejected { reason }),
        };
        let risk = authorize_with_portfolio(RiskInput {
            bankroll: self.ledger.balance(), current_exposure: self.exposure.total,
            probability: conservative_probability, odds: candidate.latest_odds, net_ev,
            model_validated: true, odds_fresh: true, market_open: candidate.market_open,
        }, self.risk_config, PortfolioAuthorization {
            exposure: &self.exposure, limits: self.portfolio_limits, event: candidate.event_id,
            sport: candidate.sport, market: candidate.market_id, bookmaker: candidate.bookmaker_id,
            risk_group: candidate.risk_group, drawdown_guard: None, temporal_guard: None,
        })?;
        let stake = match risk {
            RiskDecision::Approved { stake, .. } => stake,
            RiskDecision::Rejected { reason } => return Ok(PipelineDecision::Rejected { reason }),
        };
        // Validate every downstream mutation before committing any of them.
        if stake > self.ledger.balance() { return Ok(PipelineDecision::Rejected { reason: "insufficient_paper_balance" }); }
        self.exposure.can_add_with_risk_group(crate::portfolio::ExposureProposal {
            event: candidate.event_id, sport: candidate.sport, market: candidate.market_id,
            bookmaker: candidate.bookmaker_id, risk_group: candidate.risk_group, stake,
        }, self.portfolio_limits)?;
        let bet = PaperBet { idempotency_key: candidate.idempotency_key.to_owned(),
            event_id: candidate.event_id.to_owned(), market_id: candidate.market_id.to_owned(),
            selection_id: candidate.selection_id.to_owned(), odds: candidate.latest_odds,
            stake, accepted_at_ms: candidate.now_ms };
        self.ledger.append(LedgerEntry { idempotency_key: format!("{}:stake", candidate.idempotency_key),
            bet_id: Some(candidate.idempotency_key.to_owned()), kind: LedgerEntryKind::StakeDebit, amount: stake })?;
        self.paper_book.record(bet)?;
        self.exposure.add_with_risk_group(candidate.event_id, candidate.sport, candidate.market_id,
            candidate.bookmaker_id, candidate.risk_group, stake)?;
        Ok(PipelineDecision::Recorded { stake, net_ev, market_edge, reference })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::market::MarketQuote;
    fn pipeline() -> PaperPipeline {
        PaperPipeline::new(1_000.0, RiskConfig { fractional_kelly: 0.1, max_stake_fraction: 0.02,
            min_stake: 1.0, max_stake: 20.0, max_total_exposure_fraction: 0.1, min_net_ev: 0.02 },
            PortfolioLimits { max_total: 100.0, max_event: 40.0, max_sport: 80.0, max_market: 60.0,
                max_bookmaker: 70.0, max_risk_group: 40.0 },
            PreflightPolicy { minimum_net_ev: 0.02, max_quote_age_ms: 500,
                max_price_deterioration: 0.03, max_request_latency_ms: 250 },
            CircuitBreaker { max_consecutive_losses: 4, max_intraday_drawdown: 0.1,
                max_weekly_drawdown: 0.2, max_feed_error_rate: 0.2, max_balance_discrepancy: 0.01 }).unwrap()
    }
    fn candidate<'a>(quotes: &'a [MarketQuote]) -> PipelineCandidate<'a> {
        PipelineCandidate { idempotency_key: "decision-1", event_id: "event-1", sport: "football",
            market_id: "1x2", selection_id: "home", bookmaker_id: "bwin", risk_group: "match-1",
            quotes, devig_method: DevigMethod::Power, now_ms: 1_000, max_quote_age_ms: 500,
            model_probability: 0.68, uncertainty_haircut: 0.01, expected_odds: 2.2, latest_odds: 2.2,
            costs_per_unit: 0.01, request_latency_ms: 50, market_open: true, minimum_market_edge: 0.03,
            maximum_reference_dispersion: 0.05 }
    }
    fn quotes() -> Vec<MarketQuote> {
        let mut rows = Vec::new();
        for (source, home, draw, away) in [("sharp-a", 2.1, 3.4, 3.8), ("sharp-b", 2.12, 3.45, 3.75)] {
            for (selection, odds) in [("home", home), ("draw", draw), ("away", away)] {
                rows.push(MarketQuote { source_id: source.into(), event_id: "event-1".into(),
                    market_key: "1x2".into(), selection_key: selection.into(), decimal_odds: odds,
                    observed_at_ms: 950, received_at_ms: 980, available: true, reference_eligible: true, is_exchange: false, commission_rate: 0.0 });
            }
        } rows
    }
    fn health() -> HealthSnapshot { HealthSnapshot { consecutive_losses: 0, intraday_drawdown: 0.01,
        weekly_drawdown: 0.02, feed_error_rate: 0.01, balance_discrepancy: 0.0 } }
    #[test] fn connected_pipeline_records_only_after_all_gates_pass() {
        let mut runtime = pipeline(); let result = runtime.evaluate_and_record(candidate(&quotes()), health()).unwrap();
        assert!(matches!(result, PipelineDecision::Recorded { .. }));
        assert_eq!(runtime.paper_book.len(), 1); assert!(runtime.ledger.balance() < 1_000.0);
        assert!(runtime.exposure.total > 0.0);
    }
    #[test] fn connected_pipeline_rejects_duplicate_and_breaker_trip() {
        let mut runtime = pipeline(); let q = quotes();
        runtime.evaluate_and_record(candidate(&q), health()).unwrap();
        assert_eq!(runtime.evaluate_and_record(candidate(&q), health()).unwrap(),
            PipelineDecision::Rejected { reason: "duplicate_idempotency_key" });
        let tripped = HealthSnapshot { feed_error_rate: 0.5, ..health() };
        let mut fresh = pipeline();
        assert_eq!(fresh.evaluate_and_record(candidate(&q), tripped).unwrap(),
            PipelineDecision::Rejected { reason: "circuit_breaker_tripped" });
    }
    #[test] fn connected_pipeline_rejects_sources_missing_one_x_two_outcome() {
        let mut runtime = pipeline();
        let mut incomplete = quotes();
        incomplete.retain(|q| q.selection_key != "draw");
        assert_eq!(
            runtime.evaluate_and_record(candidate(&incomplete), health()).unwrap(),
            PipelineDecision::Rejected { reason: "market_reference_unavailable" }
        );
        assert_eq!(runtime.paper_book.len(), 0);
        assert_eq!(runtime.ledger.balance(), 1_000.0);
    }
    #[test] fn connected_pipeline_rejects_weak_market_edge() {
        let mut runtime = pipeline(); let q = quotes(); let mut c = candidate(&q);
        c.model_probability = 0.52;
        c.minimum_market_edge = 0.05;
        assert_eq!(runtime.evaluate_and_record(c, health()).unwrap(),
            PipelineDecision::Rejected { reason: "market_edge_below_threshold" });
        assert_eq!(runtime.paper_book.len(), 0);
    }
}