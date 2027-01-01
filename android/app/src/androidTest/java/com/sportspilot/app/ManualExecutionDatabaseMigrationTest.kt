package com.sportspilot.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ManualExecutionDatabaseMigrationTest {
    @Test
    fun migratesV1ToV6AndPreservesLegacyExecution() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "manual-migration-${UUID.randomUUID()}.db"
        val file = context.getDatabasePath(name)
        file.parentFile?.mkdirs()
        val raw = SQLiteDatabase.openOrCreateDatabase(file, null)
        createV1Schema(raw)
        raw.execSQL(
            """INSERT INTO manual_executions (
                executionId, decisionKey, bookmakerId, eventId, marketId, selectionId,
                referenceOdds, minimumAcceptableOdds, acceptedOdds, proposedStake, acceptedStake,
                conservativeProbability, commissionRate, minimumNetEv, netEvAtAcceptedPrice,
                slippageFraction, status, createdAtMs
            ) VALUES ('legacy-e1','legacy-d1','bwin','event-1','1x2','home',
                2.0,1.9,2.0,10.0,8.0,0.55,0.0,0.02,0.10,0.0,'accepted',1000)"""
        )
        raw.version = 1
        raw.close()

        val migrated = Room.databaseBuilder(context, ManualExecutionDatabase::class.java, name)
            .addMigrations(ManualExecutionDatabase.MIGRATION_1_2, ManualExecutionDatabase.MIGRATION_2_3, ManualExecutionDatabase.MIGRATION_3_4, ManualExecutionDatabase.MIGRATION_4_5, ManualExecutionDatabase.MIGRATION_5_6)
            .build()
        try {
            val row = migrated.dao().execution("legacy-e1")
            assertNotNull(row)
            assertEquals("legacy_unknown", row?.sportId)
            assertEquals("legacy_unknown", row?.riskGroupId)
            assertEquals("", row?.executionQuoteKey)
            assertEquals(0L, row?.quoteObservedAtMs)
            assertEquals(true, migrated.dao().executionCurrentQuote("missing") == null)
        } finally {
            migrated.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun concurrentReservationsCannotExceedRiskGroupLimit() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, ManualExecutionDatabase::class.java).build()
        try {
            val dao = db.dao()
            dao.initializeBankroll(BankrollAccountRecord("bwin", 1_000.0, 1_000L, 1_000L))
            val now = 100_000L
            suspend fun reserve(id: String, event: String): Boolean = runCatching {
                val record = ManualExecutionRecord(
                    executionId = id, decisionKey = "decision-$id", predictionId = "prediction-$id",
                    bookmakerId = "bwin", eventId = event, marketId = "1x2", selectionId = "home",
                    referenceOdds = 2.0, minimumAcceptableOdds = 1.8, acceptedOdds = 2.0,
                    proposedStake = 20.0, acceptedStake = 20.0, conservativeProbability = 0.60,
                    commissionRate = 0.0, minimumNetEv = 0.02, netEvAtAcceptedPrice = 0.20,
                    slippageFraction = 0.0, status = "accepted", createdAtMs = now,
                    sportId = "football", riskGroupId = "match-cluster-a",
                    executionQuoteKey = "quote-$id", quoteObservedAtMs = now - 1_000L,
                    quoteObservedOdds = 2.0, quoteSourceId = "bwin"
                )
                val eventRecord = ManualExecutionEventRecord("event-$id", id, "accepted", "{}", now)
                val ledger = ManualLedgerEntryRecord("ledger-$id", "$id:stake_debit", id,
                    "stake_debit", 20.0, -20.0, now)
                dao.insertAcceptedAtomically(record, eventRecord, ledger)
                true
            }.getOrDefault(false)

            listOf("one" to "event-one", "two" to "event-two", "three" to "event-three").forEach { (id, event) ->
                dao.upsertExecutionCurrentQuote(CurrentQuoteRecord(
                    quoteKey = "quote-$id", fixtureId = event, marketId = "1x2", selectionId = "home",
                    priceType = "decimal", decimalOdds = 2.0, isOpen = true, rawJson = "{}",
                    lastSeenAtMs = now - 1_000L, providerTimestampMs = null
                ))
            }

            val first = async(Dispatchers.IO) { reserve("one", "event-one") }
            val second = async(Dispatchers.IO) { reserve("two", "event-two") }
            val third = async(Dispatchers.IO) { reserve("three", "event-three") }
            assertEquals(2, listOf(first.await(), second.await(), third.await()).count { it })
            assertEquals(40.0, dao.openStakeForRiskGroup("match-cluster-a"), 1e-9)
            assertEquals(40.0, dao.openStakeTotal(), 1e-9)
        } finally {
            db.close()
        }
    }

    @Test
    fun rejectsNonFiniteAcceptedStakeWithoutWritingLedger() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, ManualExecutionDatabase::class.java).build()
        try {
            val dao = db.dao()
            dao.initializeBankroll(BankrollAccountRecord("bwin", 1_000.0, 1_000L, 1_000L))
            val now = 100_000L
            val record = ManualExecutionRecord(
                executionId = "bad-execution", decisionKey = "bad-decision", predictionId = "prediction",
                bookmakerId = "bwin", eventId = "event", marketId = "1x2", selectionId = "home",
                referenceOdds = 2.0, minimumAcceptableOdds = 1.8, acceptedOdds = 2.0,
                proposedStake = 30.0, acceptedStake = Double.NaN, conservativeProbability = 0.6,
                commissionRate = 0.0, minimumNetEv = 0.02, netEvAtAcceptedPrice = 0.2,
                slippageFraction = 0.0, status = "accepted", createdAtMs = now,
                sportId = "football", riskGroupId = "match-cluster",
                executionQuoteKey = "quote", quoteObservedAtMs = now - 1_000L,
                quoteObservedOdds = 2.0, quoteSourceId = "bwin"
            )
            val event = ManualExecutionEventRecord("event-accepted", "bad-execution", "accepted", "{}", now)
            val ledger = ManualLedgerEntryRecord(
                "ledger-bad", "bad-execution:stake_debit", "bad-execution",
                "stake_debit", Double.NaN, Double.NaN, now
            )
            val rejected = runCatching { dao.insertAcceptedAtomically(record, event, ledger) }.isFailure
            assertEquals(true, rejected)
            assertEquals(0, dao.allExecutions().size)
            assertEquals(0, dao.allLedgerEntries().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun rejectsAcceptanceWhenLatestMirroredQuoteChanged() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, ManualExecutionDatabase::class.java).build()
        try {
            val dao = db.dao()
            dao.initializeBankroll(BankrollAccountRecord("bwin", 1_000.0, 1_000L, 1_000L))
            val now = 100_000L
            dao.upsertExecutionCurrentQuote(CurrentQuoteRecord(
                quoteKey = "quote", fixtureId = "event", marketId = "1x2", selectionId = "home",
                priceType = "decimal", decimalOdds = 2.1, isOpen = true, rawJson = "{}",
                lastSeenAtMs = now - 100L, providerTimestampMs = null
            ))
            val record = ManualExecutionRecord(
                executionId = "stale-execution", decisionKey = "stale-decision", predictionId = "prediction",
                bookmakerId = "bwin", eventId = "event", marketId = "1x2", selectionId = "home",
                referenceOdds = 2.0, minimumAcceptableOdds = 1.8, acceptedOdds = 2.0,
                proposedStake = 20.0, acceptedStake = 20.0, conservativeProbability = 0.6,
                commissionRate = 0.0, minimumNetEv = 0.02, netEvAtAcceptedPrice = 0.2,
                slippageFraction = 0.0, status = "accepted", createdAtMs = now,
                sportId = "football", riskGroupId = "match-cluster",
                executionQuoteKey = "quote", quoteObservedAtMs = now - 1_000L,
                quoteObservedOdds = 2.0, quoteSourceId = "bwin"
            )
            val event = ManualExecutionEventRecord("event-accepted", "stale-execution", "accepted", "{}", now)
            val ledger = ManualLedgerEntryRecord(
                "ledger-stale", "stale-execution:stake_debit", "stale-execution",
                "stake_debit", 30.0, -30.0, now
            )
            val rejected = runCatching { dao.insertAcceptedAtomically(record, event, ledger) }.isFailure
            assertEquals(true, rejected)
            assertEquals(0, dao.allExecutions().size)
            assertEquals(0, dao.allLedgerEntries().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun rejectsSettlementReturnThatDoesNotMatchOutcome() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, ManualExecutionDatabase::class.java).build()
        try {
            val dao = db.dao()
            dao.initializeBankroll(BankrollAccountRecord("bwin", 1_000.0, 1_000L, 1_000L))
            val now = 100_000L
            val record = ManualExecutionRecord(
                executionId = "valid-execution", decisionKey = "valid-decision", predictionId = "prediction",
                bookmakerId = "bwin", eventId = "event", marketId = "1x2", selectionId = "home",
                referenceOdds = 2.0, minimumAcceptableOdds = 1.8, acceptedOdds = 2.0,
                proposedStake = 20.0, acceptedStake = 20.0, conservativeProbability = 0.6,
                commissionRate = 0.0, minimumNetEv = 0.02, netEvAtAcceptedPrice = 0.2,
                slippageFraction = 0.0, status = "accepted", createdAtMs = now,
                sportId = "football", riskGroupId = "match-cluster",
                executionQuoteKey = "quote", quoteObservedAtMs = now - 1_000L,
                quoteObservedOdds = 2.0, quoteSourceId = "bwin"
            )
            dao.upsertExecutionCurrentQuote(CurrentQuoteRecord(
                quoteKey = "quote", fixtureId = "event", marketId = "1x2", selectionId = "home",
                priceType = "decimal", decimalOdds = 2.0, isOpen = true, rawJson = "{}",
                lastSeenAtMs = now - 1_000L, providerTimestampMs = null
            ))
            val acceptedEvent = ManualExecutionEventRecord(
                "event-accepted", "valid-execution", "accepted", "{}", now
            )
            val stakeLedger = ManualLedgerEntryRecord(
                "ledger-stake", "valid-execution:stake_debit", "valid-execution",
                "stake_debit", 20.0, -20.0, now
            )
            dao.insertAcceptedAtomically(record, acceptedEvent, stakeLedger)

            val settledAt = now + 60_000L
            val settlementEvent = ManualExecutionEventRecord(
                "event-settled", "valid-execution", "settled_lost", "{}", settledAt
            )
            val incorrectReturn = ManualLedgerEntryRecord(
                "ledger-return", "valid-execution:settlement_return", "valid-execution",
                "settlement_return", 30.0, 30.0, settledAt
            )
            val accepted = dao.settleAtomically(
                settlementEvent, incorrectReturn, null, settledAt, "lost", 30.0, 0.0, "manual-result"
            )
            assertEquals(false, accepted)
            assertEquals("accepted", dao.execution("valid-execution")?.status)
            assertEquals(1, dao.allLedgerEntries().size)
        } finally {
            db.close()
        }
    }


    @Test
    fun trackedComboUsesSharedBankrollAndSettlesExactlyOnce() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, ManualExecutionDatabase::class.java).build()
        try {
            val dao = db.dao()
            dao.initializeBankroll(BankrollAccountRecord("bwin", 1_000.0, 1_000L, 1_000L))
            val betId = "combo-ledger-test"
            val bet = TrackedBetRecord(betId, "bwin", 10.0, 6.0, "open", 2_000L)
            val legs = listOf(
                TrackedBetLegRecord("combo-leg-a", betId, "fixture-a", "Home A", "Away A", "1X2", "Home", 2.0, null),
                TrackedBetLegRecord("combo-leg-b", betId, "fixture-b", "Home B", "Away B", "1X2", "Away", 3.0, null)
            )
            assertEquals(true, dao.createTrackedBetAtomically(bet, legs))
            assertEquals(-10.0, dao.ledgerDelta(), 1e-9)
            assertEquals(10.0, dao.openStakeTotal(), 1e-9)
            assertEquals(10.0, dao.openStakeForEvent("fixture-a"), 1e-9)
            assertEquals(10.0, dao.openStakeForBookmaker("bwin"), 1e-9)

            assertEquals(true, dao.settleTrackedBetAtomically(
                betId, listOf("won", "won"), 58.0, 3_000L, "bwin-settlement-123"
            ))
            assertEquals(48.0, dao.ledgerDelta(), 1e-9)
            assertEquals(0.0, dao.openStakeTotal(), 1e-9)
            assertEquals(false, dao.settleTrackedBetAtomically(
                betId, listOf("won", "won"), 58.0, 4_000L, "duplicate-settlement"
            ))
            assertEquals(48.0, dao.ledgerDelta(), 1e-9)
            assertEquals(48.0, dao.trackedBet(betId)?.netProfit ?: Double.NaN, 1e-9)
        } finally {
            db.close()
        }
    }

    @Test
    fun rejectsTrackedBetWhenBankrollIsMissingOrStakeExceedsRiskCap() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, ManualExecutionDatabase::class.java).build()
        try {
            val dao = db.dao()
            val betId = "combo-risk-test"
            val bet = TrackedBetRecord(betId, "bwin", 25.0, 2.0, "open", 2_000L)
            val leg = TrackedBetLegRecord("combo-risk-leg", betId, "fixture", "Home", "Away", "1X2", "Home", 2.0, null)
            assertEquals(false, dao.createTrackedBetAtomically(bet, listOf(leg)))
            dao.initializeBankroll(BankrollAccountRecord("bwin", 1_000.0, 1_000L, 1_000L))
            assertEquals(false, dao.createTrackedBetAtomically(bet, listOf(leg)))
            assertEquals(0.0, dao.ledgerDelta(), 1e-9)
            assertEquals(0, dao.allTrackedBets().size)
        } finally {
            db.close()
        }
    }

    private fun createV1Schema(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE manual_executions (
            executionId TEXT NOT NULL PRIMARY KEY, decisionKey TEXT NOT NULL, bookmakerId TEXT NOT NULL,
            eventId TEXT NOT NULL, marketId TEXT NOT NULL, selectionId TEXT NOT NULL,
            referenceOdds REAL NOT NULL, minimumAcceptableOdds REAL NOT NULL, acceptedOdds REAL NOT NULL,
            proposedStake REAL NOT NULL, acceptedStake REAL NOT NULL, conservativeProbability REAL NOT NULL,
            commissionRate REAL NOT NULL, minimumNetEv REAL NOT NULL, netEvAtAcceptedPrice REAL NOT NULL,
            slippageFraction REAL NOT NULL, status TEXT NOT NULL, createdAtMs INTEGER NOT NULL,
            settledAtMs INTEGER, outcome TEXT, grossReturn REAL, netProfit REAL, resultSourceId TEXT)""")
        db.execSQL("CREATE UNIQUE INDEX index_manual_executions_decisionKey ON manual_executions(decisionKey)")
        db.execSQL("CREATE INDEX index_manual_executions_createdAtMs ON manual_executions(createdAtMs)")
        db.execSQL("CREATE INDEX index_manual_executions_status ON manual_executions(status)")
        db.execSQL("""CREATE TABLE manual_execution_events (
            eventId TEXT NOT NULL PRIMARY KEY, executionId TEXT NOT NULL, eventType TEXT NOT NULL,
            details TEXT NOT NULL, createdAtMs INTEGER NOT NULL)""")
        db.execSQL("CREATE INDEX index_manual_execution_events_executionId_createdAtMs ON manual_execution_events(executionId, createdAtMs)")
    }
}
