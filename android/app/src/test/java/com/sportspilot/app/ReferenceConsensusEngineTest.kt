package com.sportspilot.app

import org.junit.Assert.*
import org.junit.Test

class ReferenceConsensusEngineTest {
    private val now = java.time.Instant.parse("2027-01-01T12:00:00Z").toEpochMilli()
    private val kickoff = now + 3_600_000L
    private val estimate = FootballDataMatchEstimate(
        fixtureId = "fixture-1", asOfMs = now - 10_000L,
        homeTeamId = 1, awayTeamId = 2,
        homeTeamName = "Atlético Madrid", awayTeamName = "Real Madrid",
        homeProbability = 0.50, drawProbability = 0.27, awayProbability = 0.23,
        expectedHomeGoals = 1.6, expectedAwayGoals = 0.9,
        trainingMatches = 100, homeVenueMatches = 10, awayVenueMatches = 10
    )

    private fun market(book: String, prices: List<Double>, updated: Long = now - 5_000L) =
        OddsApiReferenceEvent(
            providerEventId = "odds-event-1",
            bookmakerKey = book,
            homeTeam = "Atletico Madrid",
            awayTeam = "Real Madrid",
            commenceAtMs = kickoff,
            marketUpdatedAtMs = updated,
            outcomes = listOf(
                OddsApiReferenceOutcome("Atletico Madrid", prices[0]),
                OddsApiReferenceOutcome("Draw", prices[1]),
                OddsApiReferenceOutcome("Real Madrid", prices[2])
            )
        )

    @Test fun requiresTwoFreshCompleteBookmakersAndBuildsMedianConsensus() {
        val result = ReferenceConsensusEngine.evaluate(
            estimate,
            listOf(
                market("pinnacle", listOf(2.0, 3.5, 4.0)),
                market("bet365", listOf(2.1, 3.4, 3.8))
            ),
            kickoff, now
        )
        assertTrue(result.matched)
        assertEquals(2, result.sourceCount)
        assertEquals(setOf("bet365", "pinnacle"), result.sourceNames.toSet())
        assertEquals(3, result.opportunities.size)
        assertTrue(result.opportunities.all { it.marketFairProbability in 0.0..1.0 })
        assertEquals(1.0, result.opportunities.sumOf { it.marketFairProbability }, 0.03)
    }

    @Test fun refusesSingleBookmakerOrStaleQuotes() {
        val one = ReferenceConsensusEngine.evaluate(
            estimate, listOf(market("pinnacle", listOf(2.0, 3.5, 4.0))), kickoff, now
        )
        assertFalse(one.matched)
        assertEquals("fewer_than_2_fresh_complete_bookmakers", one.reason)
        val stale = ReferenceConsensusEngine.evaluate(
            estimate,
            listOf(
                market("pinnacle", listOf(2.0, 3.5, 4.0), now - 300_000L),
                market("bet365", listOf(2.1, 3.4, 3.8))
            ),
            kickoff, now
        )
        assertFalse(stale.matched)
    }
}
