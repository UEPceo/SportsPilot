package com.sportspilot.app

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

@Entity(tableName = "manual_executions", indices = [Index(value = ["decisionKey"], unique = true), Index(value = ["createdAtMs"])])
data class ManualExecutionRecord(
    @PrimaryKey val executionId: String,
    val decisionKey: String,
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

@Dao
interface ManualExecutionDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertExecution(record: ManualExecutionRecord)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertEvent(record: ManualExecutionEventRecord)

    @Query("SELECT * FROM manual_executions WHERE executionId = :executionId LIMIT 1")
    suspend fun execution(executionId: String): ManualExecutionRecord?

    @Query("SELECT * FROM manual_executions WHERE decisionKey = :decisionKey LIMIT 1")
    suspend fun executionForDecision(decisionKey: String): ManualExecutionRecord?

    @Query("SELECT * FROM manual_executions ORDER BY createdAtMs DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<ManualExecutionRecord>

    @Query("UPDATE manual_executions SET status = :status, settledAtMs = :settledAtMs, outcome = :outcome, grossReturn = :grossReturn, netProfit = :netProfit, resultSourceId = :resultSourceId WHERE executionId = :executionId AND status = 'accepted' AND settledAtMs IS NULL")
    suspend fun markSettled(
        executionId: String, status: String, settledAtMs: Long, outcome: String,
        grossReturn: Double, netProfit: Double, resultSourceId: String
    ): Int

    @Transaction
    suspend fun insertAcceptedAtomically(record: ManualExecutionRecord, event: ManualExecutionEventRecord) {
        insertExecution(record)
        insertEvent(event)
    }

    @Transaction
    suspend fun settleAtomically(
        event: ManualExecutionEventRecord, settledAtMs: Long,
        outcome: String, grossReturn: Double, netProfit: Double, resultSourceId: String
    ): Boolean {
        val current = execution(event.executionId) ?: return false
        if (current.status != "accepted" || current.settledAtMs != null) return false
        if (markSettled(event.executionId, "settled_$outcome", settledAtMs, outcome,
                grossReturn, netProfit, resultSourceId) != 1) return false
        insertEvent(event)
        return true
    }
}

@Database(
    entities = [ManualExecutionRecord::class, ManualExecutionEventRecord::class],
    version = 1,
    exportSchema = true
)
abstract class ManualExecutionDatabase : RoomDatabase() {
    abstract fun dao(): ManualExecutionDao

    companion object {
        @Volatile private var instance: ManualExecutionDatabase? = null
        fun get(context: android.content.Context): ManualExecutionDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext, ManualExecutionDatabase::class.java, "sportspilot_manual_execution.db"
                ).build().also { instance = it }
            }
    }
}
