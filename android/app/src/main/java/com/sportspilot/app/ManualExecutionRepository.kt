package com.sportspilot.app

import java.security.MessageDigest
import kotlin.math.abs

sealed interface ManualExecutionResult {
    data class Accepted(val executionId: String, val netEv: Double, val slippageFraction: Double) : ManualExecutionResult
    data class Settled(val executionId: String, val netProfit: Double) : ManualExecutionResult
    data class Disposed(val decisionKey: String, val reason: String) : ManualExecutionResult
    data class Rejected(val reason: String) : ManualExecutionResult
}

data class BankrollSnapshot(val balance: Double, val openStake: Double, val equity: Double, val initialized: Boolean)

object BankrollRiskPolicy {
    const val FRACTIONAL_KELLY = 0.25
    const val MAX_SINGLE_STAKE_FRACTION = 0.02
    const val MAX_TOTAL_EXPOSURE_FRACTION = 0.20
    const val MAX_EVENT_EXPOSURE_FRACTION = 0.05
    const val MAX_SPORT_EXPOSURE_FRACTION = 0.10
    const val MAX_MARKET_EXPOSURE_FRACTION = 0.08
    const val MAX_BOOKMAKER_EXPOSURE_FRACTION = 0.15
    const val MAX_RISK_GROUP_EXPOSURE_FRACTION = 0.05
    const val MAX_DAILY_LOSS_FRACTION = 0.03
    const val MAX_WEEKLY_LOSS_FRACTION = 0.06
    const val MAX_CONSECUTIVE_LOSSES = 4

    fun recommendedStake(
        balance: Double, openStake: Double, eventOpenStake: Double,
        probability: Double, odds: Double, commissionRate: Double = 0.0,
        sportOpenStake: Double = 0.0, marketOpenStake: Double = 0.0,
        bookmakerOpenStake: Double = 0.0, riskGroupOpenStake: Double = 0.0,
        dailyRealizedLoss: Double = 0.0, weeklyRealizedLoss: Double = 0.0,
        consecutiveLosses: Int = 0
    ): Double {
        val exposureValues = listOf(openStake, eventOpenStake, sportOpenStake, marketOpenStake,
            bookmakerOpenStake, riskGroupOpenStake, dailyRealizedLoss, weeklyRealizedLoss)
        if (!balance.isFinite() || balance <= 0.0 || exposureValues.any { !it.isFinite() || it < 0.0 } ||
            consecutiveLosses < 0 || consecutiveLosses >= MAX_CONSECUTIVE_LOSSES ||
            !probability.isFinite() || probability !in 0.0..1.0 ||
            !odds.isFinite() || odds <= 1.0 ||
            !commissionRate.isFinite() || commissionRate < 0.0 || commissionRate >= 1.0
        ) return 0.0
        val equity = balance + openStake
        if (!equity.isFinite() || equity <= 0.0) return 0.0
        val netProfitPerUnit = (odds - 1.0) * (1.0 - commissionRate)
        val netEv = probability * netProfitPerUnit - (1.0 - probability)
        if (!netEv.isFinite() || netEv < 0.02) return 0.0
        val fullKelly = (probability * netProfitPerUnit - (1.0 - probability)) / netProfitPerUnit
        if (!fullKelly.isFinite() || fullKelly <= 0.0) return 0.0
        val kellyStake = equity * fullKelly * FRACTIONAL_KELLY
        val singleCap = equity * MAX_SINGLE_STAKE_FRACTION
        val totalRemaining = equity * MAX_TOTAL_EXPOSURE_FRACTION - openStake
        val eventRemaining = equity * MAX_EVENT_EXPOSURE_FRACTION - eventOpenStake
        val sportRemaining = equity * MAX_SPORT_EXPOSURE_FRACTION - sportOpenStake
        val marketRemaining = equity * MAX_MARKET_EXPOSURE_FRACTION - marketOpenStake
        val bookmakerRemaining = equity * MAX_BOOKMAKER_EXPOSURE_FRACTION - bookmakerOpenStake
        val riskGroupRemaining = equity * MAX_RISK_GROUP_EXPOSURE_FRACTION - riskGroupOpenStake
        val dailyLossRemaining = equity * MAX_DAILY_LOSS_FRACTION - dailyRealizedLoss
        val weeklyLossRemaining = equity * MAX_WEEKLY_LOSS_FRACTION - weeklyRealizedLoss
        return minOf(kellyStake, singleCap, totalRemaining, eventRemaining, sportRemaining,
            marketRemaining, bookmakerRemaining, riskGroupRemaining, dailyLossRemaining,
            weeklyLossRemaining, balance).coerceAtLeast(0.0)
    }
}

object ManualExecutionPolicy {
    fun quoteRejection(
        sourceId: String, fixtureId: String, marketId: String, selectionId: String,
        expectedFixtureId: String, expectedMarketId: String, expectedSelectionId: String,
        isOpen: Boolean, observedAtMs: Long, nowMs: Long, quoteOdds: Double,
        minimumOdds: Double, maxAgeMs: Long = 30_000L
    ): String? {
        if (sourceId != "bwin") return "execution_quote_wrong_source"
        if (fixtureId != expectedFixtureId || marketId != expectedMarketId ||
            selectionId != expectedSelectionId) return "execution_quote_identity_mismatch"
        if (!isOpen) return "execution_quote_market_closed"
        if (observedAtMs <= 0L || nowMs <= 0L || observedAtMs > nowMs ||
            nowMs - observedAtMs > maxAgeMs) return "execution_quote_stale_or_future"
        if (!quoteOdds.isFinite() || quoteOdds <= 1.0 ||
            !minimumOdds.isFinite() || minimumOdds <= 1.0 || quoteOdds < minimumOdds) {
            return "execution_quote_below_minimum"
        }
        return null
    }

    fun evaluate(
        probability: Double, referenceOdds: Double, minimumOdds: Double,
        acceptedOdds: Double, proposedStake: Double, acceptedStake: Double,
        commissionRate: Double, minimumNetEv: Double = 0.02
    ): String? {
        if (!probability.isFinite() || probability !in 0.0..1.0 ||
            !referenceOdds.isFinite() || referenceOdds <= 1.0 ||
            !minimumOdds.isFinite() || minimumOdds <= 1.0 ||
            !acceptedOdds.isFinite() || acceptedOdds <= 1.0 ||
            !proposedStake.isFinite() || proposedStake <= 0.0 ||
            !acceptedStake.isFinite() || acceptedStake <= 0.0 ||
            !commissionRate.isFinite() || commissionRate !in 0.0..1.0 ||
            !minimumNetEv.isFinite() || minimumNetEv < 0.0 || probability <= 0.0 ||
            commissionRate >= 1.0
        ) return "invalid_execution_input"
        val requiredOdds = minimumOdds(probability, commissionRate, minimumNetEv)
        if (minimumOdds + 1e-9 < requiredOdds) return "minimum_price_below_edge_floor"
        if (acceptedOdds + 1e-9 < minimumOdds) return "accepted_price_below_minimum"
        if (acceptedStake > proposedStake + 1e-9) return "accepted_stake_exceeds_risk_authorization"
        return null
    }

    fun minimumOdds(probability: Double, commissionRate: Double = 0.0, minimumNetEv: Double = 0.02): Double {
        require(probability.isFinite() && probability > 0.0 && probability <= 1.0)
        require(commissionRate.isFinite() && commissionRate >= 0.0 && commissionRate < 1.0)
        require(minimumNetEv.isFinite() && minimumNetEv >= 0.0)
        return 1.0 + ((1.0 - probability) + minimumNetEv) / (probability * (1.0 - commissionRate))
    }

    fun netEv(probability: Double, odds: Double, commissionRate: Double): Double =
        probability * (odds - 1.0) * (1.0 - commissionRate) - (1.0 - probability)

    fun grossReturn(outcome: String, stake: Double, odds: Double, commissionRate: Double = 0.0): Double? = when (outcome) {
        "won" -> stake + stake * (odds - 1.0) * (1.0 - commissionRate)
        "lost" -> 0.0
        "void", "push" -> stake
        else -> null
    }
}

data class ManualExecutionAnalytics(
    val accepted: Int, val settled: Int, val won: Int, val lost: Int, val voided: Int,
    val disposed: Int, val open: Int, val conversionRate: Double?, val totalStake: Double,
    val settledStake: Double, val openStake: Double, val netProfit: Double, val roi: Double?, val averageSlippage: Double?,
    val brierScore: Double?, val reconciled: Boolean, val reconciliationIssues: List<String>
)

object ManualExecutionAnalyticsCalculator {
    fun calculate(
        executions: List<ManualExecutionRecord>,
        dispositions: List<ManualOpportunityDispositionRecord>,
        ledger: List<ManualLedgerEntryRecord>,
        learnerRows: List<ManualLearnerObservationRecord>
    ): ManualExecutionAnalytics {
        val settled = executions.filter { it.settledAtMs != null }
        val accepted = executions.size
        val disposed = dispositions.size
        val settledStake = settled.sumOf { it.acceptedStake }
        val openStake = executions.filter { it.status == "accepted" }.sumOf { it.acceptedStake }
        val totalStake = settledStake + openStake
        val profit = settled.sumOf { it.netProfit ?: 0.0 }
        val ledgerDelta = ledger.sumOf { it.signedDelta }
        val accountAdjustments = ledger.filter { it.kind == "bankroll_adjustment" }.sumOf { it.signedDelta }
        val expectedDelta = profit - openStake + accountAdjustments
        val issues = mutableListOf<String>()
        fun close(a: Double, b: Double): Boolean =
            a.isFinite() && b.isFinite() && abs(a - b) <= 1e-8 * maxOf(1.0, abs(a), abs(b))
        if (ledger.any { !it.amount.isFinite() || it.amount < 0.0 || !it.signedDelta.isFinite() }) {
            issues += "invalid_manual_ledger_entry"
        }
        if (ledger.map { it.idempotencyKey }.distinct().size != ledger.size) issues += "duplicate_manual_ledger_key"
        if (ledger.any { it.kind !in setOf("stake_debit", "settlement_return", "bankroll_adjustment") ||
                (it.kind == "bankroll_adjustment" && it.executionId != "__bankroll__") ||
                (it.kind != "bankroll_adjustment" && executions.none { execution -> execution.executionId == it.executionId }) }) {
            issues += "orphan_or_unknown_manual_ledger_entry"
        }
        if (executions.map { it.decisionKey }.distinct().size != executions.size ||
            dispositions.map { it.decisionKey }.distinct().size != dispositions.size ||
            executions.any { execution -> dispositions.any { it.decisionKey == execution.decisionKey } }
        ) issues += "duplicate_manual_decision_disposition"
        if (executions.any { !it.acceptedStake.isFinite() || it.acceptedStake <= 0.0 ||
                !it.conservativeProbability.isFinite() || it.conservativeProbability !in 0.0..1.0 }) {
            issues += "invalid_manual_execution_record"
        }
        if (!close(ledgerDelta, expectedDelta)) issues += "manual_ledger_balance_mismatch"
        executions.forEach { execution ->
            val rows = ledger.filter { it.executionId == execution.executionId }
            val stakeRows = rows.filter { it.kind == "stake_debit" }
            val returnRows = rows.filter { it.kind == "settlement_return" }
            if (stakeRows.size != 1 || !close(stakeRows.singleOrNull()?.amount ?: Double.NaN, execution.acceptedStake) ||
                !close(stakeRows.singleOrNull()?.signedDelta ?: Double.NaN, -execution.acceptedStake)
            ) issues += "manual_stake_ledger_mismatch:${execution.executionId}"
            if (execution.status == "accepted" && (returnRows.isNotEmpty() || execution.settledAtMs != null)) {
                issues += "open_manual_execution_has_return:${execution.executionId}"
            }
            if (execution.status.startsWith("settled_") &&
                (returnRows.size != 1 ||
                    !close(returnRows.singleOrNull()?.amount ?: Double.NaN, execution.grossReturn ?: Double.NaN) ||
                    !close(returnRows.singleOrNull()?.signedDelta ?: Double.NaN, execution.grossReturn ?: Double.NaN) ||
                    execution.netProfit == null || !close(execution.netProfit, (execution.grossReturn ?: Double.NaN) - execution.acceptedStake) ||
                    execution.resultSourceId.isNullOrBlank()
                )
            ) issues += "settled_manual_execution_missing_return:${execution.executionId}"
        }
        val learnerIds = learnerRows.map { it.executionId }
        if (learnerIds.distinct().size != learnerIds.size) issues += "duplicate_manual_learner_observation"
        learnerRows.forEach { observation ->
            val execution = executions.find { it.executionId == observation.executionId }
            if (execution == null || execution.status !in setOf("settled_won", "settled_lost") ||
                execution.outcome != (if (observation.outcome) "won" else "lost") ||
                !close(execution.conservativeProbability, observation.conservativeProbability) ||
                !close(execution.netProfit ?: Double.NaN, observation.netProfit) ||
                execution.resultSourceId != observation.resultSourceId
            ) issues += "manual_learner_observation_mismatch:${observation.executionId}"
        }
        executions.filter { it.outcome == "won" || it.outcome == "lost" }.forEach { execution ->
            if (learnerRows.none { it.executionId == execution.executionId }) {
                issues += "missing_manual_learner_observation:${execution.executionId}"
            }
        }
        val brier = if (learnerRows.isEmpty()) null else learnerRows.map {
            val actual = if (it.outcome) 1.0 else 0.0
            (it.conservativeProbability - actual) * (it.conservativeProbability - actual)
        }.average()
        return ManualExecutionAnalytics(
            accepted = accepted, settled = settled.size,
            won = executions.count { it.outcome == "won" },
            lost = executions.count { it.outcome == "lost" },
            voided = executions.count { it.outcome == "void" || it.outcome == "push" },
            disposed = disposed, open = executions.count { it.status == "accepted" },
            conversionRate = if (accepted + disposed == 0) null else accepted.toDouble() / (accepted + disposed),
            totalStake = totalStake, settledStake = settledStake, openStake = openStake,
            netProfit = profit, roi = if (settledStake <= 0.0) null else profit / settledStake,
            averageSlippage = executions.takeIf { it.isNotEmpty() }?.map { it.slippageFraction }?.average(),
            brierScore = brier, reconciled = issues.isEmpty(), reconciliationIssues = issues.distinct()
        )
    }
}

class ManualExecutionRepository(
    private val paperDao: SportsPilotDao,
    private val dao: ManualExecutionDao
) {
    suspend fun recordAccepted(
        decisionKey: String, minimumAcceptableOdds: Double, acceptedOdds: Double,
        acceptedStake: Double, nowMs: Long, commissionRate: Double = 0.0
    ): ManualExecutionResult {
        if (decisionKey.isBlank() || nowMs <= 0L) return ManualExecutionResult.Rejected("invalid_execution_identity")
        val decision = paperDao.paperDecision(decisionKey)
            ?: return ManualExecutionResult.Rejected("paper_opportunity_not_found")
        if (decision.status != "open" || decision.settledAtMs != null)
            return ManualExecutionResult.Rejected("paper_opportunity_not_open")
        if (dao.executionForDecision(decisionKey) != null || dao.allDispositions().any { it.decisionKey == decisionKey })
            return ManualExecutionResult.Rejected("manual_decision_already_recorded")
        val account = dao.bankrollAccount()
            ?: return ManualExecutionResult.Rejected("bankroll_not_initialized")
        val balance = account.openingBalance + dao.ledgerDelta()
        val openStake = dao.openStakeTotal()
        val eventOpenStake = dao.openStakeForEvent(decision.eventId)
        val sportOpenStake = dao.openStakeForSport(decision.sportId)
        val marketOpenStake = dao.openStakeForMarket(decision.marketId)
        val bookmakerOpenStake = dao.openStakeForBookmaker(decision.bookmakerId)
        val riskGroupOpenStake = dao.openStakeForRiskGroup(decision.riskGroupId)
        val dailyLoss = dao.realizedLossBetween(nowMs - 24L * 60L * 60L * 1000L, nowMs)
        val weeklyLoss = dao.realizedLossBetween(nowMs - 7L * 24L * 60L * 60L * 1000L, nowMs)
        val consecutiveLosses = dao.recentBinarySettlements(BankrollRiskPolicy.MAX_CONSECUTIVE_LOSSES)
            .takeWhile { (it.netProfit ?: 0.0) < 0.0 }.size
        val authorizedStake = BankrollRiskPolicy.recommendedStake(
            balance, openStake, eventOpenStake, decision.modelProbability, acceptedOdds, commissionRate,
            sportOpenStake, marketOpenStake, bookmakerOpenStake, riskGroupOpenStake,
            dailyLoss, weeklyLoss, consecutiveLosses
        )
        if (authorizedStake <= 0.0) return ManualExecutionResult.Rejected("no_positive_edge_or_risk_capacity")
        val quote = dao.executionCurrentQuote(decision.quoteKey)
            ?: return ManualExecutionResult.Rejected("execution_quote_missing")
        if (quote.decimalOdds != decision.executableOdds || quote.lastSeenAtMs > decision.createdAtMs) {
            return ManualExecutionResult.Rejected("execution_quote_changed_since_decision")
        }
        val quoteRejection = ManualExecutionPolicy.quoteRejection(
            quote.sourceId, quote.fixtureId, quote.marketId, quote.selectionId,
            decision.eventId, decision.marketId, decision.selectionId, quote.isOpen,
            quote.lastSeenAtMs, nowMs, quote.decimalOdds, minimumAcceptableOdds, MAX_EXECUTION_QUOTE_AGE_MS
        )
        if (quoteRejection != null) return ManualExecutionResult.Rejected(quoteRejection)
        val reason = ManualExecutionPolicy.evaluate(
            decision.modelProbability, decision.executableOdds, minimumAcceptableOdds,
            acceptedOdds, authorizedStake, acceptedStake, commissionRate
        )
        if (reason != null) return ManualExecutionResult.Rejected(reason)
        val ev = ManualExecutionPolicy.netEv(decision.modelProbability, acceptedOdds, commissionRate)
        val slippage = acceptedOdds / decision.executableOdds - 1.0
        val id = sha256("manual|$decisionKey")
        val record = ManualExecutionRecord(
            executionId = id, decisionKey = decisionKey, predictionId = decision.predictionId, bookmakerId = decision.bookmakerId,
            eventId = decision.eventId, marketId = decision.marketId, selectionId = decision.selectionId,
            sportId = decision.sportId, riskGroupId = decision.riskGroupId,
            executionQuoteKey = quote.quoteKey, quoteObservedAtMs = quote.lastSeenAtMs,
            quoteObservedOdds = quote.decimalOdds, quoteSourceId = quote.sourceId,
            referenceOdds = decision.executableOdds, minimumAcceptableOdds = minimumAcceptableOdds,
            acceptedOdds = acceptedOdds, proposedStake = authorizedStake, acceptedStake = acceptedStake,
            conservativeProbability = decision.modelProbability, commissionRate = commissionRate,
            minimumNetEv = 0.02, netEvAtAcceptedPrice = ev, slippageFraction = slippage,
            status = "accepted", createdAtMs = nowMs
        )
        val event = ManualExecutionEventRecord(
            eventId = sha256("$id|accepted|$nowMs"), executionId = id, eventType = "accepted",
            details = """{"acceptedOdds":$acceptedOdds,"acceptedStake":$acceptedStake,"netEv":$ev}""",
            createdAtMs = nowMs
        )
        val ledger = ManualLedgerEntryRecord(
            entryId = sha256("$id|stake_debit"), idempotencyKey = "$id:stake_debit",
            executionId = id, kind = "stake_debit", amount = acceptedStake,
            signedDelta = -acceptedStake, createdAtMs = nowMs
        )
        return try {
            dao.insertAcceptedAtomically(record, event, ledger)
            ManualExecutionResult.Accepted(id, ev, slippage)
        } catch (_: Exception) {
            ManualExecutionResult.Rejected("manual_execution_persistence_or_duplicate_failure")
        }
    }

    suspend fun recordDisposition(
        decisionKey: String, reasonCode: String, observedOdds: Double?, nowMs: Long
    ): ManualExecutionResult {
        val allowed = setOf("not_placed", "price_below_minimum", "price_changed", "bookmaker_rejected", "expired", "user_skipped")
        if (decisionKey.isBlank() || reasonCode !in allowed || nowMs <= 0L ||
            (observedOdds != null && (!observedOdds.isFinite() || observedOdds <= 1.0))
        ) return ManualExecutionResult.Rejected("invalid_disposition")
        val decision = paperDao.paperDecision(decisionKey)
            ?: return ManualExecutionResult.Rejected("paper_opportunity_not_found")
        if (decision.status != "open" || dao.executionForDecision(decisionKey) != null ||
            dao.allDispositions().any { it.decisionKey == decisionKey }
        ) return ManualExecutionResult.Rejected("decision_already_closed_or_recorded")
        val id = sha256("disposition|$decisionKey")
        val record = ManualOpportunityDispositionRecord(
            dispositionId = id, decisionKey = decisionKey, bookmakerId = decision.bookmakerId,
            eventId = decision.eventId, marketId = decision.marketId, selectionId = decision.selectionId,
            referenceOdds = decision.executableOdds, observedOdds = observedOdds,
            proposedStake = decision.stake, reasonCode = reasonCode, createdAtMs = nowMs
        )
        val event = ManualExecutionEventRecord(
            eventId = sha256("$id|$nowMs"), executionId = id, eventType = "not_executed_$reasonCode",
            details = """{"reason":"$reasonCode","observedOdds":$observedOdds}""", createdAtMs = nowMs
        )
        return try {
            if (dao.recordDispositionAtomically(record, event)) ManualExecutionResult.Disposed(decisionKey, reasonCode)
            else ManualExecutionResult.Rejected("decision_already_recorded")
        } catch (_: Exception) {
            ManualExecutionResult.Rejected("disposition_persistence_failed")
        }
    }

    suspend fun settle(
        executionId: String, outcome: String, resultSourceId: String, nowMs: Long
    ): ManualExecutionResult {
        val normalizedOutcome = outcome.trim().lowercase()
        val source = resultSourceId.trim()
        if (executionId.isBlank() || source.isBlank() || source.length > 200 || nowMs <= 0L)
            return ManualExecutionResult.Rejected("invalid_manual_settlement_identity")
        val current = dao.execution(executionId)
            ?: return ManualExecutionResult.Rejected("manual_execution_not_found")
        if (current.status != "accepted" || current.settledAtMs != null || nowMs <= current.createdAtMs)
            return ManualExecutionResult.Rejected("manual_execution_not_open")
        val gross = ManualExecutionPolicy.grossReturn(normalizedOutcome, current.acceptedStake, current.acceptedOdds, current.commissionRate)
            ?: return ManualExecutionResult.Rejected("unsupported_settlement_outcome")
        val profit = gross - current.acceptedStake
        if (!gross.isFinite() || !profit.isFinite()) return ManualExecutionResult.Rejected("invalid_settlement_amount")
        val event = ManualExecutionEventRecord(
            eventId = sha256("$executionId|settled|$nowMs"), executionId = executionId,
            eventType = "settled_$normalizedOutcome",
            details = """{"grossReturn":$gross,"netProfit":$profit,"source":"$source"}""", createdAtMs = nowMs
        )
        val ledger = ManualLedgerEntryRecord(
            entryId = sha256("$executionId|settlement_return"), idempotencyKey = "$executionId:settlement_return",
            executionId = executionId, kind = "settlement_return", amount = gross,
            signedDelta = gross, createdAtMs = nowMs
        )
        val observation = if (normalizedOutcome == "won" || normalizedOutcome == "lost") {
            ManualLearnerObservationRecord(
                observationId = sha256("$executionId|learner"), executionId = executionId,
                decisionKey = current.decisionKey, predictionId = current.predictionId,
                eventId = current.eventId, marketId = current.marketId, selectionId = current.selectionId,
                conservativeProbability = current.conservativeProbability,
                outcome = normalizedOutcome == "won", netProfit = profit,
                closedAtMs = nowMs, resultSourceId = source
            )
        } else null
        return try {
            if (dao.settleAtomically(event, ledger, observation, nowMs, normalizedOutcome, gross, profit, source)) {
                ManualExecutionResult.Settled(executionId, profit)
            } else ManualExecutionResult.Rejected("manual_settlement_invariant_failed")
        } catch (_: Exception) {
            ManualExecutionResult.Rejected("manual_settlement_persistence_failed")
        }
    }

    suspend fun initializeBankroll(fullAccountBalance: Double, nowMs: Long): Boolean {
        if (!fullAccountBalance.isFinite() || fullAccountBalance <= 0.0 || nowMs <= 0L) return false
        return dao.initializeBankroll(BankrollAccountRecord("bwin", fullAccountBalance, nowMs, nowMs))
    }

    suspend fun bankrollSnapshot(): BankrollSnapshot {
        val account = dao.bankrollAccount() ?: return BankrollSnapshot(0.0, 0.0, 0.0, false)
        val balance = account.openingBalance + dao.ledgerDelta()
        val open = dao.openStakeTotal()
        return BankrollSnapshot(balance, open, balance + open, true)
    }

    suspend fun adjustBankroll(delta: Double, reason: String, nowMs: Long): Boolean {
        if (!delta.isFinite() || delta == 0.0 || reason.isBlank() || reason.length > 200 || nowMs <= 0L) return false
        val id = sha256("bwin-bankroll|$nowMs|$delta|$reason")
        val entry = ManualLedgerEntryRecord(
            entryId = id, idempotencyKey = "bankroll:$id", executionId = "__bankroll__",
            kind = "bankroll_adjustment", amount = kotlin.math.abs(delta), signedDelta = delta, createdAtMs = nowMs
        )
        val event = ManualExecutionEventRecord(
            eventId = sha256("$id|event"), executionId = "__bankroll__", eventType = "account_adjustment",
            details = org.json.JSONObject().put("delta", delta).put("reason", reason.trim()).toString(),
            createdAtMs = nowMs
        )
        return dao.recordBankrollAdjustmentAtomically(entry, event)
    }

    suspend fun recommendedStake(decisionKey: String, odds: Double): Double {
        val decision = paperDao.paperDecision(decisionKey) ?: return 0.0
        val account = dao.bankrollAccount() ?: return 0.0
        val nowMs = System.currentTimeMillis()
        return BankrollRiskPolicy.recommendedStake(
            account.openingBalance + dao.ledgerDelta(), dao.openStakeTotal(),
            dao.openStakeForEvent(decision.eventId), decision.modelProbability, odds,
            sportOpenStake = dao.openStakeForSport(decision.sportId),
            marketOpenStake = dao.openStakeForMarket(decision.marketId),
            bookmakerOpenStake = dao.openStakeForBookmaker(decision.bookmakerId),
            riskGroupOpenStake = dao.openStakeForRiskGroup(decision.riskGroupId),
            dailyRealizedLoss = dao.realizedLossBetween(nowMs - 24L * 60L * 60L * 1000L, nowMs),
            weeklyRealizedLoss = dao.realizedLossBetween(nowMs - 7L * 24L * 60L * 60L * 1000L, nowMs),
            consecutiveLosses = dao.recentBinarySettlements(BankrollRiskPolicy.MAX_CONSECUTIVE_LOSSES)
                .takeWhile { (it.netProfit ?: 0.0) < 0.0 }.size
        )
    }

    companion object {
        const val MAX_EXECUTION_QUOTE_AGE_MS = 30_000L
    }

    suspend fun analytics(): ManualExecutionAnalytics =
        ManualExecutionAnalyticsCalculator.calculate(
            dao.allExecutions(), dao.allDispositions(), dao.allLedgerEntries(), dao.learnerObservations()
        )

    suspend fun recent(limit: Int = 50): List<ManualExecutionRecord> =
        dao.recent(limit.coerceIn(1, 200))

    suspend fun openAccepted(): List<ManualExecutionRecord> = dao.openAccepted()

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
