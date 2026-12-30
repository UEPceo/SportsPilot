use crate::{EngineError, EngineResult};
use std::collections::BTreeMap;

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct PortfolioLimits {
    pub max_total: f64,
    pub max_event: f64,
    pub max_sport: f64,
    pub max_market: f64,
    pub max_bookmaker: f64,
    pub max_risk_group: f64,
}

impl PortfolioLimits {
    fn validate(self) -> EngineResult<Self> {
        for limit in [
            self.max_total,
            self.max_event,
            self.max_sport,
            self.max_market,
            self.max_bookmaker,
            self.max_risk_group,
        ] {
            if !limit.is_finite() || limit < 0.0 {
                return Err(EngineError::InvalidStake);
            }
        }
        Ok(self)
    }
}

#[derive(Debug, Clone, Copy)]
pub struct ExposureProposal<'a> {
    pub event: &'a str,
    pub sport: &'a str,
    pub market: &'a str,
    pub bookmaker: &'a str,
    pub risk_group: &'a str,
    pub stake: f64,
}

#[derive(Debug, Clone, Default, PartialEq)]
pub struct Exposure {
    pub total: f64,
    pub by_event: BTreeMap<String, f64>,
    pub by_sport: BTreeMap<String, f64>,
    pub by_market: BTreeMap<String, f64>,
    pub by_bookmaker: BTreeMap<String, f64>,
    pub by_risk_group: BTreeMap<String, f64>,
}

impl Exposure {
    /// Compatibility helper for callers that only track event and sport.
    pub fn add(&mut self, event: &str, sport: &str, stake: f64) -> EngineResult<()> {
        self.add_with_dimensions(event, sport, "unspecified", "unspecified", stake)
    }

    /// Adds exposure atomically: all identifiers, amounts and resulting sums are
    /// validated before any map or total is mutated.
    pub fn add_with_dimensions(
        &mut self,
        event: &str,
        sport: &str,
        market: &str,
        bookmaker: &str,
        stake: f64,
    ) -> EngineResult<()> {
        if event.trim().is_empty()
            || sport.trim().is_empty()
            || market.trim().is_empty()
            || bookmaker.trim().is_empty()
            || !stake.is_finite()
            || stake <= 0.0
        {
            return Err(EngineError::InvalidStake);
        }

        let total = self.total + stake;
        let event_total = self.event_exposure(event) + stake;
        let sport_total = self.sport_exposure(sport) + stake;
        let market_total = self.market_exposure(market) + stake;
        let bookmaker_total = self.bookmaker_exposure(bookmaker) + stake;
        if [
            total,
            event_total,
            sport_total,
            market_total,
            bookmaker_total,
        ]
        .iter()
        .any(|value| !value.is_finite())
        {
            return Err(EngineError::InvalidStake);
        }

        self.total = total;
        *self.by_event.entry(event.to_owned()).or_default() = event_total;
        *self.by_sport.entry(sport.to_owned()).or_default() = sport_total;
        *self.by_market.entry(market.to_owned()).or_default() = market_total;
        *self.by_bookmaker.entry(bookmaker.to_owned()).or_default() = bookmaker_total;
        Ok(())
    }

    /// Assigns exposure to an explicit correlation bucket. Correlation is not inferred.
    pub fn add_with_risk_group(
        &mut self, event: &str, sport: &str, market: &str, bookmaker: &str,
        risk_group: &str, stake: f64,
    ) -> EngineResult<()> {
        if risk_group.trim().is_empty() || !stake.is_finite() || stake <= 0.0 {
            return Err(EngineError::InvalidStake);
        }
        let next = self.risk_group_exposure(risk_group) + stake;
        if !next.is_finite() { return Err(EngineError::InvalidStake); }
        self.add_with_dimensions(event, sport, market, bookmaker, stake)?;
        *self.by_risk_group.entry(risk_group.to_owned()).or_default() = next;
        Ok(())
    }

    pub fn can_add(
        &self,
        event: &str,
        sport: &str,
        market: &str,
        bookmaker: &str,
        stake: f64,
        limits: PortfolioLimits,
    ) -> EngineResult<bool> {
        let limits = limits.validate()?;
        if event.trim().is_empty()
            || sport.trim().is_empty()
            || market.trim().is_empty()
            || bookmaker.trim().is_empty()
            || !stake.is_finite()
            || stake <= 0.0
        {
            return Err(EngineError::InvalidStake);
        }

        let proposed = [
            (self.total + stake, limits.max_total),
            (self.event_exposure(event) + stake, limits.max_event),
            (self.sport_exposure(sport) + stake, limits.max_sport),
            (self.market_exposure(market) + stake, limits.max_market),
            (
                self.bookmaker_exposure(bookmaker) + stake,
                limits.max_bookmaker,
            ),
        ];
        if proposed.iter().any(|(amount, _)| !amount.is_finite()) {
            return Err(EngineError::InvalidStake);
        }
        Ok(proposed.iter().all(|(amount, limit)| *amount <= *limit))
    }

    pub fn can_add_with_risk_group(
        &self,
        proposal: ExposureProposal<'_>,
        limits: PortfolioLimits,
    ) -> EngineResult<bool> {
        if proposal.risk_group.trim().is_empty() {
            return Err(EngineError::InvalidStake);
        }
        if !self.can_add(
            proposal.event, proposal.sport, proposal.market, proposal.bookmaker,
            proposal.stake, limits,
        )? {
            return Ok(false);
        }
        let proposed = self.risk_group_exposure(proposal.risk_group) + proposal.stake;
        if !proposed.is_finite() {
            return Err(EngineError::InvalidStake);
        }
        Ok(proposed <= limits.max_risk_group)
    }

    pub fn risk_group_exposure(&self, risk_group: &str) -> f64 {
        self.by_risk_group.get(risk_group).copied().unwrap_or(0.0)
    }

    pub fn event_exposure(&self, event: &str) -> f64 {
        self.by_event.get(event).copied().unwrap_or(0.0)
    }

    pub fn sport_exposure(&self, sport: &str) -> f64 {
        self.by_sport.get(sport).copied().unwrap_or(0.0)
    }

    pub fn market_exposure(&self, market: &str) -> f64 {
        self.by_market.get(market).copied().unwrap_or(0.0)
    }

    pub fn bookmaker_exposure(&self, bookmaker: &str) -> f64 {
        self.by_bookmaker.get(bookmaker).copied().unwrap_or(0.0)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn limits() -> PortfolioLimits {
        PortfolioLimits {
            max_total: 100.0,
            max_event: 40.0,
            max_sport: 70.0,
            max_market: 50.0,
            max_bookmaker: 60.0,
            max_risk_group: 45.0,
        }
    }

    #[test]
    fn tracks_exposure_across_dimensions() {
        let mut exposure = Exposure::default();
        exposure
            .add_with_dimensions("event-1", "football", "match-winner", "book-a", 25.0)
            .unwrap();

        assert_eq!(exposure.total, 25.0);
        assert_eq!(exposure.event_exposure("event-1"), 25.0);
        assert_eq!(exposure.sport_exposure("football"), 25.0);
        assert_eq!(exposure.market_exposure("match-winner"), 25.0);
        assert_eq!(exposure.bookmaker_exposure("book-a"), 25.0);
    }

    #[test]
    fn explicit_risk_group_cap_aggregates_exposure() {
        let mut exposure = Exposure::default();
        exposure.add_with_risk_group("e1","football","winner","a","same-match",25.0).unwrap();
        assert_eq!(exposure.risk_group_exposure("same-match"),25.0);
        assert!(!exposure.can_add_with_risk_group(ExposureProposal { event:"e2", sport:"football", market:"handicap", bookmaker:"b", risk_group:"same-match", stake:25.0 },limits()).unwrap());
        assert!(exposure.can_add_with_risk_group(ExposureProposal { event:"e2", sport:"football", market:"handicap", bookmaker:"b", risk_group:"independent", stake:25.0 },limits()).unwrap());
    }

    #[test]
    fn rejects_proposal_that_breaches_one_dimension() {
        let mut exposure = Exposure::default();
        exposure
            .add_with_dimensions("event-1", "football", "match-winner", "book-a", 25.0)
            .unwrap();

        assert!(!exposure
            .can_add("event-1", "football", "match-winner", "book-a", 20.0, limits())
            .unwrap());
        assert!(exposure
            .can_add("event-2", "tennis", "set-winner", "book-b", 20.0, limits())
            .unwrap());
    }

    #[test]
    fn invalid_add_is_atomic() {
        let mut exposure = Exposure::default();
        assert_eq!(
            exposure.add_with_dimensions("event-1", "football", "market", "book", f64::MAX),
            Ok(())
        );
        let before = exposure.clone();
        assert_eq!(
            exposure.add_with_dimensions("event-1", "football", "market", "book", f64::MAX),
            Err(EngineError::InvalidStake)
        );
        assert_eq!(exposure, before);
    }

    #[test]
    fn rejects_invalid_limit() {
        let exposure = Exposure::default();
        let mut invalid = limits();
        invalid.max_event = f64::NAN;
        assert_eq!(
            exposure.can_add("e", "s", "m", "b", 1.0, invalid),
            Err(EngineError::InvalidStake)
        );
    }
}
