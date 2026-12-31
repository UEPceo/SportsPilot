package com.sportspilot.app

import java.security.MessageDigest

sealed interface ManualExecutionResult {
    data class Accepted(val executionId: String, val netEv: Double, val slippageFraction: Double) : ManualExecutionResult
    data class Settled(val executionId: String, val netProfit: Double) : ManualExecutionResult
    data class Rejected(val reason: String) : ManualExecutionResult
}

object ManualExecutionPolicy {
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
            !minimumNetEv.isFinite() || minimumNetEv < 0.0 || probability <= 0.0
        ) return "invalid_execution_input"
        val requiredOdds = 1.0 + ((1.0 - probability) + minimumNetEv) /
            (probability * (1.0 - commissionRate))
        if (minimumOdds + 1e-9 < requiredOdds) return "minimum_price_below_edge_floor"
        if (acceptedOdds + 1e-9 < minimumOdds) return "accepted_price_below_minimum"
        if (acceptedStake > proposedStake + 1e-9) return "accepted_stake_exceeds_risk_authorization"
        val ev = probability * (acceptedOdds - 1.0) * (1.0 - commissionRate) - (1.0 - probability)
        if (!ev.isFinite()) return "invalid_execution_ev"
        return null
    }

    fun minimumOdds(probability: Double, commissionRate: Double = 0.0, minimumNetEv: Double = 0.02): Double {
        require(probability.isFinite() && probability > 0.0 && probability <= 1.0)
        require(commissionRate.isFinite() && commissionRate in 0.0..1.0)
        require(minimumNetEv.isFinite() && minimumNetEv >= 0.0)
        require(commissionRate < 1.0)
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
        val reason = ManualExecutionPolicy.evaluate(
            decision.modelProbability, decision.executableOdds, minimumAcceptableOdds,
            acceptedOdds, decision.stake, acceptedStake, commissionRate
        )
        if (reason != null) return ManualExecutionResult.Rejected(reason)
        if (dao.executionForDecision(decisionKey) != null)
            return ManualExecutionResult.Rejected("manual_execution_already_recorded")
        val ev = ManualExecutionPolicy.netEv(decision.modelProbability, acceptedOdds, commissionRate)
        val slippage = acceptedOdds / decision.executableOdds - 1.0
        val id = sha256("manual|$decisionKey")
        val record = ManualExecutionRecord(
            executionId = id, decisionKey = decisionKey, bookmakerId = decision.bookmakerId,
            eventId = decision.eventId, marketId = decision.marketId, selectionId = decision.selectionId,
            referenceOdds = decision.executableOdds, minimumAcceptableOdds = minimumAcceptableOdds,
            acceptedOdds = acceptedOdds, proposedStake = decision.stake, acceptedStake = acceptedStake,
            conservativeProbability = decision.modelProbability, commissionRate = commissionRate,
            minimumNetEv = 0.02, netEvAtAcceptedPrice = ev, slippageFraction = slippage, status = "accepted", createdAtMs = nowMs
        )
        val event = ManualExecutionEventRecord(
            eventId = sha256("$id|accepted|$nowMs"), executionId = id, eventType = "accepted",
            details = """{"acceptedOdds":$acceptedOdds,"acceptedStake":$acceptedStake,"netEv":$ev}""",
            createdAtMs = nowMs
        )
        return try {
            dao.insertAcceptedAtomically(record, event)
            ManualExecutionResult.Accepted(id, ev, slippage)
        } catch (_: Exception) {
            ManualExecutionResult.Rejected("manual_execution_persistence_or_duplicate_failure")
        }
    }

    suspend fun settle(
        executionId: String, outcome: String, resultSourceId: String, nowMs: Long
    ): ManualExecutionResult {
        if (executionId.isBlank() || resultSourceId.isBlank() || nowMs <= 0L)
            return ManualExecutionResult.Rejected("invalid_manual_settlement_identity")
        val current = dao.execution(executionId)
            ?: return ManualExecutionResult.Rejected("manual_execution_not_found")
        if (current.status != "accepted" || current.settledAtMs != null || nowMs <= current.createdAtMs)
            return ManualExecutionResult.Rejected("manual_execution_not_open")
        val gross = ManualExecutionPolicy.grossReturn(outcome, current.acceptedStake, current.acceptedOdds, current.commissionRate)
            ?: return ManualExecutionResult.Rejected("unsupported_settlement_outcome")
        val profit = gross - current.acceptedStake
        val event = ManualExecutionEventRecord(
            eventId = sha256("$executionId|settled|$nowMs"), executionId = executionId,
            eventType = "settled_$outcome", details = """{"grossReturn":$gross,"netProfit":$profit}""",
            createdAtMs = nowMs
        )
        return try {
            if (dao.settleAtomically(event, nowMs, outcome, gross, profit, resultSourceId.take(96))) {
                ManualExecutionResult.Settled(executionId, profit)
            } else ManualExecutionResult.Rejected("manual_settlement_invariant_failed")
        } catch (_: Exception) {
            ManualExecutionResult.Rejected("manual_settlement_persistence_failed")
        }
    }

    suspend fun recent(limit: Int = 50): List<ManualExecutionRecord> =
        dao.recent(limit.coerceIn(1, 200))

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
