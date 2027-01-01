package com.sportspilot.app

import org.junit.Assert.assertEquals
import org.junit.Test

class PaperQuoteGateTest {
    private fun quote(odds: Double = 2.0, seenAt: Long = 9_900L, open: Boolean = true) =
        CurrentQuoteRecord(
            quoteKey = "q1",
            fixtureId = "football:event-1",
            marketId = "football:event-1:match-winner",
            selectionId = "football:event-1:match-winner:home:default",
            priceType = "default",
            decimalOdds = odds,
            isOpen = open,
            rawJson = "{}",
            lastSeenAtMs = seenAt,
            providerTimestampMs = null
        )

    @Test fun acceptsFreshOpenQuoteAsCandidateOnly() {
        assertEquals(true, PaperQuoteGate.evaluate(quote(), 10_000L, 500L) is PaperQuoteGateResult.Staged)
    }

    @Test fun rejectsFutureAndStaleQuotes() {
        assertEquals("future_quote", (PaperQuoteGate.evaluate(quote(seenAt = 10_001L), 10_000L, 500L) as PaperQuoteGateResult.Rejected).reason)
        assertEquals("stale_quote", (PaperQuoteGate.evaluate(quote(seenAt = 9_000L), 10_000L, 500L) as PaperQuoteGateResult.Rejected).reason)
    }

    @Test fun rejectsSuspendedAndInvalidOdds() {
        assertEquals("market_suspended", (PaperQuoteGate.evaluate(quote(open = false), 10_000L, 500L) as PaperQuoteGateResult.Rejected).reason)
        assertEquals("invalid_decimal_odds", (PaperQuoteGate.evaluate(quote(odds = 1.0), 10_000L, 500L) as PaperQuoteGateResult.Rejected).reason)
    }
}
