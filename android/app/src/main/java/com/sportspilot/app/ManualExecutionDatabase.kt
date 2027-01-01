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

@Entity(tableName = "manual_executions", indices = [
    Index(value = ["decisionKey"], unique = true), Index(value = ["createdAtMs"]), Index(value = ["status"]),
    Index(value = ["sportId", "status"]), Index(value = ["marketId", "status"]),
    Index(value = ["bookmakerId", "status"]), Index(value = ["riskGroupId", "status"])
])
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
    val resultSourceId: String? = null,
    @ColumnInfo(defaultValue = "''") val sportId: String = "",
    @ColumnInfo(defaultValue = "''") val riskGroupId: String = "",
    @ColumnInfo(defaultValue = "''") val executionQuoteKey: String = "",
    @ColumnInfo(defaultValue = "0") val quoteObservedAtMs: Long = 0L,
    @ColumnInfo(defaultValue = "0.0") val quoteObservedOdds: Double = 0.0,
    @ColumnInfo(defaultValue = "''") val quoteSourceId: String = ""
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
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun importTrackedBetRow(record: TrackedBetRecord): Long
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun importTrackedLegRows(records: List<TrackedBetLegRecord>)
    @Query("SELECT * FROM tracked_bets WHERE betId = :betId LIMIT 1")
    suspend fun trackedBet(betId: String): TrackedBetRecord?
    @Transaction
    suspend fun importLegacyTrackedBet(bet: TrackedBetRecord, legs: List<TrackedBetLegRecord>): Boolean {
        if (bet.betId.isBlank() || legs.isEmpty() || legs.any { it.betId != bet.betId }) return false
        if (!bet.stake.isFinite() || bet.stake <= 0.0 || bet.createdAtMs <= 0L) return false
        if (bet.status != "open" && (
                bet.grossReturn == null || !bet.grossReturn.isFinite() || bet.grossReturn < 0.0 ||
                bet.settledAtMs == null || bet.settledAtMs <= bet.createdAtMs ||
                bet.resultSourceId.isNullOrBlank()
            )) return false
        if (trackedBet(bet.betId) != null) return false
        val bankrollWasInitialized = bankrollAccount() != null
        importTrackedBetRow(bet)
        importTrackedLegRows(legs)
        // If the user has not initialized the ledger yet, the later opening balance
        // is the current bookmaker cash balance; do not debit historical stakes again.
        if (bankrollWasInitialized) {
            insertLedgerEntry(ManualLedgerEntryRecord(
                entryId = "tracked:${bet.betId}:stake",
                idempotencyKey = "tracked:${bet.betId}:stake",
                executionId = bet.betId, kind = "tracked_bet_stake_debit",
                amount = bet.stake, signedDelta = -bet.stake, createdAtMs = bet.createdAtMs
            ))
            if (bet.status != "open") {
                val gross = requireNotNull(bet.grossReturn)
                val settledAt = requireNotNull(bet.settledAtMs)
                val source = requireNotNull(bet.resultSourceId)
                insertLedgerEntry(ManualLedgerEntryRecord(
                    entryId = "tracked:${bet.betId}:return",
                    idempotencyKey = "tracked:${bet.betId}:return",
                    executionId = bet.betId, kind = "tracked_bet_settlement_return",
                    amount = gross, signedDelta = gross, createdAtMs = settledAt
                ))
            }
        }
        return true
    }
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTrackedBet(record: TrackedBetRecord)
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTrackedLegs(records: List<TrackedBetLegRecord>)
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTrackedObservations(records: List<TrackedBetLearnerObservation>)
    @Query("SELECT * FROM tracked_bets ORDER BY createdAtMs DESC")
    suspend fun allTrackedBets(): List<TrackedBetRecord>
    @Query("SELECT * FROM tracked_bet_legs WHERE betId = :betId ORDER BY legId")
    suspend fun trackedLegs(betId: String): List<TrackedBetLegRecord>
    @Query("UPDATE tracked_bet_legs SET status = :outcome, outcome = :outcome WHERE legId = :legId AND status = 'open'")
    suspend fun markTrackedLeg(legId: String, outcome: String): Int
    @Query("UPDATE tracked_bets SET status = :status, settledAtMs = :at, grossReturn = :gross, netProfit = :profit, resultSourceId = :source WHERE betId = :betId AND status = 'open'")
    suspend fun settleTrackedBetRow(betId: String, status: String, at: Long, gross: Double, profit: Double, source: String): Int
    @Query("SELECT * FROM tracked_bet_legs WHERE fixtureId = :fixtureId AND status = 'open'")
    suspend fun openTrackedLegsForFixture(fixtureId: String): List<TrackedBetLegRecord>

    @Transaction
    suspend fun createTrackedBetAtomically(bet: TrackedBetRecord, legs: List<TrackedBetLegRecord>): Boolean {
        if (bet.betId.isBlank() || bet.bookmaker.isBlank() || bet.status != "open" ||
            bet.createdAtMs <= 0L || !bet.stake.isFinite() || bet.stake <= 0.0 ||
            !bet.acceptedCombinedOdds.isFinite() || bet.acceptedCombinedOdds <= 1.0 ||
            legs.isEmpty() || legs.size > 20 || legs.any {
                it.betId != bet.betId || it.fixtureId.isBlank() ||
                    !it.acceptedOdds.isFinite() || it.acceptedOdds <= 1.0
            } || legs.map { it.legId }.distinct().size != legs.size
        ) return false
        val product = legs.fold(1.0) { acc, leg -> acc * leg.acceptedOdds }
        if (!product.isFinite() || kotlin.math.abs(product - bet.acceptedCombinedOdds) / product > 0.02) return false
        val account = bankrollAccount() ?: return false
        val balance = account.openingBalance + ledgerDelta()
        val open = openStakeTotal()
        val equity = balance + open
        if (!balance.isFinite() || !equity.isFinite() || balance < bet.stake ||
            bet.stake > equity * 0.02 + 1e-8) return false
        val ledger = ManualLedgerEntryRecord(
            entryId = "tracked:${bet.betId}:stake",
            idempotencyKey = "tracked:${bet.betId}:stake",
            executionId = bet.betId, kind = "tracked_bet_stake_debit",
            amount = bet.stake, signedDelta = -bet.stake, createdAtMs = bet.createdAtMs
        )
        insertTrackedBet(bet)
        insertTrackedLegs(legs)
        insertLedgerEntry(ledger)
        return true
    }

    @Transaction
    suspend fun settleTrackedBetAtomically(
        betId: String, outcomes: List<String>, actualGrossReturn: Double, at: Long, source: String
    ): Boolean {
        if (betId.isBlank() || outcomes.isEmpty() ||
            outcomes.any { it !in setOf("won", "lost", "void", "push") } ||
            !actualGrossReturn.isFinite() || actualGrossReturn < 0.0 ||
            at <= 0L || source.isBlank() || source.length > 200) return false
        val bet = allTrackedBets().singleOrNull { it.betId == betId } ?: return false
        if (bet.status != "open" || at <= bet.createdAtMs) return false
        val legs = trackedLegs(betId)
        if (legs.isEmpty() || legs.size != outcomes.size || legs.any { it.status != "open" }) return false
        legs.zip(outcomes).forEach { (leg, outcome) ->
            if (markTrackedLeg(leg.legId, outcome) != 1) return false
        }
        val profit = actualGrossReturn - bet.stake
        val finalStatus = when {
            profit > 1e-8 -> "won"
            profit < -1e-8 -> "lost"
            else -> "void"
        }
        val ledger = ManualLedgerEntryRecord(
            entryId = "tracked:$betId:return",
            idempotencyKey = "tracked:$betId:return",
            executionId = betId, kind = "tracked_bet_settlement_return",
            amount = actualGrossReturn, signedDelta = actualGrossReturn, createdAtMs = at
        )
        if (settleTrackedBetRow(betId, finalStatus, at, actualGrossReturn, profit, source.trim()) != 1) return false
        insertLedgerEntry(ledger)
        return true
    }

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
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertExecutionCurrentQuote(record: CurrentQuoteRecord)
    @Query("SELECT * FROM current_quotes WHERE quoteKey = :quoteKey LIMIT 1")
    suspend fun executionCurrentQuote(quoteKey: String): CurrentQuoteRecord?
    @Transaction
    suspend fun mirrorExecutionQuotes(records: List<CurrentQuoteRecord>) {
        records.forEach { upsertExecutionCurrentQuote(it) }
    }

    @Query("SELECT * FROM bankroll_accounts WHERE accountId = 'bwin' LIMIT 1")
    suspend fun bankrollAccount(): BankrollAccountRecord?
    @Query("SELECT COALESCE(SUM(signedDelta), 0.0) FROM manual_ledger_entries")
    suspend fun ledgerDelta(): Double
    @Query("SELECT (SELECT COALESCE(SUM(acceptedStake), 0.0) FROM manual_executions WHERE status = 'accepted') + (SELECT COALESCE(SUM(stake), 0.0) FROM tracked_bets WHERE status = 'open')")
    suspend fun openStakeTotal(): Double
    @Query("SELECT (SELECT COALESCE(SUM(acceptedStake), 0.0) FROM manual_executions WHERE status = 'accepted' AND eventId = :eventId) + (SELECT COALESCE(SUM(b.stake), 0.0) FROM tracked_bets b INNER JOIN tracked_bet_legs l ON l.betId = b.betId WHERE b.status = 'open' AND l.fixtureId = :eventId)")
    suspend fun openStakeForEvent(eventId: String): Double
    @Query("SELECT COALESCE(SUM(acceptedStake), 0.0) FROM manual_executions WHERE status = 'accepted' AND (sportId = :sportId OR sportId = 'legacy_unknown')")
    suspend fun openStakeForSport(sportId: String): Double
    @Query("SELECT (SELECT COALESCE(SUM(acceptedStake), 0.0) FROM manual_executions WHERE status = 'accepted' AND marketId = :marketId) + (SELECT COALESCE(SUM(b.stake), 0.0) FROM tracked_bets b INNER JOIN tracked_bet_legs l ON l.betId = b.betId WHERE b.status = 'open' AND l.market = :marketId)")
    suspend fun openStakeForMarket(marketId: String): Double
    @Query("SELECT (SELECT COALESCE(SUM(acceptedStake), 0.0) FROM manual_executions WHERE status = 'accepted' AND bookmakerId = :bookmakerId) + (SELECT COALESCE(SUM(stake), 0.0) FROM tracked_bets WHERE status = 'open' AND bookmaker = :bookmakerId)")
    suspend fun openStakeForBookmaker(bookmakerId: String): Double
    @Query("SELECT COALESCE(SUM(acceptedStake), 0.0) FROM manual_executions WHERE status = 'accepted' AND (riskGroupId = :riskGroupId OR riskGroupId = 'legacy_unknown')")
    suspend fun openStakeForRiskGroup(riskGroupId: String): Double
    @Query("SELECT (SELECT COALESCE(SUM(-netProfit), 0.0) FROM manual_executions WHERE settledAtMs >= :sinceMs AND settledAtMs <= :untilMs AND netProfit < 0) + (SELECT COALESCE(SUM(-netProfit), 0.0) FROM tracked_bets WHERE settledAtMs >= :sinceMs AND settledAtMs <= :untilMs AND netProfit < 0)")
    suspend fun realizedLossBetween(sinceMs: Long, untilMs: Long): Double
    @Query("SELECT * FROM manual_executions WHERE settledAtMs IS NOT NULL AND status IN ('settled_won','settled_lost') ORDER BY settledAtMs DESC LIMIT :limit")
    suspend fun recentBinarySettlements(limit: Int): List<ManualExecutionRecord>
    @Query("""SELECT COALESCE(netProfit, 0.0) FROM (
        SELECT netProfit, settledAtMs FROM manual_executions
        WHERE settledAtMs IS NOT NULL AND status IN ('settled_won','settled_lost')
        UNION ALL
        SELECT netProfit, settledAtMs FROM tracked_bets
        WHERE settledAtMs IS NOT NULL AND status IN ('won','lost')
    ) ORDER BY settledAtMs DESC LIMIT :limit""")
    suspend fun recentAllRiskResults(limit: Int): List<Double>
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
    @Query("SELECT * FROM manual_ledger_entries WHERE kind IN ('stake_debit','settlement_return','bankroll_adjustment') ORDER BY createdAtMs ASC, entryId ASC")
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
        val monetaryInputs = listOf(
            record.referenceOdds, record.minimumAcceptableOdds, record.acceptedOdds,
            record.proposedStake, record.acceptedStake, record.conservativeProbability,
            record.commissionRate, record.minimumNetEv, record.netEvAtAcceptedPrice,
            record.slippageFraction, record.quoteObservedOdds
        )
        if (record.executionId.isBlank() || record.decisionKey.isBlank() ||
            record.predictionId.isBlank() || record.bookmakerId.isBlank() ||
            record.eventId.isBlank() || record.marketId.isBlank() || record.selectionId.isBlank() ||
            record.sportId.isBlank() || record.riskGroupId.isBlank() ||
            record.executionQuoteKey.isBlank() || record.quoteSourceId != "bwin" ||
            record.status != "accepted" || record.createdAtMs <= 0L ||
            monetaryInputs.any { !it.isFinite() } ||
            record.referenceOdds <= 1.0 || record.minimumAcceptableOdds <= 1.0 ||
            record.acceptedOdds < record.minimumAcceptableOdds ||
            record.proposedStake <= 0.0 || record.acceptedStake <= 0.0 ||
            record.acceptedStake > record.proposedStake + 1e-8 ||
            record.conservativeProbability !in 0.0..1.0 ||
            record.commissionRate < 0.0 || record.commissionRate >= 1.0 ||
            record.minimumNetEv < 0.0 ||
            record.netEvAtAcceptedPrice + 1e-9 < record.minimumNetEv ||
            record.quoteObservedOdds <= 1.0 ||
            record.quoteObservedAtMs <= 0L || record.quoteObservedAtMs > record.createdAtMs ||
            record.createdAtMs - record.quoteObservedAtMs > 30_000L ||
            record.quoteObservedOdds < record.minimumAcceptableOdds ||
            ledger.entryId.isBlank() || ledger.idempotencyKey != "${record.executionId}:stake_debit" ||
            ledger.executionId != record.executionId || ledger.kind != "stake_debit" ||
            ledger.amount != record.acceptedStake || ledger.signedDelta != -record.acceptedStake ||
            ledger.createdAtMs != record.createdAtMs ||
            event.eventId.isBlank() || event.executionId != record.executionId ||
            event.eventType != "accepted" || event.createdAtMs != record.createdAtMs ||
            event.details.isBlank()
        ) error("invalid_manual_acceptance_record")
        if (dispositionForDecision(record.decisionKey) != null ||
            executionForDecision(record.decisionKey) != null
        ) error("decision already recorded")
        val currentQuote = executionCurrentQuote(record.executionQuoteKey)
            ?: error("execution_quote_not_mirrored")
        if (!currentQuote.isOpen || currentQuote.sourceId != "bwin" ||
            currentQuote.fixtureId != record.eventId ||
            currentQuote.marketId != record.marketId ||
            currentQuote.selectionId != record.selectionId ||
            currentQuote.decimalOdds != record.quoteObservedOdds ||
            currentQuote.lastSeenAtMs != record.quoteObservedAtMs ||
            currentQuote.lastSeenAtMs > record.createdAtMs ||
            record.createdAtMs - currentQuote.lastSeenAtMs > 30_000L
        ) error("execution_quote_changed_or_stale")

        val account = bankrollAccount() ?: error("bankroll_not_initialized")
        val currentBalance = account.openingBalance + ledgerDelta()
        val openTotal = openStakeTotal()
        val eventOpen = openStakeForEvent(record.eventId)
        val sportOpen = openStakeForSport(record.sportId)
        val marketOpen = openStakeForMarket(record.marketId)
        val bookmakerOpen = openStakeForBookmaker(record.bookmakerId)
        val riskGroupOpen = openStakeForRiskGroup(record.riskGroupId)
        val equity = currentBalance + openTotal
        val dailyLoss = realizedLossBetween(
            record.createdAtMs - 24L * 60L * 60L * 1000L, record.createdAtMs
        )
        val weeklyLoss = realizedLossBetween(
            record.createdAtMs - 7L * 24L * 60L * 60L * 1000L, record.createdAtMs
        )
        val riskAmounts = listOf(
            account.openingBalance, currentBalance, openTotal, eventOpen, sportOpen,
            marketOpen, bookmakerOpen, riskGroupOpen, equity, dailyLoss, weeklyLoss
        )
        val consecutiveLosses = recentBinarySettlements(4)
            .takeWhile { (it.netProfit ?: 0.0) < 0.0 }.size
        if (riskAmounts.any { !it.isFinite() || it < 0.0 } || equity <= 0.0 ||
            record.acceptedStake > currentBalance + 1e-8 ||
            record.acceptedStake > equity * 0.02 + 1e-8 ||
            openTotal + record.acceptedStake > equity * 0.20 + 1e-8 ||
            eventOpen + record.acceptedStake > equity * 0.05 + 1e-8 ||
            sportOpen + record.acceptedStake > equity * 0.10 + 1e-8 ||
            marketOpen + record.acceptedStake > equity * 0.08 + 1e-8 ||
            bookmakerOpen + record.acceptedStake > equity * 0.15 + 1e-8 ||
            riskGroupOpen + record.acceptedStake > equity * 0.05 + 1e-8 ||
            dailyLoss + record.acceptedStake > equity * 0.03 + 1e-8 ||
            weeklyLoss + record.acceptedStake > equity * 0.06 + 1e-8 ||
            consecutiveLosses >= 4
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
            settledAtMs <= current.createdAtMs || resultSourceId.isBlank() || resultSourceId.length > 200 ||
            outcome !in setOf("won", "lost", "void", "push") ||
            !grossReturn.isFinite() || grossReturn < 0.0 || !netProfit.isFinite() ||
            !current.acceptedStake.isFinite() || current.acceptedStake <= 0.0 ||
            !current.acceptedOdds.isFinite() || current.acceptedOdds <= 1.0 ||
            !current.commissionRate.isFinite() ||
            current.commissionRate < 0.0 || current.commissionRate >= 1.0
        ) return false
        val expectedGrossReturn = when (outcome) {
            "won" -> current.acceptedStake +
                current.acceptedStake * (current.acceptedOdds - 1.0) * (1.0 - current.commissionRate)
            "lost" -> 0.0
            "void", "push" -> current.acceptedStake
            else -> return false
        }
        fun close(a: Double, b: Double): Boolean =
            kotlin.math.abs(a - b) <= 1e-8 * maxOf(1.0, kotlin.math.abs(a), kotlin.math.abs(b))
        if (!expectedGrossReturn.isFinite() || !close(grossReturn, expectedGrossReturn) ||
            !close(netProfit, grossReturn - current.acceptedStake) ||
            ledger.entryId.isBlank() ||
            ledger.idempotencyKey != "${current.executionId}:settlement_return" ||
            ledger.executionId != current.executionId || ledger.kind != "settlement_return" ||
            !close(ledger.amount, grossReturn) || !close(ledger.signedDelta, grossReturn) ||
            ledger.createdAtMs != settledAtMs ||
            event.eventId.isBlank() || event.eventType != "settled_$outcome" ||
            event.createdAtMs != settledAtMs || event.details.isBlank()
        ) return false
        if (outcome == "won" || outcome == "lost") {
            val row = observation ?: return false
            if (row.executionId != current.executionId || row.decisionKey != current.decisionKey ||
                row.predictionId != current.predictionId || row.eventId != current.eventId ||
                row.marketId != current.marketId || row.selectionId != current.selectionId ||
                row.outcome != (outcome == "won") ||
                !row.conservativeProbability.isFinite() ||
                row.conservativeProbability != current.conservativeProbability ||
                !row.netProfit.isFinite() || !close(row.netProfit, netProfit) ||
                row.closedAtMs != settledAtMs || row.resultSourceId != resultSourceId
            ) return false
        } else if (observation != null) {
            return false
        }
        if (markSettled(
                current.executionId, "settled_$outcome", settledAtMs, outcome,
                grossReturn, netProfit, resultSourceId
            ) != 1
        ) return false
        insertEvent(event)
        insertLedgerEntry(ledger)
        if (observation != null) insertLearnerObservation(observation)
        return true
    }}

@Database(
    entities = [
        ManualExecutionRecord::class, ManualExecutionEventRecord::class,
        ManualOpportunityDispositionRecord::class, ManualLedgerEntryRecord::class,
        ManualLearnerObservationRecord::class, BankrollAccountRecord::class, CurrentQuoteRecord::class,
        TrackedBetRecord::class, TrackedBetLegRecord::class, TrackedBetLearnerObservation::class
    ],
    version = 6,
    exportSchema = true
)
abstract class ManualExecutionDatabase : RoomDatabase() {
    abstract fun dao(): ManualExecutionDao
    companion object {
        internal val MIGRATION_1_2 = object : Migration(1, 2) {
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
        internal val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS bankroll_accounts (accountId TEXT NOT NULL PRIMARY KEY, openingBalance REAL NOT NULL, createdAtMs INTEGER NOT NULL, updatedAtMs INTEGER NOT NULL)")
            }
        }
        internal val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE manual_executions ADD COLUMN sportId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE manual_executions ADD COLUMN riskGroupId TEXT NOT NULL DEFAULT ''")
                db.execSQL("UPDATE manual_executions SET sportId = 'legacy_unknown' WHERE sportId = ''")
                db.execSQL("UPDATE manual_executions SET riskGroupId = 'legacy_unknown' WHERE riskGroupId = ''")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_manual_executions_sportId_status ON manual_executions(sportId, status)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_manual_executions_marketId_status ON manual_executions(marketId, status)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_manual_executions_bookmakerId_status ON manual_executions(bookmakerId, status)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_manual_executions_riskGroupId_status ON manual_executions(riskGroupId, status)")
                db.execSQL("ALTER TABLE manual_executions ADD COLUMN executionQuoteKey TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE manual_executions ADD COLUMN quoteObservedAtMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE manual_executions ADD COLUMN quoteObservedOdds REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE manual_executions ADD COLUMN quoteSourceId TEXT NOT NULL DEFAULT ''")
            }
        }
        internal val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS current_quotes (
                    quoteKey TEXT NOT NULL PRIMARY KEY, fixtureId TEXT NOT NULL, marketId TEXT NOT NULL,
                    selectionId TEXT NOT NULL, priceType TEXT NOT NULL, decimalOdds REAL NOT NULL,
                    isOpen INTEGER NOT NULL, rawJson TEXT NOT NULL, lastSeenAtMs INTEGER NOT NULL,
                    providerTimestampMs INTEGER, sourceId TEXT NOT NULL, referenceEligible INTEGER NOT NULL
                )""")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_current_quotes_fixtureId ON current_quotes(fixtureId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_current_quotes_selectionId ON current_quotes(selectionId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_current_quotes_lastSeenAtMs ON current_quotes(lastSeenAtMs)")
            }
        }

        internal val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS tracked_bets (betId TEXT NOT NULL PRIMARY KEY, bookmaker TEXT NOT NULL, stake REAL NOT NULL, acceptedCombinedOdds REAL NOT NULL, status TEXT NOT NULL, createdAtMs INTEGER NOT NULL, settledAtMs INTEGER, grossReturn REAL, netProfit REAL, resultSourceId TEXT)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tracked_bets_createdAtMs ON tracked_bets(createdAtMs)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tracked_bets_status ON tracked_bets(status)")
                db.execSQL("CREATE TABLE IF NOT EXISTS tracked_bet_legs (legId TEXT NOT NULL PRIMARY KEY, betId TEXT NOT NULL, fixtureId TEXT NOT NULL, homeTeam TEXT NOT NULL, awayTeam TEXT NOT NULL, market TEXT NOT NULL, selection TEXT NOT NULL, acceptedOdds REAL NOT NULL, modelProbability REAL, status TEXT NOT NULL, outcome TEXT)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tracked_bet_legs_betId ON tracked_bet_legs(betId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tracked_bet_legs_fixtureId ON tracked_bet_legs(fixtureId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tracked_bet_legs_status ON tracked_bet_legs(status)")
                db.execSQL("CREATE TABLE IF NOT EXISTS tracked_bet_learner_observations (observationId TEXT NOT NULL PRIMARY KEY, betId TEXT NOT NULL, legId TEXT NOT NULL, fixtureId TEXT NOT NULL, market TEXT NOT NULL, selection TEXT NOT NULL, modelProbability REAL, outcome TEXT NOT NULL, closedAtMs INTEGER NOT NULL, resultSourceId TEXT NOT NULL, netBetProfit REAL NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tracked_bet_learner_observations_betId ON tracked_bet_learner_observations(betId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tracked_bet_learner_observations_closedAtMs ON tracked_bet_learner_observations(closedAtMs)")
            }
        }
        @Volatile private var instance: ManualExecutionDatabase? = null
        fun get(context: android.content.Context): ManualExecutionDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext, ManualExecutionDatabase::class.java, "sportspilot_manual_execution.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6).build().also { instance = it }
            }
    }
}

object ExecutionQuoteMirror {
    suspend fun persist(context: android.content.Context, quotes: List<CurrentQuoteRecord>) {
        if (quotes.isEmpty()) return
        ManualExecutionDatabase.get(context).dao().mirrorExecutionQuotes(quotes)
    }
}
