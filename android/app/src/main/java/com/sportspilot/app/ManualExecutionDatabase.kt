package com.sportspilot.app

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "manual_executions", indices = [Index(value = ["decisionKey"], unique = true), Index(value = ["createdAtMs"]), Index(value = ["status"])])
data class ManualExecutionRecord(
    @PrimaryKey val executionId: String,
    val decisionKey: String,
    @ColumnInfo(defaultValue = "''") val predictionId: String,
    val bookmakerId: String,
    val eventId: String,
    val marketId: String,
    val selectionId: String,
    val referenceOdds: Double,
    val minimumAcceptableOdds: Double,
    val acceptedOdds: Double,
    val proposedStake: Double,
    val acceptedStake: Double,
    val conservativeProbability: Double,
    val commissionRate: Double,
    val minimumNetEv: Double,
    val netEvAtAcceptedPrice: Double,
    val slippageFraction: Double,
    val status: String,
    val createdAtMs: Long,
    val settledAtMs: Long? = null,
    val outcome: String? = null,
    val grossReturn: Double? = null,
    val netProfit: Double? = null,
    val resultSourceId: String? = null
)

@Entity(tableName = "manual_execution_events", indices = [Index(value = ["executionId", "createdAtMs"])])
data class ManualExecutionEventRecord(
    @PrimaryKey val eventId: String,
    val executionId: String,
    val eventType: String,
    val details: String,
    val createdAtMs: Long
)

@Entity(tableName = "manual_opportunity_dispositions", indices = [Index(value = ["decisionKey"], unique = true), Index(value = ["createdAtMs"])])
data class ManualOpportunityDispositionRecord(
    @PrimaryKey val dispositionId: String,
    val decisionKey: String,
    val bookmakerId: String,
    val eventId: String,
    val marketId: String,
    val selectionId: String,
    val referenceOdds: Double,
    val observedOdds: Double?,
    val proposedStake: Double,
    val reasonCode: String,
    val createdAtMs: Long
)

@Entity(tableName = "manual_ledger_entries", indices = [Index(value = ["idempotencyKey"], unique = true), Index(value = ["executionId", "createdAtMs"])])
data class ManualLedgerEntryRecord(
    @PrimaryKey val entryId: String,
    val idempotencyKey: String,
    val executionId: String,
    val kind: String,
    val amount: Double,
    val signedDelta: Double,
    val createdAtMs: Long
)

@Entity(tableName = "manual_learner_observations", indices = [Index(value = ["executionId"], unique = true), Index(value = ["closedAtMs"])])
data class ManualLearnerObservationRecord(
    @PrimaryKey val observationId: String,
    val executionId: String,
    val decisionKey: String,
    val predictionId: String,
    val eventId: String,
    val marketId: String,
    val selectionId: String,
    val conservativeProbability: Double,
    val outcome: Boolean,
    val netProfit: Double,
    val closedAtMs: Long,
    val resultSourceId: String
)

@Entity(tableName = "bankroll_accounts")
data class BankrollAccountRecord(
    @PrimaryKey val accountId: String,
    val openingBalance: Double,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Dao
interface ManualExecutionDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertExecution(record: ManualExecutionRecord)
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertEvent(record: ManualExecutionEventRecord)
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLedgerEntry(record: ManualLedgerEntryRecord)
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertDisposition(record: ManualOpportunityDispositionRecord)
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLearnerObservation(record: ManualLearnerObservationRecord)
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertBankrollAccount(record: BankrollAccountRecord)

    @Query("SELECT * FROM bankroll_accounts WHERE accountId = 'bwin' LIMIT 1")
    suspend fun bankrollAccount(): BankrollAccountRecord?
    @Query("SELECT COALESCE(SUM(signedDelta), 0.0) FROM manual_ledger_entries")
    suspend fun ledgerDelta(): Double
    @Query("SELECT COALESCE(SUM(acceptedStake), 0.0) FROM manual_executions WHERE status = 'accepted'")
    suspend fun openStakeTotal(): Double
    @Query("SELECT COALESCE(SUM(acceptedStake), 0.0) FROM manual_executions WHERE status = 'accepted' AND eventId = :eventId")
    suspend fun openStakeForEvent(eventId: String): Double
    @Query("SELECT * FROM manual_executions WHERE executionId = :executionId LIMIT 1")
    suspend fun execution(executionId: String): ManualExecutionRecord?
    @Query("SELECT * FROM manual_executions WHERE decisionKey = :decisionKey LIMIT 1")
    suspend fun executionForDecision(decisionKey: String): ManualExecutionRecord?
    @Query("SELECT * FROM manual_opportunity_dispositions WHERE decisionKey = :decisionKey LIMIT 1")
    suspend fun dispositionForDecision(decisionKey: String): ManualOpportunityDispositionRecord?
    @Query("SELECT * FROM manual_executions WHERE status = 'accepted' ORDER BY createdAtMs ASC")
    suspend fun openAccepted(): List<ManualExecutionRecord>
    @Query("SELECT * FROM manual_executions ORDER BY createdAtMs DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<ManualExecutionRecord>
    @Query("SELECT * FROM manual_executions ORDER BY createdAtMs ASC")
    suspend fun allExecutions(): List<ManualExecutionRecord>
    @Query("SELECT * FROM manual_execution_events WHERE executionId = :executionId ORDER BY createdAtMs ASC")
    suspend fun events(executionId: String): List<ManualExecutionEventRecord>
    @Query("SELECT * FROM manual_opportunity_dispositions ORDER BY createdAtMs DESC")
    suspend fun allDispositions(): List<ManualOpportunityDispositionRecord>
    @Query("SELECT * FROM manual_ledger_entries ORDER BY createdAtMs ASC, entryId ASC")
    suspend fun allLedgerEntries(): List<ManualLedgerEntryRecord>
    @Query("SELECT * FROM manual_learner_observations ORDER BY closedAtMs ASC")
    suspend fun learnerObservations(): List<ManualLearnerObservationRecord>
    @Query("SELECT COUNT(*) FROM manual_executions")
    suspend fun acceptedCount(): Int
    @Query("UPDATE manual_executions SET status = :status, settledAtMs = :settledAtMs, outcome = :outcome, grossReturn = :grossReturn, netProfit = :netProfit, resultSourceId = :resultSourceId WHERE executionId = :executionId AND status = 'accepted' AND settledAtMs IS NULL")
    suspend fun markSettled(
        executionId: String, status: String, settledAtMs: Long, outcome: String,
        grossReturn: Double, netProfit: Double, resultSourceId: String
    ): Int

    @Transaction
    suspend fun initializeBankroll(record: BankrollAccountRecord): Boolean {
        if (bankrollAccount() != null) return false
        require(record.accountId == "bwin" && record.openingBalance.isFinite() && record.openingBalance > 0.0)
        insertBankrollAccount(record)
        return true
    }

    @Transaction
    suspend fun recordBankrollAdjustmentAtomically(entry: ManualLedgerEntryRecord, event: ManualExecutionEventRecord): Boolean {
        val account = bankrollAccount() ?: return false
        if (entry.kind != "bankroll_adjustment" || entry.executionId != "__bankroll__" ||
            entry.idempotencyKey.isBlank() || !entry.signedDelta.isFinite() ||
            entry.amount != kotlin.math.abs(entry.signedDelta) || entry.signedDelta == 0.0 ||
            account.openingBalance + ledgerDelta() + entry.signedDelta < -1e-8
        ) return false
        insertLedgerEntry(entry)
        insertEvent(event)
        return true
    }

    @Transaction
    suspend fun insertAcceptedAtomically(
        record: ManualExecutionRecord, event: ManualExecutionEventRecord, ledger: ManualLedgerEntryRecord
    ) {
        if (dispositionForDecision(record.decisionKey) != null) error("decision already disposed")
        val account = bankrollAccount() ?: error("bankroll_not_initialized")
        val currentBalance = account.openingBalance + ledgerDelta()
        val openTotal = openStakeTotal()
        val eventOpen = openStakeForEvent(record.eventId)
        val equity = currentBalance + openTotal
        if (!equity.isFinite() || equity <= 0.0 || record.acceptedStake > currentBalance + 1e-8 ||
            record.acceptedStake > record.proposedStake + 1e-8 ||
            record.acceptedStake > equity * 0.02 + 1e-8 ||
            openTotal + record.acceptedStake > equity * 0.20 + 1e-8 ||
            eventOpen + record.acceptedStake > equity * 0.05 + 1e-8
        ) error("bankroll_risk_limit_or_insufficient_available_balance")
        insertExecution(record)
        insertEvent(event)
        insertLedgerEntry(ledger)
    }

    @Transaction
    suspend fun recordDispositionAtomically(record: ManualOpportunityDispositionRecord, event: ManualExecutionEventRecord): Boolean {
        if (executionForDecision(record.decisionKey) != null || dispositionForDecision(record.decisionKey) != null) return false
        insertDisposition(record)
        insertEvent(event)
        return true
    }

    @Transaction
    suspend fun settleAtomically(
        event: ManualExecutionEventRecord, ledger: ManualLedgerEntryRecord,
        observation: ManualLearnerObservationRecord?, settledAtMs: Long,
        outcome: String, grossReturn: Double, netProfit: Double, resultSourceId: String
    ): Boolean {
        val current = execution(event.executionId) ?: return false
        if (current.status != "accepted" || current.settledAtMs != null ||
            ledger.executionId != current.executionId || ledger.kind != "settlement_return" ||
            ledger.signedDelta != grossReturn || ledger.amount != grossReturn ||
            (observation != null && observation.executionId != current.executionId)
        ) return false
        if (markSettled(current.executionId, "settled_$outcome", settledAtMs, outcome,
                grossReturn, netProfit, resultSourceId) != 1) return false
        insertEvent(event)
        insertLedgerEntry(ledger)
        if (observation != null) insertLearnerObservation(observation)
        return true
    }
}

@Database(
    entities = [
        ManualExecutionRecord::class, ManualExecutionEventRecord::class,
        ManualOpportunityDispositionRecord::class, ManualLedgerEntryRecord::class,
        ManualLearnerObservationRecord::class, BankrollAccountRecord::class
    ],
    version = 3,
    exportSchema = true
)
abstract class ManualExecutionDatabase : RoomDatabase() {
    abstract fun dao(): ManualExecutionDao
    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE manual_executions ADD COLUMN predictionId TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE TABLE IF NOT EXISTS manual_opportunity_dispositions (dispositionId TEXT NOT NULL PRIMARY KEY, decisionKey TEXT NOT NULL, bookmakerId TEXT NOT NULL, eventId TEXT NOT NULL, marketId TEXT NOT NULL, selectionId TEXT NOT NULL, referenceOdds REAL NOT NULL, observedOdds REAL, proposedStake REAL NOT NULL, reasonCode TEXT NOT NULL, createdAtMs INTEGER NOT NULL)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_manual_opportunity_dispositions_decisionKey ON manual_opportunity_dispositions(decisionKey)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_manual_opportunity_dispositions_createdAtMs ON manual_opportunity_dispositions(createdAtMs)")
                db.execSQL("CREATE TABLE IF NOT EXISTS manual_ledger_entries (entryId TEXT NOT NULL PRIMARY KEY, idempotencyKey TEXT NOT NULL, executionId TEXT NOT NULL, kind TEXT NOT NULL, amount REAL NOT NULL, signedDelta REAL NOT NULL, createdAtMs INTEGER NOT NULL)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_manual_ledger_entries_idempotencyKey ON manual_ledger_entries(idempotencyKey)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_manual_ledger_entries_executionId_createdAtMs ON manual_ledger_entries(executionId, createdAtMs)")
                db.execSQL("CREATE TABLE IF NOT EXISTS manual_learner_observations (observationId TEXT NOT NULL PRIMARY KEY, executionId TEXT NOT NULL, decisionKey TEXT NOT NULL, predictionId TEXT NOT NULL, eventId TEXT NOT NULL, marketId TEXT NOT NULL, selectionId TEXT NOT NULL, conservativeProbability REAL NOT NULL, outcome INTEGER NOT NULL, netProfit REAL NOT NULL, closedAtMs INTEGER NOT NULL, resultSourceId TEXT NOT NULL)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_manual_learner_observations_executionId ON manual_learner_observations(executionId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_manual_learner_observations_closedAtMs ON manual_learner_observations(closedAtMs)")
            }
        }
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS bankroll_accounts (accountId TEXT NOT NULL PRIMARY KEY, openingBalance REAL NOT NULL, createdAtMs INTEGER NOT NULL, updatedAtMs INTEGER NOT NULL)")
            }
        }
        @Volatile private var instance: ManualExecutionDatabase? = null
        fun get(context: android.content.Context): ManualExecutionDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext, ManualExecutionDatabase::class.java, "sportspilot_manual_execution.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3).build().also { instance = it }
            }
    }
}
