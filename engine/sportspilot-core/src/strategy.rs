use crate::value::{assess, conservative_probability, ValueAssessment};
use crate::{EngineError, EngineResult};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RejectionReason {
    IneligibleModel,
    MissingIdentity,
    FutureQuote,
    StaleQuote,
    BelowNetEdge,
}

#[derive(Debug, Clone, PartialEq)]
pub enum StrategyDecision {
    Eligible {
        assessment: ValueAssessment,
        conservative_probability: f64,
        quote_age_ms: i64,
    },
    Rejected(RejectionReason),
}

#[derive(Debug, Clone, PartialEq)]
pub struct StrategyCandidate<'a> {
    pub event_id: &'a str,
    pub sport: &'a str,
    pub market_id: &'a str,
    pub selection_id: &'a str,
    pub bookmaker_id: &'a str,
    pub model_id: &'a str,
    pub model_version: &'a str,
    pub model_eligible: bool,
    pub probability: f64,
    pub probability_standard_error: f64,
    pub uncertainty_z: f64,
    pub decimal_odds: f64,
    /// Expected cost as a fraction of stake, not a percentage number.
    pub costs_per_unit: f64,
    pub quote_observed_at_ms: i64,
    pub now_ms: i64,
    pub max_quote_age_ms: i64,
    /// Minimum net expected profit divided by stake (e.g. 0.02 = 2%).
    pub min_net_ev: f64,
}

#[derive(Debug, Clone, PartialEq)]
pub struct RankedOpportunity<'a> {
    pub candidate: StrategyCandidate<'a>,
    pub assessment: ValueAssessment,
    pub conservative_probability: f64,
    pub quote_age_ms: i64,
}

pub fn evaluate(candidate: &StrategyCandidate<'_>) -> EngineResult<StrategyDecision> {
    validate_candidate(candidate)?;

    if [
        candidate.event_id,
        candidate.sport,
        candidate.market_id,
        candidate.selection_id,
        candidate.bookmaker_id,
        candidate.model_id,
        candidate.model_version,
    ]
    .iter()
    .any(|value| value.trim().is_empty())
    {
        return Ok(StrategyDecision::Rejected(RejectionReason::MissingIdentity));
    }
    if !candidate.model_eligible {
        return Ok(StrategyDecision::Rejected(RejectionReason::IneligibleModel));
    }
    if candidate.quote_observed_at_ms > candidate.now_ms {
        return Ok(StrategyDecision::Rejected(RejectionReason::FutureQuote));
    }

    let quote_age_ms = candidate.now_ms - candidate.quote_observed_at_ms;
    if quote_age_ms > candidate.max_quote_age_ms {
        return Ok(StrategyDecision::Rejected(RejectionReason::StaleQuote));
    }

    let conservative_probability = conservative_probability(
        candidate.probability,
        candidate.probability_standard_error,
        candidate.uncertainty_z,
    )?;
    let assessment = assess(
        conservative_probability,
        candidate.decimal_odds,
        candidate.costs_per_unit,
    )?;

    // Equality is not enough: the configured threshold is a strict minimum edge.
    if assessment.net_ev <= candidate.min_net_ev {
        return Ok(StrategyDecision::Rejected(RejectionReason::BelowNetEdge));
    }

    Ok(StrategyDecision::Eligible {
        assessment,
        conservative_probability,
        quote_age_ms,
    })
}

pub fn rank<'a>(
    candidates: impl IntoIterator<Item = StrategyCandidate<'a>>,
) -> EngineResult<Vec<RankedOpportunity<'a>>> {
    let mut ranked = Vec::new();
    let mut identities = std::collections::BTreeSet::new();

    for candidate in candidates {
        let identity = (
            candidate.event_id,
            candidate.market_id,
            candidate.selection_id,
            candidate.bookmaker_id,
        );
        if !identities.insert(identity) {
            // Duplicate event/market/selection/bookmaker candidates are ambiguous:
            // never let duplicates inflate opportunity counts or portfolio decisions.
            return Err(EngineError::IneligibleObservation);
        }

        if let StrategyDecision::Eligible {
            assessment,
            conservative_probability,
            quote_age_ms,
        } = evaluate(&candidate)?
        {
            ranked.push(RankedOpportunity {
                candidate,
                assessment,
                conservative_probability,
                quote_age_ms,
            });
        }
    }

    ranked.sort_by(|a, b| {
        b.assessment
            .net_ev
            .total_cmp(&a.assessment.net_ev)
            .then_with(|| b.assessment.gross_ev.total_cmp(&a.assessment.gross_ev))
            .then_with(|| a.quote_age_ms.cmp(&b.quote_age_ms))
            .then_with(|| a.candidate.event_id.cmp(b.candidate.event_id))
            .then_with(|| a.candidate.market_id.cmp(b.candidate.market_id))
            .then_with(|| a.candidate.selection_id.cmp(b.candidate.selection_id))
            .then_with(|| a.candidate.bookmaker_id.cmp(b.candidate.bookmaker_id))
    });
    Ok(ranked)
}

fn validate_candidate(candidate: &StrategyCandidate<'_>) -> EngineResult<()> {
    crate::probability::validate_probability(candidate.probability)?;
    if !candidate.probability_standard_error.is_finite()
        || candidate.probability_standard_error < 0.0
        || !candidate.uncertainty_z.is_finite()
        || candidate.uncertainty_z < 0.0
    {
        return Err(EngineError::InvalidProbability);
    }
    if !candidate.decimal_odds.is_finite() || candidate.decimal_odds <= 1.0 {
        return Err(EngineError::InvalidOdds);
    }
    if !candidate.costs_per_unit.is_finite()
        || !(0.0..1.0).contains(&candidate.costs_per_unit)
    {
        return Err(EngineError::InvalidCost);
    }
    if candidate.max_quote_age_ms < 0
        || candidate.quote_observed_at_ms < 0
        || candidate.now_ms < 0
    {
        return Err(EngineError::InvalidStake);
    }
    if !candidate.min_net_ev.is_finite() || !(0.0..1.0).contains(&candidate.min_net_ev) {
        return Err(EngineError::InvalidCost);
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn candidate() -> StrategyCandidate<'static> {
        StrategyCandidate {
            event_id: "event-1",
            sport: "football",
            market_id: "winner",
            selection_id: "home",
            bookmaker_id: "book-a",
            model_id: "football-1x2",
            model_version: "v1",
            model_eligible: true,
            probability: 0.60,
            probability_standard_error: 0.01,
            uncertainty_z: 1.0,
            decimal_odds: 2.0,
            costs_per_unit: 0.01,
            quote_observed_at_ms: 9_000,
            now_ms: 10_000,
            max_quote_age_ms: 2_000,
            min_net_ev: 0.02,
        }
    }

    #[test]
    fn conservative_edge_subtracts_uncertainty_and_costs() {
        let result = evaluate(&candidate()).unwrap();
        assert!(matches!(result, StrategyDecision::Eligible { .. }));
        if let StrategyDecision::Eligible {
            assessment,
            conservative_probability,
            ..
        } = result
        {
            assert!((conservative_probability - 0.59).abs() < 1e-12);
            assert!((assessment.net_ev - 0.17).abs() < 1e-12);
        }
    }

    #[test]
    fn rejects_stale_and_future_quotes() {
        let mut stale = candidate();
        stale.now_ms = 12_001;
        assert_eq!(
            evaluate(&stale).unwrap(),
            StrategyDecision::Rejected(RejectionReason::StaleQuote)
        );

        let mut future = candidate();
        future.quote_observed_at_ms = 10_001;
        assert_eq!(
            evaluate(&future).unwrap(),
            StrategyDecision::Rejected(RejectionReason::FutureQuote)
        );
    }

    #[test]
    fn rejects_ineligible_model_and_missing_identity() {
        let mut ineligible = candidate();
        ineligible.model_eligible = false;
        assert_eq!(
            evaluate(&ineligible).unwrap(),
            StrategyDecision::Rejected(RejectionReason::IneligibleModel)
        );

        let mut missing = candidate();
        missing.market_id = " ";
        assert_eq!(
            evaluate(&missing).unwrap(),
            StrategyDecision::Rejected(RejectionReason::MissingIdentity)
        );
    }

    #[test]
    fn ranking_is_deterministic_and_prefers_higher_net_ev() {
        let mut lower = candidate();
        lower.selection_id = "away";
        lower.decimal_odds = 1.9;
        let result = rank([lower, candidate()]).unwrap();
        assert_eq!(result.len(), 2);
        assert!(result[0].assessment.net_ev > result[1].assessment.net_ev);
    }

    #[test]
    fn duplicate_market_selection_bookmaker_is_rejected() {
        let item = candidate();
        assert_eq!(rank([item.clone(), item]), Err(EngineError::IneligibleObservation));
    }

    #[test]
    fn invalid_numeric_inputs_are_rejected_even_when_model_is_ineligible() {
        let mut invalid = candidate();
        invalid.model_eligible = false;
        invalid.probability = f64::NAN;
        assert_eq!(evaluate(&invalid), Err(EngineError::InvalidProbability));
    }

    #[test]
    fn edge_threshold_is_strict() {
        let mut item = candidate();
        item.min_net_ev = 0.17;
        assert_eq!(
            evaluate(&item).unwrap(),
            StrategyDecision::Rejected(RejectionReason::BelowNetEdge)
        );
    }

    #[test]
    fn rejects_invalid_edge_threshold() {
        let mut item = candidate();
        item.min_net_ev = f64::NAN;
        assert_eq!(evaluate(&item), Err(EngineError::InvalidCost));
    }
}
