package com.sportspilot.app

import org.junit.Assert.*
import org.junit.Test

class ReferenceOpportunityEngineTest {
    private val now = 1_798_000_000_000L
    private val estimate = FootballDataMatchEstimate(
        fixtureId = "football-data:1",
        asOfMs = now,
        homeTeamId = 10,
        awayTeamId = 20,
        homeTeamName = "Real Madrid",
        awayTeamName = "FC Barcelona",
        homeProbability = 0.53,
        drawProbability = 0.24,
        awayProbability = 0.23,
        expectedHomeGoals = 1.8,
        expectedAwayGoals = 1.1,
        trainingMatches = 120,
        homeVenueMatches = 12,
        awayVenueMatches = 11
    )

    private fun event(
        home: String = "Real Madrid",
        away: String = "FC Barcelona",
        updated: Long = now - 30_000L,
        outcomes: List<OddsApiReferenceOutcome> = listOf(
            OddsApiReferenceOutcome("Real Madrid", 2.0),
            OddsApiReferenceOutcome("Draw", 3.5),
            OddsApiReferenceOutcome("FC Barcelona", 4.0)
        )
    ) = OddsApiReferenceEvent(
        providerEventId = "provider-1",
        bookmakerKey = "pinnacle",
        homeTeam = home,
        awayTeam = away,
        commenceAtMs = now + 86_400_000L,
        marketUpdatedAtMs = updated,
        outcomes = outcomes
    )

    @Test fun computesDeVigEdgeAndReferenceEv() {
        val result = ReferenceOpportunityEngine.evaluate(estimate, event(), now + 86_400_000L, now)
        assertTrue(result.matched)
        assertEquals(3, result.opportunities.size)
        assertEquals(ReferenceSelection.HOME, result.opportunities.first().selection)
        assertTrue(result.opportunities.first().edge > 0.0)
        assertTrue(result.opportunities.first().referenceEv > 0.0)
        assertEquals(1.0, result.opportunities.sumOf { it.marketFairProbability }, 1e-8)
    }

    @Test fun rejectsStaleReferencePrices() {
        val result = ReferenceOpportunityEngine.evaluate(estimate, event(updated = now - 120_001L), now + 86_400_000L, now)
        assertEquals("stale_reference_quote", result.reason)
    }

    @Test fun rejectsTeamMismatchAndIncompleteMarket() {
        assertEquals("team_identity_mismatch",
            ReferenceOpportunityEngine.evaluate(estimate, event(home = "Atletico Madrid"), now + 86_400_000L, now).reason)
        assertEquals("incomplete_reference_market",
            ReferenceOpportunityEngine.evaluate(estimate, event(outcomes = listOf(
                OddsApiReferenceOutcome("Real Madrid", 2.0),
                OddsApiReferenceOutcome("Draw", 3.5)
            )), now + 86_400_000L, now).reason)
    }

    @Test fun neverCallsReferencePriceExecutable() {
        val result = ReferenceOpportunityEngine.evaluate(estimate, event(), now + 86_400_000L, now)
        assertTrue(result.opportunities.all { it.status == "research_candidate" || it.status == "below_research_threshold" })
    }
}
