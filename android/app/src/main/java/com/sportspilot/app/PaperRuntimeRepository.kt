package com.sportspilot.app

import java.security.MessageDigest

sealed interface PaperReservationResult {
    data class Recorded(val idempotencyKey: String) : PaperReservationResult
    data class Rejected(val reason: String) : PaperReservationResult
}

class PaperRuntimeRepository(private val dao: SportsPilotDao) {
    suspend fun initialize(initialBankroll: Double, nowMs: Long): Boolean {
        if (!initialBankroll.isFinite() || initialBankroll <= 0.0 || nowMs <= 0L) return false
        dao.initializePaperRuntime(
            PaperRuntimeAccountRecord(initialBankroll = initialBankroll, bankrollBalance = initialBankroll,
                totalExposure = 0.0, updatedAtMs = nowMs),
            PaperCircuitStateRecord(isTripped = false, reason = "", updatedAtMs = nowMs, rearmedAtMs = null)
        )
        return dao.paperAccount("primary") != null && dao.paperCircuit("primary") != null
    }

    suspend fun reserve(
        prediction: PredictionRecord,
        quote: CurrentQuoteRecord,
        response: RustEvaluationResponse,
        riskGroupId: String,
        limits: PaperReservationLimits,
        nowMs: Long,
        quoteToPreflightLatencyMs: Long
    ): PaperReservationResult {
        if (response.status != "approved") return PaperReservationResult.Rejected("rust_pipeline_not_approved")
        val stake = response.stake ?: return PaperReservationResult.Rejected("missing_approved_stake")
        val fairProbability = response.fairProbability ?: return PaperReservationResult.Rejected("missing_market_reference")
        val modelProbability = response.conservativeProbability
            ?: return PaperReservationResult.Rejected("missing_conservative_probability")
        val marketEdge = response.marketEdge ?: return PaperReservationResult.Rejected("missing_market_edge")
        val netEv = response.netEv ?: return PaperReservationResult.Rejected("missing_net_ev")
        if (riskGroupId.isBlank() || nowMs <= 0L || quoteToPreflightLatencyMs < 0L ||
            !stake.isFinite() || stake <= 0.0 || !fairProbability.isFinite() ||
            !modelProbability.isFinite() || !marketEdge.isFinite() || !netEv.isFinite()
        ) return PaperReservationResult.Rejected("invalid_paper_reservation_evidence")
        val key = sha256(listOf(prediction.predictionId, quote.quoteKey, quote.lastSeenAtMs,
            quote.decimalOdds, prediction.modelId, prediction.modelVersion).joinToString("|"))
        val decision = PaperDecisionRecord(
            idempotencyKey = key, predictionId = prediction.predictionId, quoteKey = quote.quoteKey,
            eventId = prediction.eventId, sportId = prediction.sportId, marketId = prediction.marketId,
            selectionId = prediction.selectionId, bookmakerId = prediction.bookmakerId,
            riskGroupId = riskGroupId, fairProbability = fairProbability,
            modelProbability = modelProbability, marketEdge = marketEdge,
            executableOdds = quote.decimalOdds, netEv = netEv, stake = stake,
            quoteAgeMs = response.quoteAgeMs ?: return PaperReservationResult.Rejected("missing_quote_age"),
            quoteToPreflightLatencyMs = quoteToPreflightLatencyMs, status = "open", createdAtMs = nowMs
        )
        val ledger = PaperLedgerEntryRecord(
            entryId = sha256("$key|stake-entry"), idempotencyKey = "$key:stake",
            betId = key, kind = "stake_debit", amount = stake, createdAtMs = nowMs
        )
        return try {
            if (dao.recordPaperDecisionAtomically(decision, ledger, limits)) {
                PaperReservationResult.Recorded(key)
            } else {
                PaperReservationResult.Rejected("paper_reservation_blocked_or_duplicate")
            }
        } catch (_: Exception) {
            PaperReservationResult.Rejected("paper_transaction_failed")
        }
    }

    suspend fun trip(reason: String, nowMs: Long): Boolean {
        if (reason.isBlank() || nowMs <= 0L) return false
        return dao.tripPaperCircuit("primary", reason, nowMs) == 1
    }

    /** Explicit operator action only; the worker must never call this automatically. */
    suspend fun manuallyRearm(nowMs: Long): Boolean =
        nowMs > 0L && dao.manuallyRearmPaperCircuit("primary", nowMs) == 1

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
