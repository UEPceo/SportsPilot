package com.sportspilot.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OneXTwoOpportunityEngineTest {
    private fun input(
        approved: Boolean = true,
        receivedAt: Long = 1_000_000L,
        books: List<OneXTwoBook> = listOf(
            OneXTwoBook("reference-a", 2.10, 3.40, 3.70, 999_000L, 999_000L, true),
            OneXTwoBook("reference-b", 2.08, 3.45, 3.75, 999_000L, 999_000L, true)
        )
    ) = OneXTwoOpportunityInput(
        eventId = "bwin:fixture-1", homeTeam = "Home", awayTeam = "Away",
        kickoffAtMs = 2_000_000L, asOfMs = 1_000_000L,
        modelId = "la-liga-poisson", modelVersion = "research-1",
        modelApproved = approved, trainingMatches = 240,
        homeVenueMatches = 12, awayVenueMatches = 11,
        homeProbability = 0.55, drawProbability = 0.25, awayProbability = 0.20,
        standardError = 0.01, uncertaintyZ = 1.64,
        executableOdds = mapOf(
            OneXTwoSelection.HOME to 2.25,
            OneXTwoSelection.DRAW to 3.50,
            OneXTwoSelection.AWAY to 3.60
        ),
        executableObservedAtMs = receivedAt - 100L,
        executableReceivedAtMs = receivedAt,
        referenceBooks = books, costsPerUnit = 0.01,
        minimumNetEv = 0.02, minimumEdge = 0.015,
        maximumQuoteAgeMs = 10_000L
    )

    @Test fun approvedModelCanProducePositiveNetEvCandidate() {
        val result = OneXTwoOpportunityEngine.evaluate(input())
        assertEquals(null, result.rejectedReason)
        assertEquals(3, result.opportunities.size)
        assertTrue(result.opportunities.any { it.selection == OneXTwoSelection.HOME && it.netEv > 0.02 })
        assertTrue(result.opportunities.filter { it.approvedRecommendation }.all { it.netEv >= 0.02 && it.edge >= 0.015 })
    }

    @Test fun unapprovedModelNeverProducesLiveRecommendation() {
        val result = OneXTwoOpportunityEngine.evaluate(input(approved = false))
        assertEquals(null, result.rejectedReason)
        assertFalse(result.opportunities.any { it.approvedRecommendation })
        assertTrue(result.opportunities.all { "model_not_approved" in it.reasonCodes })
    }

    @Test fun staleExecutableQuoteFailsClosed() {
        val result = OneXTwoOpportunityEngine.evaluate(input(receivedAt = 900_000L))
        assertEquals("stale_executable_quote", result.rejectedReason)
    }

    @Test fun requiresIndependentCompleteReferenceBooks() {
        val oneBook = input(books = listOf(
            OneXTwoBook("reference-a", 2.10, 3.40, 3.70, 999_000L, 999_000L, true)
        ))
        assertEquals(
            "insufficient_independent_reference_books",
            OneXTwoOpportunityEngine.evaluate(oneBook).rejectedReason
        )
    }

    @Test fun referenceSourceCannotBeBwin() {
        val books = listOf(
            OneXTwoBook("bwin", 2.10, 3.40, 3.70, 999_000L, 999_000L, true),
            OneXTwoBook("reference-b", 2.08, 3.45, 3.75, 999_000L, 999_000L, true)
        )
        assertEquals(
            "insufficient_independent_reference_books",
            OneXTwoOpportunityEngine.evaluate(input(books = books)).rejectedReason
        )
    }
}
