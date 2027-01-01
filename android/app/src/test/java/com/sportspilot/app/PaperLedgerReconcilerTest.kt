package com.sportspilot.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PaperLedgerReconcilerTest {
    private val account = PaperRuntimeAccountRecord(
        initialBankroll = 100.0, bankrollBalance = 90.0, totalExposure = 10.0, updatedAtMs = 10
    )
    private val decision = PaperDecisionRecord(
        idempotencyKey = "d1", predictionId = "p1", quoteKey = "q1",
        eventId = "e1", sportId = "s1", marketId = "m1", selectionId = "x1",
        bookmakerId = "b1", riskGroupId = "r1", fairProbability = 0.6,
        modelProbability = 0.62, marketEdge = 0.02, executableOdds = 2.0,
        netEv = 0.1, stake = 10.0, quoteAgeMs = 100, quoteToPreflightLatencyMs = 20,
        status = "open", createdAtMs = 5
    )
    private val stakeEntry = PaperLedgerEntryRecord(
        entryId = "l1", idempotencyKey = "d1:stake", betId = "d1",
        kind = "stake_debit", amount = 10.0, balanceAfter = 90.0, createdAtMs = 5
    )
    private val exposures = listOf(
        PaperExposureRecord("event", "e1", 10.0, 5),
        PaperExposureRecord("sport", "s1", 10.0, 5),
        PaperExposureRecord("market", "m1", 10.0, 5),
        PaperExposureRecord("bookmaker", "b1", 10.0, 5),
        PaperExposureRecord("risk_group", "r1", 10.0, 5)
    )

    @Test fun acceptsConsistentOpenDecision() {
        val report = PaperLedgerReconciler.evaluate(account, listOf(stakeEntry), listOf(decision), emptyList(), exposures, 20)
        assertTrue(report.consistent)
    }

    @Test fun detectsBalanceAndExposureDrift() {
        val bad = account.copy(bankrollBalance = 91.0, totalExposure = 9.0)
        val report = PaperLedgerReconciler.evaluate(bad, listOf(stakeEntry), listOf(decision), emptyList(), exposures, 20)
        assertFalse(report.consistent)
        assertTrue(report.issues.contains("account_balance_mismatch"))
        assertTrue(report.issues.contains("total_exposure_mismatch"))
    }

    @Test fun acceptsMultipleStakeEntriesWithSameMillisecondTimestamp() {
        val secondDecision = decision.copy(
            idempotencyKey = "d2", predictionId = "p2", eventId = "e2",
            stake = 10.0, createdAtMs = 5
        )
        val secondEntry = stakeEntry.copy(
            entryId = "l2", idempotencyKey = "d2:stake", betId = "d2",
            amount = 10.0, balanceAfter = 80.0, createdAtMs = 5
        )
        val aggregateExposures = listOf(
            PaperExposureRecord("event", "e1", 10.0, 5),
            PaperExposureRecord("event", "e2", 10.0, 5),
            PaperExposureRecord("sport", "s1", 20.0, 5),
            PaperExposureRecord("market", "m1", 20.0, 5),
            PaperExposureRecord("bookmaker", "b1", 20.0, 5),
            PaperExposureRecord("risk_group", "r1", 20.0, 5)
        )
        val multiAccount = account.copy(bankrollBalance = 80.0, totalExposure = 20.0)
        val report = PaperLedgerReconciler.evaluate(
            multiAccount, listOf(stakeEntry, secondEntry), listOf(decision, secondDecision),
            emptyList(), aggregateExposures, 20
        )
        assertTrue(report.consistent)
    }

    @Test fun detectsMissingStakeLedgerEntry() {
        val report = PaperLedgerReconciler.evaluate(account, emptyList(), listOf(decision), emptyList(), exposures, 20)
        assertFalse(report.consistent)
        assertTrue(report.issues.any { it.startsWith("decision_stake_ledger_mismatch") })
    }
}
