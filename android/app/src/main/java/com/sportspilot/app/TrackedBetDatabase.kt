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

@Entity(tableName = "tracked_bets", indices = [Index("createdAtMs"), Index("status")])
data class TrackedBetRecord(
    @PrimaryKey val betId: String,
    val bookmaker: String,
    val stake: Double,
    val acceptedCombinedOdds: Double,
    val status: String,
    val createdAtMs: Long,
    val settledAtMs: Long? = null,
    val grossReturn: Double? = null,
    val netProfit: Double? = null,
    val resultSourceId: String? = null
)

@Entity(tableName = "tracked_bet_legs", indices = [Index("betId"), Index("fixtureId"), Index("status")])
data class TrackedBetLegRecord(
    @PrimaryKey val legId: String,
    val betId: String,
    val fixtureId: String,
    val homeTeam: String,
    val awayTeam: String,
    val market: String,
    val selection: String,
    val acceptedOdds: Double,
    val modelProbability: Double?,
    val status: String = "open",
    val outcome: String? = null
)

@Entity(tableName = "tracked_bet_learner_observations", indices = [Index("betId"), Index("closedAtMs")])
data class TrackedBetLearnerObservation(
    @PrimaryKey val observationId: String,
    val betId: String,
    val legId: String,
    val fixtureId: String,
    val market: String,
    val selection: String,
    val modelProbability: Double?,
    val outcome: String,
    val closedAtMs: Long,
    val resultSourceId: String,
    val netBetProfit: Double
)

@Dao
interface TrackedBetDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertBet(bet: TrackedBetRecord)
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertLegs(legs: List<TrackedBetLegRecord>)
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertObservations(rows: List<TrackedBetLearnerObservation>)
    @Query("SELECT * FROM tracked_bets ORDER BY createdAtMs DESC") suspend fun allBets(): List<TrackedBetRecord>
    @Query("SELECT * FROM tracked_bet_legs WHERE betId = :betId ORDER BY legId") suspend fun legs(betId: String): List<TrackedBetLegRecord>
    @Query("SELECT * FROM tracked_bet_legs WHERE fixtureId = :fixtureId AND status = 'open'") suspend fun openLegsForFixture(fixtureId: String): List<TrackedBetLegRecord>
    @Query("SELECT * FROM tracked_bet_learner_observations ORDER BY closedAtMs") suspend fun learnerRows(): List<TrackedBetLearnerObservation>
    @Query("UPDATE tracked_bet_legs SET status = :status, outcome = :outcome WHERE legId = :legId AND status = 'open'") suspend fun markLeg(legId: String, status: String, outcome: String): Int
    @Query("UPDATE tracked_bets SET status = :status, settledAtMs = :at, grossReturn = :gross, netProfit = :profit, resultSourceId = :source WHERE betId = :betId AND status = 'open'") suspend fun settleBet(betId: String, status: String, at: Long, gross: Double, profit: Double, source: String): Int

    @Transaction
    suspend fun createBet(bet: TrackedBetRecord, legs: List<TrackedBetLegRecord>) {
        require(bet.betId.isNotBlank() && bet.bookmaker.isNotBlank() && bet.stake.isFinite() && bet.stake > 0.0)
        require(bet.acceptedCombinedOdds.isFinite() && bet.acceptedCombinedOdds > 1.0)
        require(legs.isNotEmpty() && legs.size <= 20 && legs.map { it.legId }.distinct().size == legs.size)
        require(legs.all { it.betId == bet.betId && it.fixtureId.isNotBlank() && it.acceptedOdds.isFinite() && it.acceptedOdds > 1.0 })
        val product = legs.fold(1.0) { acc, leg -> acc * leg.acceptedOdds }
        require(product.isFinite() && kotlin.math.abs(product - bet.acceptedCombinedOdds) / product <= 0.05)
        insertBet(bet)
        insertLegs(legs)
    }

    @Query("SELECT * FROM tracked_bet_legs WHERE betId = :betId ORDER BY legId")
    suspend fun allLegsForBet(betId: String): List<TrackedBetLegRecord>

    @Transaction
    suspend fun settleBetWithResults(
        betId: String,
        outcomes: List<String>,
        actualGrossReturn: Double,
        at: Long,
        source: String
    ): Boolean {
        require(outcomes.isNotEmpty() && outcomes.all { it in setOf("won", "lost", "void", "push") })
        require(actualGrossReturn.isFinite() && actualGrossReturn >= 0.0 && at > 0L && source.isNotBlank())
        val bet = allBets().singleOrNull { it.betId == betId } ?: return false
        if (bet.status != "open") return false
        val currentLegs = allLegsForBet(betId)
        if (currentLegs.isEmpty() || currentLegs.size != outcomes.size || currentLegs.any { it.status != "open" }) return false
        currentLegs.zip(outcomes).forEach { (leg, outcome) ->
            if (markLeg(leg.legId, outcome, outcome) != 1) return false
        }
        val finalStatus = when {
            actualGrossReturn > bet.stake -> "won"
            actualGrossReturn == bet.stake -> "void"
            else -> "lost"
        }
        return settleBet(
            betId, finalStatus, at, actualGrossReturn,
            actualGrossReturn - bet.stake, source.trim()
        ) == 1
    }

    @Transaction
    suspend fun settleSingle(bet: TrackedBetRecord, leg: TrackedBetLegRecord, observation: TrackedBetLearnerObservation?) {
        require(leg.betId == bet.betId && bet.status == "open" && leg.status in setOf("won", "lost", "void", "push"))
        require(bet.resultSourceId?.isNotBlank() == true && bet.settledAtMs != null && bet.grossReturn != null && bet.netProfit != null)
        require(markLeg(leg.legId, leg.status, leg.outcome ?: leg.status) == 1)
        if (observation != null) {
            require(observation.betId == bet.betId && observation.legId == leg.legId && observation.resultSourceId == bet.resultSourceId)
            insertObservations(listOf(observation))
        }
        require(settleBet(bet.betId, bet.status, bet.settledAtMs!!, bet.grossReturn!!, bet.netProfit!!, bet.resultSourceId!!) == 1)
    }
}

@Database(entities = [TrackedBetRecord::class, TrackedBetLegRecord::class, TrackedBetLearnerObservation::class], version = 1, exportSchema = true)
abstract class TrackedBetDatabase : RoomDatabase() {
    abstract fun dao(): TrackedBetDao
    companion object {
        @Volatile private var instance: TrackedBetDatabase? = null
        fun get(context: android.content.Context): TrackedBetDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, TrackedBetDatabase::class.java, "sportspilot_tracked_bets.db").build().also { instance = it }
        }
    }
}
