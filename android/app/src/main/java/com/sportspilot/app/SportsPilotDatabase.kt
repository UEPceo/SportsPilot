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

@Entity(tableName = "sports")
data class SportRecord(
    @PrimaryKey val sportId: String,
    val name: String,
    val updatedAtMs: Long
)

@Entity(tableName = "fixtures", indices = [Index("sportId"), Index("lastSeenAtMs")])
data class FixtureRecord(
    @PrimaryKey val fixtureId: String,
    val sportId: String,
    val rawJson: String,
    val lastSeenAtMs: Long
)

@Entity(tableName = "markets", indices = [Index("fixtureId")])
data class MarketRecord(
    @PrimaryKey val marketId: String,
    val fixtureId: String,
    val rawJson: String,
    val lastSeenAtMs: Long
)

@Entity(tableName = "current_quotes", indices = [Index("fixtureId"), Index("selectionId"), Index("lastSeenAtMs")])
data class CurrentQuoteRecord(
    @PrimaryKey val quoteKey: String,
    val fixtureId: String,
    val marketId: String,
    val selectionId: String,
    val priceType: String,
    val decimalOdds: Double,
    val isOpen: Boolean,
    val rawJson: String,
    val lastSeenAtMs: Long,
    val providerTimestampMs: Long?,
    val sourceId: String = "bwin",
    val referenceEligible: Boolean = false
)

@Entity(tableName = "quote_snapshots", indices = [Index("fixtureId"), Index("selectionId"), Index("receivedAtMs")])
data class QuoteSnapshotRecord(
    @PrimaryKey val snapshotId: String,
    val fixtureId: String,
    val marketId: String,
    val selectionId: String,
    val priceType: String,
    val decimalOdds: Double,
    val receivedAtMs: Long,
    val providerTimestampMs: Long?,
    val rawJson: String,
    val sourceId: String = "bwin",
    val referenceEligible: Boolean = false
)

@Entity(tableName = "provider_sync_state")
data class ProviderSyncState(
    @PrimaryKey val sportId: String,
    val nextUrl: String?,
    val lastSuccessfulSyncAtMs: Long?,
    val lastAttemptAtMs: Long,
    val consecutiveFailures: Int
)

@Dao
interface SportsPilotDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSport(record: SportRecord)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFixture(record: FixtureRecord)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMarket(record: MarketRecord)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCurrentQuote(record: CurrentQuoteRecord)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSnapshotIfNew(record: QuoteSnapshotRecord): Long
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertInPlayEventState(record: InPlayEventStateRecord): Long
    @Transaction
    suspend fun insertNextInPlayState(record: InPlayEventStateRecord): Long {
        val latest = latestInPlayEventState(record.eventId)
        if (latest != null && record.observedAtMs < latest.observedAtMs) return -2L
        val duplicate = inPlayEventStateByEvidenceId(record.stateEvidenceId)
        if (duplicate != null) {
            touchInPlayEventState(record.stateEvidenceId, record.receivedAtMs)
            return -1L
        }
        val nextSequence = (latest?.eventSequence ?: 0L) + 1L
        return insertInPlayEventState(record.copy(eventSequence = nextSequence))
    }
    @Query("SELECT * FROM in_play_event_states WHERE eventId = :eventId ORDER BY eventSequence DESC LIMIT 1")
    suspend fun latestInPlayEventState(eventId: String): InPlayEventStateRecord?
    @Query("SELECT * FROM in_play_event_states WHERE eventId = :eventId AND eventSequence = :sequence LIMIT 1")
    suspend fun inPlayEventState(eventId: String, sequence: Long): InPlayEventStateRecord?
    @Query("SELECT * FROM in_play_event_states WHERE stateEvidenceId = :stateEvidenceId LIMIT 1")
    suspend fun inPlayEventStateByEvidenceId(stateEvidenceId: String): InPlayEventStateRecord?
    @Query("UPDATE in_play_event_states SET receivedAtMs = :receivedAtMs WHERE stateEvidenceId = :stateEvidenceId")
    suspend fun touchInPlayEventState(stateEvidenceId: String, receivedAtMs: Long): Int
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertInPlayPrediction(record: InPlayPredictionRecord)
    @Query("SELECT * FROM in_play_predictions WHERE positionId = :positionId AND eventSequence = :sequence LIMIT 1")
    suspend fun inPlayPrediction(positionId: String, sequence: Long): InPlayPredictionRecord?
    @Query("SELECT * FROM paper_decisions WHERE eventId = :eventId AND status = 'open' ORDER BY createdAtMs ASC")
    suspend fun openPaperPositions(eventId: String): List<PaperDecisionRecord>
    @Query("SELECT * FROM current_quotes WHERE quoteKey = :quoteKey LIMIT 1")
    suspend fun inPlayCurrentQuote(quoteKey: String): CurrentQuoteRecord?
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertInPlayDecision(record: InPlayDecisionRecord): Long
    @Transaction
    suspend fun insertInPlayPredictionIfEligible(record: InPlayPredictionRecord): Boolean {
        val position = paperDecision(record.positionId) ?: return false
        if (position.status != "open" || position.eventId != record.eventId ||
            position.sportId != record.sportId || position.marketId != record.marketId ||
            position.selectionId != record.selectionId) return false
        val model = model(record.modelId, record.modelVersion) ?: return false
        if (model.modelKind != ModelRegistryRepository.MODEL_KIND_IN_PLAY ||
            model.status != ModelRegistryRepository.STATUS_APPROVED || model.approvedAtMs == null ||
            model.approvedAtMs > record.predictedAtMs || model.sportId != record.sportId ||
            model.marketId != record.marketId || model.trainedThroughMs >= record.predictedAtMs) return false
        val state = inPlayEventState(record.eventId, record.eventSequence) ?: return false
        if (state.stateEvidenceId != record.stateEvidenceId || state.sportId != record.sportId ||
            state.observedAtMs > record.predictedAtMs || record.predictedAtMs > state.receivedAtMs + 5000L) return false
        if (record.predictionId.isBlank() || record.positionId.isBlank() || record.eventSequence <= 0L ||
            record.predictedAtMs <= 0L || !record.probability.isFinite() || record.probability !in 0.0..1.0 ||
            !record.standardError.isFinite() || record.standardError !in 0.0..1.0) return false
        insertInPlayPrediction(record)
        return true
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSyncState(record: ProviderSyncState)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRuntimeError(record: RuntimeErrorRecord)
    @Query("SELECT * FROM runtime_errors WHERE fingerprint = :fingerprint LIMIT 1")
    suspend fun runtimeError(fingerprint: String): RuntimeErrorRecord?
    @Query("SELECT COUNT(*) FROM runtime_errors WHERE resolvedAtMs IS NULL")
    suspend fun unresolvedRuntimeErrorCount(): Int
    @Query("SELECT * FROM runtime_errors WHERE resolvedAtMs IS NULL ORDER BY lastSeenAtMs DESC LIMIT :limit")
    suspend fun unresolvedRuntimeErrors(limit: Int): List<RuntimeErrorRecord>
    @Query("UPDATE runtime_errors SET resolvedAtMs = :resolvedAtMs WHERE fingerprint = :fingerprint AND resolvedAtMs IS NULL")
    suspend fun resolveRuntimeError(fingerprint: String, resolvedAtMs: Long): Int
    @Query("SELECT * FROM paper_ledger_entries ORDER BY createdAtMs ASC, entryId ASC")
    suspend fun allPaperLedgerEntries(): List<PaperLedgerEntryRecord>
    @Query("SELECT * FROM paper_decisions ORDER BY createdAtMs ASC, idempotencyKey ASC")
    suspend fun allPaperDecisions(): List<PaperDecisionRecord>
    @Query("SELECT * FROM paper_settlements ORDER BY settledAtMs ASC, idempotencyKey ASC")
    suspend fun allPaperSettlements(): List<PaperSettlementRecord>
    @Query("SELECT * FROM paper_exposure")
    suspend fun allPaperExposures(): List<PaperExposureRecord>


    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPaperAccountIfAbsent(record: PaperRuntimeAccountRecord): Long
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPaperCircuitIfAbsent(record: PaperCircuitStateRecord): Long
    @Query("SELECT * FROM paper_runtime_account WHERE runtimeId = :runtimeId LIMIT 1")
    suspend fun paperAccount(runtimeId: String): PaperRuntimeAccountRecord?
    @Query("SELECT * FROM paper_circuit_state WHERE runtimeId = :runtimeId LIMIT 1")
    suspend fun paperCircuit(runtimeId: String): PaperCircuitStateRecord?
    @Query("SELECT * FROM paper_exposure WHERE scopeType = :scopeType AND scopeId = :scopeId LIMIT 1")
    suspend fun paperExposure(scopeType: String, scopeId: String): PaperExposureRecord?
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPaperDecision(record: PaperDecisionRecord)
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPaperLedgerEntry(record: PaperLedgerEntryRecord)
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPaperSettlement(record: PaperSettlementRecord)
    @Query("SELECT * FROM paper_decisions WHERE idempotencyKey = :decisionKey LIMIT 1")
    suspend fun paperDecision(decisionKey: String): PaperDecisionRecord?
    @Query("UPDATE paper_decisions SET status = :status, settledAtMs = :settledAtMs WHERE idempotencyKey = :decisionKey AND status = 'open' AND settledAtMs IS NULL")
    suspend fun markPaperDecisionSettled(decisionKey: String, status: String, settledAtMs: Long): Int
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPaperAccount(record: PaperRuntimeAccountRecord)
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPaperCircuit(record: PaperCircuitStateRecord)
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPaperExposure(record: PaperExposureRecord)
    @Query("UPDATE paper_circuit_state SET isTripped = 1, reason = :reason, updatedAtMs = :nowMs WHERE runtimeId = :runtimeId")
    suspend fun tripPaperCircuit(runtimeId: String, reason: String, nowMs: Long): Int
    @Query("UPDATE paper_circuit_state SET isTripped = 0, reason = '', rearmedAtMs = :nowMs, updatedAtMs = :nowMs WHERE runtimeId = :runtimeId AND isTripped = 1")
    suspend fun manuallyRearmPaperCircuit(runtimeId: String, nowMs: Long): Int
    @Transaction
    suspend fun initializePaperRuntime(account: PaperRuntimeAccountRecord, circuit: PaperCircuitStateRecord) {
        insertPaperAccountIfAbsent(account)
        insertPaperCircuitIfAbsent(circuit)
    }
    @Transaction
    suspend fun settlePaperDecisionAtomically(
        decisionKey: String,
        settlement: PaperSettlementRecord,
        ledgerEntry: PaperLedgerEntryRecord
    ): Boolean {
        if (decisionKey.isBlank() || settlement.idempotencyKey != "$decisionKey:settlement" ||
            settlement.decisionKey != decisionKey || settlement.settledAtMs <= 0L ||
            !settlement.grossReturn.isFinite() || settlement.grossReturn < 0.0 ||
            ledgerEntry.idempotencyKey != settlement.idempotencyKey ||
            ledgerEntry.betId != decisionKey || ledgerEntry.kind != "settlement_return" ||
            ledgerEntry.amount != settlement.grossReturn || ledgerEntry.createdAtMs != settlement.settledAtMs
        ) return false
        val decision = paperDecision(decisionKey) ?: return false
        if (decision.status != "open" || decision.settledAtMs != null || settlement.settledAtMs <= decision.createdAtMs) return false
        val expectedReturn = PaperSettlementPolicy.expectedGrossReturn(
            settlement.outcome, decision.stake, decision.executableOdds
        ) ?: return false
        if (kotlin.math.abs(settlement.grossReturn - expectedReturn) >
            1e-8 * maxOf(1.0, kotlin.math.abs(expectedReturn))) return false
        val account = paperAccount(decision.runtimeId) ?: return false
        if (!account.bankrollBalance.isFinite() || !account.totalExposure.isFinite() ||
            account.bankrollBalance < 0.0 || account.totalExposure + 1e-8 < decision.stake) return false
        val scopes = listOf(
            "event" to decision.eventId, "sport" to decision.sportId, "market" to decision.marketId,
            "bookmaker" to decision.bookmakerId, "risk_group" to decision.riskGroupId
        )
        val currentAmounts = scopes.map { (type, id) -> paperExposure(type, id)?.amount ?: return false }
        if (currentAmounts.any { !it.isFinite() || it + 1e-8 < decision.stake }) return false
        val nextBalance = account.bankrollBalance + settlement.grossReturn
        val nextTotalExposure = account.totalExposure - decision.stake
        if (!nextBalance.isFinite() || !nextTotalExposure.isFinite() || nextTotalExposure < -1e-8) return false
        val changed = markPaperDecisionSettled(decisionKey, "settled_" + settlement.outcome, settlement.settledAtMs)
        if (changed != 1) return false
        insertPaperSettlement(settlement)
        insertPaperLedgerEntry(ledgerEntry.copy(balanceAfter = nextBalance))
        upsertPaperAccount(account.copy(
            bankrollBalance = nextBalance,
            totalExposure = maxOf(0.0, nextTotalExposure),
            updatedAtMs = settlement.settledAtMs
        ))
        scopes.forEachIndexed { index, (type, id) ->
            val nextExposure = currentAmounts[index] - decision.stake
            upsertPaperExposure(PaperExposureRecord(type, id, maxOf(0.0, nextExposure), settlement.settledAtMs))
        }
        return true
    }

    @Transaction
    suspend fun recordPaperDecisionAtomically(decision: PaperDecisionRecord, ledgerEntry: PaperLedgerEntryRecord, limits: PaperReservationLimits): Boolean {
        if (decision.idempotencyKey.isBlank() || !decision.stake.isFinite() || decision.stake <= 0.0 ||
            decision.createdAtMs <= 0L || listOf(limits.maxTotalExposure, limits.maxEventExposure,
            limits.maxSportExposure, limits.maxMarketExposure, limits.maxBookmakerExposure,
            limits.maxRiskGroupExposure).any { !it.isFinite() || it < 0.0 } ||
            limits.maxQuoteAgeMs < 0L || limits.maxRequestLatencyMs < 0L) return false
        if (!decision.fairProbability.isFinite() || decision.fairProbability !in 0.0..1.0 ||
            !decision.modelProbability.isFinite() || decision.modelProbability !in 0.0..1.0 ||
            !decision.marketEdge.isFinite() || !decision.executableOdds.isFinite() ||
            decision.executableOdds <= 1.0 || !decision.netEv.isFinite() ||
            decision.quoteAgeMs < 0L || decision.quoteToPreflightLatencyMs < 0L ||
            decision.quoteToPreflightLatencyMs > limits.maxRequestLatencyMs) return false
        val prediction = eligiblePrediction(decision.predictionId) ?: return false
        if (prediction.quoteKey != decision.quoteKey || prediction.eventId != decision.eventId ||
            prediction.sportId != decision.sportId || prediction.marketId != decision.marketId ||
            prediction.selectionId != decision.selectionId || prediction.bookmakerId != decision.bookmakerId ||
            ledgerEntry.amount != decision.stake || ledgerEntry.kind != "stake_debit" ||
            ledgerEntry.betId != decision.idempotencyKey) return false
        val currentQuote = quote(decision.quoteKey) ?: return false
        if (!currentQuote.isOpen || currentQuote.marketId != prediction.providerMarketId ||
            currentQuote.selectionId != prediction.selectionId || currentQuote.decimalOdds != decision.executableOdds ||
            currentQuote.lastSeenAtMs > decision.createdAtMs ||
            decision.createdAtMs - currentQuote.lastSeenAtMs > limits.maxQuoteAgeMs) return false
        val account = paperAccount(decision.runtimeId) ?: return false
        val circuit = paperCircuit(decision.runtimeId) ?: return false
        if (circuit.isTripped || !account.bankrollBalance.isFinite() || account.bankrollBalance < decision.stake ||
            !account.totalExposure.isFinite() || account.totalExposure < 0.0 ||
            account.totalExposure + decision.stake > limits.maxTotalExposure) return false
        if (paperExposure("event", decision.eventId)?.amount.orZero() + decision.stake > limits.maxEventExposure ||
            paperExposure("sport", decision.sportId)?.amount.orZero() + decision.stake > limits.maxSportExposure ||
            paperExposure("market", decision.marketId)?.amount.orZero() + decision.stake > limits.maxMarketExposure ||
            paperExposure("bookmaker", decision.bookmakerId)?.amount.orZero() + decision.stake > limits.maxBookmakerExposure ||
            paperExposure("risk_group", decision.riskGroupId)?.amount.orZero() + decision.stake > limits.maxRiskGroupExposure) return false
        insertPaperDecision(decision)
        insertPaperLedgerEntry(ledgerEntry.copy(balanceAfter = account.bankrollBalance - decision.stake))
        upsertPaperAccount(account.copy(bankrollBalance = account.bankrollBalance - decision.stake,
            totalExposure = account.totalExposure + decision.stake, updatedAtMs = decision.createdAtMs))
        listOf("event" to decision.eventId, "sport" to decision.sportId, "market" to decision.marketId,
            "bookmaker" to decision.bookmakerId, "risk_group" to decision.riskGroupId).forEach { (type, id) ->
            val current = paperExposure(type, id)?.amount.orZero()
            upsertPaperExposure(PaperExposureRecord(type, id, current + decision.stake, decision.createdAtMs))
        }
        return true
    }

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertModel(record: ModelRegistryRecord)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPrediction(record: PredictionRecord)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertFeatureSnapshot(record: FeatureSnapshotRecord): Long

    @Query("SELECT * FROM feature_snapshots WHERE snapshotSha256 = :snapshotSha256 LIMIT 1")
    suspend fun featureSnapshot(snapshotSha256: String): FeatureSnapshotRecord?

    @Query("SELECT * FROM model_registry WHERE modelId = :modelId AND modelVersion = :modelVersion LIMIT 1")
    suspend fun model(modelId: String, modelVersion: String): ModelRegistryRecord?

    @Query("SELECT * FROM quote_snapshots WHERE fixtureId = :fixtureId AND marketId = :marketId AND receivedAtMs >= :freshAfterMs ORDER BY receivedAtMs DESC")
    suspend fun marketSnapshots(fixtureId: String, marketId: String, freshAfterMs: Long): List<QuoteSnapshotRecord>

    @Query("SELECT * FROM fixtures WHERE sportId = :sportId ORDER BY lastSeenAtMs DESC")
    suspend fun fixturesForSport(sportId: String): List<FixtureRecord>

    @Query("SELECT * FROM fixtures WHERE fixtureId = :fixtureId LIMIT 1")
    suspend fun fixtureById(fixtureId: String): FixtureRecord?

    @Query("SELECT * FROM markets WHERE fixtureId = :fixtureId ORDER BY marketId")
    suspend fun marketsForFixture(fixtureId: String): List<MarketRecord>

    @Query("SELECT * FROM current_quotes WHERE marketId = :marketId AND isOpen = 1")
    suspend fun openQuotesForMarket(marketId: String): List<CurrentQuoteRecord>

    @Query("SELECT * FROM current_quotes WHERE quoteKey = :quoteKey LIMIT 1")
    suspend fun quote(quoteKey: String): CurrentQuoteRecord?

    @Query(
        """SELECT p.* FROM predictions p
           INNER JOIN model_registry m
             ON m.modelId = p.modelId AND m.modelVersion = p.modelVersion
           INNER JOIN feature_snapshots fs
             ON fs.snapshotSha256 = p.featureSnapshotSha256
           WHERE p.predictionId = :predictionId
             AND fs.eventId = p.eventId
             AND fs.sportId = p.sportId
             AND fs.marketId = p.marketId
             AND fs.asOfMs <= p.createdAtMs
             AND m.status = 'approved'
             AND m.approvedAtMs IS NOT NULL
             AND m.approvedAtMs <= p.createdAtMs"""
    )
    suspend fun eligiblePrediction(predictionId: String): PredictionRecord?

    @Query(
        """UPDATE model_registry SET status = 'approved', approvedAtMs = :approvedAtMs
           WHERE modelId = :modelId AND modelVersion = :modelVersion
             AND status = 'candidate' AND approvedAtMs IS NULL"""
    )
    suspend fun approveCandidate(modelId: String, modelVersion: String, approvedAtMs: Long): Int

    @Query(
        """UPDATE model_registry SET status = 'revoked', revokedAtMs = :revokedAtMs
           WHERE modelId = :modelId AND modelVersion = :modelVersion
             AND status = 'approved'"""
    )
    suspend fun revokeApproved(modelId: String, modelVersion: String, revokedAtMs: Long): Int

    @Transaction
    suspend fun insertPredictionIfApproved(record: PredictionRecord): Boolean {
        val model = model(record.modelId, record.modelVersion) ?: return false
        if (model.status != ModelRegistryRepository.STATUS_APPROVED ||
            model.approvedAtMs == null || model.approvedAtMs > record.createdAtMs ||
            model.sportId != record.sportId || model.marketId != record.marketId ||
            model.trainedThroughMs >= record.createdAtMs
        ) return false
        val quote = quote(record.quoteKey) ?: return false
        if (quote.fixtureId != record.eventId || quote.marketId != record.providerMarketId ||
            quote.selectionId != record.selectionId || !quote.isOpen
        ) return false
        val snapshot = featureSnapshot(record.featureSnapshotSha256) ?: return false
        if (snapshot.eventId != record.eventId || snapshot.sportId != record.sportId ||
            snapshot.marketId != record.marketId || snapshot.asOfMs > record.createdAtMs
        ) return false
        insertPrediction(record)
        return true
    }

    @Query("SELECT * FROM provider_sync_state WHERE sportId = :sportId LIMIT 1")
    suspend fun syncState(sportId: String): ProviderSyncState?

    @Query("SELECT * FROM current_quotes WHERE lastSeenAtMs >= :freshAfterMs ORDER BY lastSeenAtMs DESC")
    suspend fun freshQuotes(freshAfterMs: Long): List<CurrentQuoteRecord>

    @Query("SELECT COUNT(*) FROM fixtures")
    suspend fun fixtureCount(): Int

    @Query("SELECT COUNT(*) FROM current_quotes")
    suspend fun quoteCount(): Int

    @Query("SELECT COUNT(*) FROM quote_snapshots")
    suspend fun snapshotCount(): Int

    @Query("SELECT COUNT(*) FROM provider_sync_state WHERE lastSuccessfulSyncAtMs IS NOT NULL")
    suspend fun syncedSportCount(): Int

    @Transaction
    suspend fun persistPage(
        sport: SportRecord,
        fixtures: List<FixtureRecord>,
        markets: List<MarketRecord>,
        quotes: List<CurrentQuoteRecord>,
        snapshots: List<QuoteSnapshotRecord>,
        state: ProviderSyncState
    ) {
        upsertSport(sport)
        fixtures.forEach { upsertFixture(it) }
        markets.forEach { upsertMarket(it) }
        quotes.forEach { upsertCurrentQuote(it) }
        snapshots.forEach { insertSnapshotIfNew(it) }
        upsertSyncState(state)
    }
}

@Database(
    entities = [
        SportRecord::class,
        FixtureRecord::class,
        MarketRecord::class,
        CurrentQuoteRecord::class,
        QuoteSnapshotRecord::class,
        ProviderSyncState::class,
        ModelRegistryRecord::class,
        FeatureSnapshotRecord::class,
        PredictionRecord::class,
        PaperRuntimeAccountRecord::class,
        PaperCircuitStateRecord::class,
        PaperExposureRecord::class,
        PaperDecisionRecord::class,
        PaperLedgerEntryRecord::class,
        PaperSettlementRecord::class,
        RuntimeErrorRecord::class,
        InPlayEventStateRecord::class,
        InPlayPredictionRecord::class,
        InPlayDecisionRecord::class
    ],
    version = 7,
    exportSchema = true
)
abstract class SportsPilotDatabase : RoomDatabase() {
    abstract fun dao(): SportsPilotDao

    companion object {
        @Volatile private var instance: SportsPilotDatabase? = null

        fun get(context: android.content.Context): SportsPilotDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SportsPilotDatabase::class.java,
                    "sportspilot.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
                    .build()
                    .also { instance = it }
            }
    }
}
