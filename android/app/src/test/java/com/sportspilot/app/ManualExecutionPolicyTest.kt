package com.sportspilot.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ManualExecutionPolicyTest {
    @Test fun rejectsAcceptedOddsBelowMinimum() {
        assertEquals(
            "accepted_price_below_minimum",
            ManualExecutionPolicy.evaluate(0.55, 2.0, 1.95, 1.90, 10.0, 10.0, 0.0)
        )
    }

    @Test fun rejectsMinimumOddsBelowRequiredEdgeFloor() {
        assertEquals(
            "minimum_price_below_edge_floor",
            ManualExecutionPolicy.evaluate(0.55, 2.0, 1.80, 2.0, 10.0, 10.0, 0.0)
        )
    }

    @Test fun rejectsStakeAboveRiskAuthorization() {
        assertEquals(
            "accepted_stake_exceeds_risk_authorization",
            ManualExecutionPolicy.evaluate(0.55, 2.0, 1.95, 2.0, 10.0, 10.01, 0.0)
        )
    }

    @Test fun derivesMinimumOddsFromConservativeProbabilityAndEdgeFloor() {
        assertEquals(1.8545454545, ManualExecutionPolicy.minimumOdds(0.55), 1e-9)
    }

    @Test fun computesNetEvAtAcceptedPrice() {
        assertEquals(0.10, ManualExecutionPolicy.netEv(0.55, 2.0, 0.0), 1e-12)
        assertEquals(0.045, ManualExecutionPolicy.netEv(0.55, 2.0, 0.1), 1e-12)
    }

    @Test fun quotePreflightRejectsStaleClosedWrongSourceAndIdentity() {
        fun check(source: String = "bwin", fixture: String = "f1", open: Boolean = true, seen: Long = 99_000L) =
            ManualExecutionPolicy.quoteRejection(
                source, fixture, "1x2", "home", "f1", "1x2", "home",
                open, seen, 100_000L, 2.0, 1.9, 30_000L
            )
        assertNull(check())
        assertEquals("execution_quote_wrong_source", check(source = "other"))
        assertEquals("execution_quote_identity_mismatch", check(fixture = "other"))
        assertEquals("execution_quote_market_closed", check(open = false))
        assertEquals("execution_quote_stale_or_future", check(seen = 60_000L))
        assertEquals("execution_quote_stale_or_future", check(seen = 100_001L))
    }

    @Test fun acceptsValidExecution() {
        assertNull(ManualExecutionPolicy.evaluate(0.55, 2.0, 1.95, 2.05, 8.0, 7.5, 0.0))
    }

    @Test fun manualAnalyticsReconcilesAcceptedSettledAndSkippedOutcomes() {
        val accepted = ManualExecutionRecord(
            executionId = "e1", decisionKey = "d1", predictionId = "p1",
            bookmakerId = "book", eventId = "event", marketId = "1x2", selectionId = "home",
            referenceOdds = 2.0, minimumAcceptableOdds = 1.85, acceptedOdds = 2.0,
            proposedStake = 10.0, acceptedStake = 8.0, conservativeProbability = 0.55,
            commissionRate = 0.0, minimumNetEv = 0.02, netEvAtAcceptedPrice = 0.10,
            slippageFraction = 0.0, status = "settled_won", createdAtMs = 100L,
            settledAtMs = 200L, outcome = "won", grossReturn = 16.0, netProfit = 8.0,
            resultSourceId = "official-result"
        )
        val open = accepted.copy(
            executionId = "e2", decisionKey = "d2", predictionId = "p2",
            status = "accepted", settledAtMs = null, outcome = null,
            grossReturn = null, netProfit = null, resultSourceId = null
        )
        val skipped = ManualOpportunityDispositionRecord(
            dispositionId = "x1", decisionKey = "d3", bookmakerId = "book",
            eventId = "event3", marketId = "1x2", selectionId = "away",
            referenceOdds = 2.1, observedOdds = 1.8, proposedStake = 5.0,
            reasonCode = "price_below_minimum", createdAtMs = 300L
        )
        val ledger = listOf(
            ManualLedgerEntryRecord("l1", "e1:stake_debit", "e1", "stake_debit", 8.0, -8.0, 100L),
            ManualLedgerEntryRecord("l2", "e1:settlement_return", "e1", "settlement_return", 16.0, 16.0, 200L),
            ManualLedgerEntryRecord("l3", "e2:stake_debit", "e2", "stake_debit", 8.0, -8.0, 110L)
        )
        val learner = listOf(ManualLearnerObservationRecord(
            observationId = "o1", executionId = "e1", decisionKey = "d1", predictionId = "p1",
            eventId = "event", marketId = "1x2", selectionId = "home",
            conservativeProbability = 0.55, outcome = true, netProfit = 8.0,
            closedAtMs = 200L, resultSourceId = "official-result"
        ))
        val metrics = ManualExecutionAnalyticsCalculator.calculate(listOf(accepted, open), listOf(skipped), ledger, learner)
        assertEquals(2, metrics.accepted)
        assertEquals(1, metrics.settled)
        assertEquals(1, metrics.open)
        assertEquals(1, metrics.disposed)
        assertEquals(2.0 / 3.0, metrics.conversionRate!!, 1e-12)
        assertEquals(8.0, metrics.netProfit, 1e-12)
        assertEquals(1.0, metrics.roi!!, 1e-12)
        assertEquals(0.2025, metrics.brierScore!!, 1e-12)
        assertEquals(true, metrics.reconciled)
    }

    @Test fun manualAnalyticsDetectsLedgerMismatch() {
        val metrics = ManualExecutionAnalyticsCalculator.calculate(emptyList(), emptyList(), listOf(
            ManualLedgerEntryRecord("l1", "duplicate", "e1", "stake_debit", 5.0, -5.0, 100L),
            ManualLedgerEntryRecord("l2", "duplicate", "e1", "stake_debit", 5.0, -5.0, 101L)
        ), emptyList())
        assertEquals(false, metrics.reconciled)
    }

    @Test fun bankrollRiskUsesFractionalKellyAndHardExposureCaps() {
        assertEquals(20.0, BankrollRiskPolicy.recommendedStake(
            balance = 1_000.0, openStake = 0.0, eventOpenStake = 0.0,
            probability = 0.60, odds = 2.0
        ), 1e-9)
        assertEquals(5.0, BankrollRiskPolicy.recommendedStake(
            balance = 955.0, openStake = 45.0, eventOpenStake = 45.0,
            probability = 0.60, odds = 2.0
        ), 1e-9)
        assertEquals(0.0, BankrollRiskPolicy.recommendedStake(
            balance = 1_000.0, openStake = 0.0, eventOpenStake = 0.0,
            probability = 0.40, odds = 2.0
        ), 1e-9)
    }

    @Test fun bankrollRiskUsesActualAcceptedPriceForKellySizing() {
        val referenceStake = BankrollRiskPolicy.recommendedStake(
            balance = 1_000.0, openStake = 0.0, eventOpenStake = 0.0,
            probability = 0.60, odds = 2.0
        )
        val acceptedPriceStake = BankrollRiskPolicy.recommendedStake(
            balance = 1_000.0, openStake = 0.0, eventOpenStake = 0.0,
            probability = 0.60, odds = 1.71
        )
        assertEquals(20.0, referenceStake, 1e-9)
        assertEquals(9.154929577464777, acceptedPriceStake, 1e-9)
        assert(acceptedPriceStake < referenceStake)
    }

    @Test fun bankrollRiskRejectsEdgeBelowTwoPercentFloor() {
        assertEquals(0.0, BankrollRiskPolicy.recommendedStake(
            balance = 1_000.0, openStake = 0.0, eventOpenStake = 0.0,
            probability = 0.505, odds = 2.0
        ), 1e-12)
    }

    @Test fun bankrollRiskNeverExceedsAvailableBalanceOrPortfolioCapacity() {
        assertEquals(0.0, BankrollRiskPolicy.recommendedStake(
            balance = 0.0, openStake = 200.0, eventOpenStake = 0.0,
            probability = 0.70, odds = 2.0
        ), 1e-12)
        assertEquals(0.0, BankrollRiskPolicy.recommendedStake(
            balance = 100.0, openStake = 200.0, eventOpenStake = 0.0,
            probability = 0.70, odds = 2.0
        ), 1e-12)
    }

    @Test fun bankrollRiskAppliesSportMarketBookmakerAndRiskGroupCaps() {
        assertEquals(2.0, BankrollRiskPolicy.recommendedStake(
            balance = 1_000.0, openStake = 0.0, eventOpenStake = 0.0,
            probability = 0.60, odds = 2.0, sportOpenStake = 98.0
        ), 1e-9)
        assertEquals(1.0, BankrollRiskPolicy.recommendedStake(
            balance = 1_000.0, openStake = 0.0, eventOpenStake = 0.0,
            probability = 0.60, odds = 2.0, riskGroupOpenStake = 49.0
        ), 1e-9)
        assertEquals(1.0, BankrollRiskPolicy.recommendedStake(
            balance = 1_000.0, openStake = 0.0, eventOpenStake = 0.0,
            probability = 0.60, odds = 2.0, marketOpenStake = 79.0
        ), 1e-9)
        assertEquals(1.0, BankrollRiskPolicy.recommendedStake(
            balance = 1_000.0, openStake = 0.0, eventOpenStake = 0.0,
            probability = 0.60, odds = 2.0, bookmakerOpenStake = 149.0
        ), 1e-9)
    }

    @Test fun bankrollRiskStopsOnDailyWeeklyLossAndConsecutiveLossLimits() {
        assertEquals(1.0, BankrollRiskPolicy.recommendedStake(
            balance = 1_000.0, openStake = 0.0, eventOpenStake = 0.0,
            probability = 0.60, odds = 2.0, dailyRealizedLoss = 29.0
        ), 1e-9)
        assertEquals(0.0, BankrollRiskPolicy.recommendedStake(
            balance = 1_000.0, openStake = 0.0, eventOpenStake = 0.0,
            probability = 0.60, odds = 2.0, dailyRealizedLoss = 30.0
        ), 1e-9)
        assertEquals(0.0, BankrollRiskPolicy.recommendedStake(
            balance = 1_000.0, openStake = 0.0, eventOpenStake = 0.0,
            probability = 0.60, odds = 2.0, consecutiveLosses = 4
        ), 1e-9)
    }

    @Test fun manualAnalyticsIncludesExternalBankrollAdjustments() {
        val adjustment = ManualLedgerEntryRecord(
            "adj1", "bankroll:adj1", "__bankroll__", "bankroll_adjustment", 50.0, 50.0, 100L
        )
        val metrics = ManualExecutionAnalyticsCalculator.calculate(
            emptyList(), emptyList(), listOf(adjustment), emptyList()
        )
        assertEquals(true, metrics.reconciled)
    }

    @Test fun settlementReturnsAreCorrect() {
        assertEquals(20.5, ManualExecutionPolicy.grossReturn("won", 10.0, 2.05)!!, 1e-12)
        assertEquals(0.0, ManualExecutionPolicy.grossReturn("lost", 10.0, 2.05)!!, 1e-12)
        assertEquals(10.0, ManualExecutionPolicy.grossReturn("void", 10.0, 2.05)!!, 1e-12)
        assertEquals(19.45, ManualExecutionPolicy.grossReturn("won", 10.0, 2.05, 0.1)!!, 1e-12)
    }
}
