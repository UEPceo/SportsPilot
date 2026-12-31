//! In-play position management. Pure decision logic; never executes a bet or cash-out.
use serde::{Deserialize, Serialize};
#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum MatchPhase {
    FirstHalf,
    HalfTime,
    SecondHalf,
    ExtraTime,
    InProgress,
    Break,
    Finished,
    Suspended,
}

#[derive(Debug, Clone, PartialEq, Deserialize)]
pub struct InPlaySnapshot {
    pub event_sequence: u64,
    pub observed_at_ms: i64,
    pub now_ms: i64,
    pub phase: MatchPhase,
    pub minute: Option<u16>,
    pub home_score: Option<u16>,
    pub away_score: Option<u16>,
    pub home_red_cards: Option<u8>,
    pub away_red_cards: Option<u8>,
    /// Recomputed probability of the original selection winning, conditional on current match state.
    pub updated_probability: f64,
    pub probability_standard_error: f64,
    pub decimal_odds_now: f64,
    /// Per-unit transaction/commission costs for an incremental stake, expressed as a fraction.
    pub costs_per_unit: f64,
    pub quote_age_ms: i64,
    pub model_age_ms: i64,
    pub feed_healthy: bool,
    pub market_open: bool,
    /// Stable digest/identifier of the event-state evidence used by the model.
    pub state_evidence_id: String,
}

#[derive(Debug, Clone, PartialEq, Deserialize)]
pub struct OpenPosition {
    pub position_id: String,
    pub original_stake: f64,
    /// Gross payout if the original selection wins, including returned stake.
    pub potential_return: f64,
    pub cashout_available: bool,
    /// Current cash-out amount, in account currency, net of any cash-out fee.
    pub cashout_value: f64,
    pub additional_stake_already_added: f64,
}

#[derive(Debug, Clone, Copy, PartialEq, Deserialize)]
pub struct InPlayPolicy {
    pub max_snapshot_age_ms: i64,
    pub max_model_age_ms: i64,
    pub uncertainty_z: f64,
    pub min_additional_net_ev: f64,
    pub min_additional_stake: f64,
    pub max_additional_stake: f64,
    pub max_additional_bankroll_fraction: f64,
    pub available_bankroll: f64,
    pub fractional_kelly: f64,
    pub remaining_total_risk_capacity: f64,
    pub remaining_event_risk_capacity: f64,
    pub remaining_sport_risk_capacity: f64,
    pub remaining_market_risk_capacity: f64,
    pub remaining_bookmaker_risk_capacity: f64,
    pub remaining_risk_group_capacity: f64,
    /// Minimum cash-out advantage over expected hold value required to recommend closing.
    pub close_advantage: f64,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(tag = "action", rename_all = "snake_case")]
pub enum InPlayAction {
    /// Keep the current position; no additional exposure.
    HoldToSettle { expected_hold_value: f64, reason: &'static str },
    /// Recommend a bounded incremental PAPER stake. This is not an execution command.
    AddExposure { recommended_stake: f64, incremental_net_ev: f64, updated_probability: f64 },
    /// Recommend taking the available cash-out.
    ClosePosition { cashout_value: f64, expected_hold_value: f64, advantage: f64 },
    /// No increase or close decision is safe with the supplied data.
    SuspendManagement { reason: &'static str },
    /// Event is over; settlement must use a verified result source.
    AwaitVerifiedSettlement,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct InPlayDecision {
    pub position_id: String,
    pub event_sequence: u64,
    pub observed_at_ms: i64,
    pub state_evidence_id: String,
    pub action: InPlayAction,
}

fn finite_nonnegative(value: f64) -> bool {
    value.is_finite() && value >= 0.0
}

/// Evaluate an open position against the latest match-state snapshot.
///
/// The probability must already be produced by an eligible in-play model. Match facts
/// (score, cards, phase, etc.) are carried for provenance and audit; this module does not
/// pretend that raw score changes can be translated into probability without a model.
pub fn evaluate_in_play(
    position: OpenPosition,
    snapshot: InPlaySnapshot,
    policy: InPlayPolicy,
) -> Result<InPlayDecision, &'static str> {
    if position.position_id.is_empty() || snapshot.state_evidence_id.is_empty() {
        return Err("missing_position_or_evidence_identity");
    }
    if !finite_nonnegative(position.original_stake)
        || position.original_stake <= 0.0
        || !finite_nonnegative(position.potential_return)
        || position.potential_return < position.original_stake
        || !finite_nonnegative(position.cashout_value)
        || !finite_nonnegative(position.additional_stake_already_added)
        || !finite_nonnegative(snapshot.updated_probability)
        || snapshot.updated_probability > 1.0
        || !finite_nonnegative(snapshot.probability_standard_error)
        || snapshot.probability_standard_error > 1.0
        || !snapshot.decimal_odds_now.is_finite()
        || snapshot.decimal_odds_now <= 1.0
        || !finite_nonnegative(snapshot.costs_per_unit)
        || snapshot.costs_per_unit >= 1.0
        || !finite_nonnegative(policy.uncertainty_z)
        || !finite_nonnegative(policy.min_additional_net_ev)
        || !finite_nonnegative(policy.min_additional_stake)
        || !finite_nonnegative(policy.max_additional_stake)
        || !finite_nonnegative(policy.max_additional_bankroll_fraction)
        || policy.max_additional_bankroll_fraction > 1.0
        || !finite_nonnegative(policy.available_bankroll)
        || !finite_nonnegative(policy.fractional_kelly)
        || policy.fractional_kelly > 1.0
        || !finite_nonnegative(policy.remaining_total_risk_capacity)
        || !finite_nonnegative(policy.remaining_event_risk_capacity)
        || !finite_nonnegative(policy.remaining_sport_risk_capacity)
        || !finite_nonnegative(policy.remaining_market_risk_capacity)
        || !finite_nonnegative(policy.remaining_bookmaker_risk_capacity)
        || !finite_nonnegative(policy.remaining_risk_group_capacity)
        || !finite_nonnegative(policy.close_advantage)
        || policy.max_snapshot_age_ms < 0
        || policy.max_model_age_ms < 0
        || snapshot.quote_age_ms < 0
        || snapshot.model_age_ms < 0
        || snapshot.observed_at_ms < 0
        || snapshot.observed_at_ms > snapshot.now_ms
        || snapshot.now_ms < 0
    {
        return Err("invalid_in_play_input");
    }

    let base = InPlayDecision {
        position_id: position.position_id.to_owned(),
        event_sequence: snapshot.event_sequence,
        observed_at_ms: snapshot.observed_at_ms,
        state_evidence_id: snapshot.state_evidence_id.to_owned(),
        action: InPlayAction::SuspendManagement { reason: "uninitialized" },
    };

    if !snapshot.feed_healthy {
        return Ok(InPlayDecision {
            action: InPlayAction::SuspendManagement { reason: "event_or_feed_unavailable" },
            ..base
        });
    }
    let snapshot_age = snapshot.now_ms - snapshot.observed_at_ms;
    if snapshot_age > policy.max_snapshot_age_ms {
        return Ok(InPlayDecision {
            action: InPlayAction::SuspendManagement { reason: "stale_match_or_quote_snapshot" },
            ..base
        });
    }
    if snapshot.phase == MatchPhase::Finished {
        return Ok(InPlayDecision { action: InPlayAction::AwaitVerifiedSettlement, ..base });
    }
    if snapshot.phase == MatchPhase::Suspended || !snapshot.market_open {
        return Ok(InPlayDecision {
            action: InPlayAction::SuspendManagement { reason: "event_or_feed_unavailable" },
            ..base
        });
    }
    if snapshot.quote_age_ms > policy.max_snapshot_age_ms {
        return Ok(InPlayDecision {
            action: InPlayAction::SuspendManagement { reason: "stale_match_or_quote_snapshot" },
            ..base
        });
    }
    if snapshot.model_age_ms > policy.max_model_age_ms {
        return Ok(InPlayDecision {
            action: InPlayAction::SuspendManagement { reason: "stale_in_play_model" },
            ..base
        });
    }

    let conservative_probability =
        (snapshot.updated_probability - policy.uncertainty_z * snapshot.probability_standard_error)
            .clamp(0.0, 1.0);
    let expected_hold_value = conservative_probability * position.potential_return;

    if position.cashout_available
        && position.cashout_value > expected_hold_value + policy.close_advantage
    {
        return Ok(InPlayDecision {
            action: InPlayAction::ClosePosition {
                cashout_value: position.cashout_value,
                expected_hold_value,
                advantage: position.cashout_value - expected_hold_value,
            },
            ..base
        });
    }

    let incremental_net_ev =
        conservative_probability * snapshot.decimal_odds_now - 1.0 - snapshot.costs_per_unit;
    let remaining_additional_cap =
        (policy.max_additional_stake - position.additional_stake_already_added).max(0.0);
    let effective_win_profit = snapshot.decimal_odds_now - 1.0 - snapshot.costs_per_unit;
    let kelly_denominator = (1.0 + snapshot.costs_per_unit) * effective_win_profit;
    let full_kelly = if kelly_denominator > 0.0 {
        (incremental_net_ev / kelly_denominator).clamp(0.0, 1.0)
    } else {
        0.0
    };
    let kelly_stake = policy.available_bankroll * policy.fractional_kelly * full_kelly;
    let add_capacity = remaining_additional_cap
        .min(policy.available_bankroll * policy.max_additional_bankroll_fraction)
        .min(policy.remaining_total_risk_capacity)
        .min(policy.remaining_event_risk_capacity)
        .min(policy.remaining_sport_risk_capacity)
        .min(policy.remaining_market_risk_capacity)
        .min(policy.remaining_bookmaker_risk_capacity)
        .min(policy.remaining_risk_group_capacity)
        .min(kelly_stake);
    if incremental_net_ev >= policy.min_additional_net_ev
        && add_capacity >= policy.min_additional_stake
    {
        return Ok(InPlayDecision {
            action: InPlayAction::AddExposure {
                recommended_stake: add_capacity,
                incremental_net_ev,
                updated_probability: conservative_probability,
            },
            ..base
        });
    }

    Ok(InPlayDecision {
        action: InPlayAction::HoldToSettle {
            expected_hold_value,
            reason: if incremental_net_ev < policy.min_additional_net_ev {
                "no_sufficient_incremental_edge"
            } else {
                "additional_risk_capacity_unavailable"
            },
        },
        ..base
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn position() -> OpenPosition {
        OpenPosition {
            position_id: "paper-1".into(),
            original_stake: 10.0,
            potential_return: 22.0,
            cashout_available: true,
            cashout_value: 12.0,
            additional_stake_already_added: 0.0,
        }
    }
    fn snapshot() -> InPlaySnapshot {
        InPlaySnapshot {
            event_sequence: 42,
            observed_at_ms: 9_950,
            now_ms: 10_000,
            phase: MatchPhase::SecondHalf,
            minute: Some(67),
            home_score: Some(1),
            away_score: Some(0),
            home_red_cards: Some(0),
            away_red_cards: Some(0),
            updated_probability: 0.70,
            probability_standard_error: 0.02,
            decimal_odds_now: 1.80,
            costs_per_unit: 0.01,
            quote_age_ms: 50,
            model_age_ms: 50,
            feed_healthy: true,
            market_open: true,
            state_evidence_id: "fixture-state-42".into(),
        }
    }
    fn policy() -> InPlayPolicy {
        InPlayPolicy {
            max_snapshot_age_ms: 1_000,
            max_model_age_ms: 1_000,
            uncertainty_z: 1.0,
            min_additional_net_ev: 0.05,
            min_additional_stake: 1.0,
            max_additional_stake: 10.0,
            max_additional_bankroll_fraction: 0.02,
            available_bankroll: 1_000.0,
            fractional_kelly: 0.25,
            remaining_total_risk_capacity: 20.0,
            remaining_event_risk_capacity: 8.0,
            remaining_sport_risk_capacity: 12.0,
            remaining_market_risk_capacity: 12.0,
            remaining_bookmaker_risk_capacity: 12.0,
            remaining_risk_group_capacity: 12.0,
            close_advantage: 0.50,
        }
    }

    #[test]
    fn recommends_add_only_when_incremental_edge_and_capacity_exist() {
        let d = evaluate_in_play(position(), snapshot(), policy()).unwrap();
        assert!(matches!(d.action, InPlayAction::AddExposure { recommended_stake: 8.0, .. }));
    }
    #[test]
    fn recommends_close_when_cashout_exceeds_conservative_hold_value() {
        let mut p = position();
        p.cashout_value = 20.0;
        let d = evaluate_in_play(p, snapshot(), policy()).unwrap();
        assert!(matches!(d.action, InPlayAction::ClosePosition { .. }));
    }
    #[test]
    fn holds_when_no_incremental_edge_and_cashout_is_not_attractive() {
        let mut s = snapshot();
        s.updated_probability = 0.30;
        let mut p = position();
        p.cashout_value = 1.0;
        let d = evaluate_in_play(p, s, policy()).unwrap();
        assert!(matches!(d.action, InPlayAction::HoldToSettle { .. }));
    }
    #[test]
    fn stale_feed_suspends_management_and_never_adds() {
        let mut s = snapshot();
        s.observed_at_ms = 1;
        let d = evaluate_in_play(position(), s, policy()).unwrap();
        assert!(matches!(d.action, InPlayAction::SuspendManagement { reason: "stale_match_or_quote_snapshot" }));
    }
    #[test]
    fn unhealthy_feed_suspends_management() {
        let mut s = snapshot();
        s.feed_healthy = false;
        let d = evaluate_in_play(position(), s, policy()).unwrap();
        assert!(matches!(d.action, InPlayAction::SuspendManagement { .. }));
    }
    #[test]
    fn finished_match_waits_for_verified_settlement() {
        let mut s = snapshot();
        s.phase = MatchPhase::Finished;
        let d = evaluate_in_play(position(), s, policy()).unwrap();
        assert_eq!(d.action, InPlayAction::AwaitVerifiedSettlement);
    }

    #[test]
    fn stale_finished_snapshot_does_not_trigger_settlement_transition() {
        let mut s = snapshot();
        s.phase = MatchPhase::Finished;
        s.observed_at_ms = 1;
        let d = evaluate_in_play(position(), s, policy()).unwrap();
        assert!(matches!(d.action, InPlayAction::SuspendManagement { reason: "stale_match_or_quote_snapshot" }));
    }

    #[test]
    fn caps_additional_stake_by_all_remaining_limits() {
        let mut p = policy();
        p.remaining_event_risk_capacity = 0.5;
        let d = evaluate_in_play(position(), snapshot(), p).unwrap();
        assert!(matches!(d.action, InPlayAction::HoldToSettle { reason: "additional_risk_capacity_unavailable", .. }));
    }

    #[test]
    fn zero_kelly_fraction_never_recommends_additional_exposure() {
        let mut p = policy();
        p.fractional_kelly = 0.0;
        let d = evaluate_in_play(position(), snapshot(), p).unwrap();
        assert!(matches!(d.action, InPlayAction::HoldToSettle { .. }));
    }

    #[test]
    fn every_portfolio_dimension_caps_incremental_stake() {
        let mut p = policy();
        p.remaining_risk_group_capacity = 0.25;
        let d = evaluate_in_play(position(), snapshot(), p).unwrap();
        assert!(matches!(d.action, InPlayAction::HoldToSettle { reason: "additional_risk_capacity_unavailable", .. }));
    }

    #[test]
    fn rejects_invalid_probability_and_odds() {
        let mut s = snapshot();
        s.updated_probability = f64::NAN;
        assert_eq!(evaluate_in_play(position(), s, policy()), Err("invalid_in_play_input"));
    }
}
