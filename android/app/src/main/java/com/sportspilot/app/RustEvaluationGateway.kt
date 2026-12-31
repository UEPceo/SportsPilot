package com.sportspilot.app

data class RustRiskConfiguration(
    val costsPerUnit: Double,
    val minimumNetEv: Double,
    val fractionalKelly: Double,
    val maxStakeFraction: Double,
    val minimumStake: Double,
    val maximumStake: Double,
    val maxTotalExposureFraction: Double
)
data class RustMarketPolicy(
    val expectedOdds: Double,
    val devigMethod: String = "power",
    val minimumMarketEdge: Double,
    val maximumReferenceDispersion: Double,
    val maxPriceDeterioration: Double,
    val maxRequestLatencyMs: Long,
    val maxConsecutiveLosses: Int,
    val maxIntradayDrawdown: Double,
    val maxWeeklyDrawdown: Double,
    val maxFeedErrorRate: Double,
    val maxBalanceDiscrepancy: Double,
    val consecutiveLosses: Int,
    val intradayDrawdown: Double,
    val weeklyDrawdown: Double,
    val feedErrorRate: Double,
    val balanceDiscrepancy: Double
)
sealed interface GatewayResult {
    data class Recorded(val response: RustEvaluationResponse, val idempotencyKey: String) : GatewayResult
    data class Rejected(val reason: String) : GatewayResult
    data object NativeEngineUnavailable : GatewayResult
}
object RustEvaluationGateway {
    suspend fun evaluateAndRecord(
        dao: SportsPilotDao,
        paperRepository: PaperRuntimeRepository,
        quote: CurrentQuoteRecord,
        sport: String,
        predictionId: String,
        risk: RustRiskConfiguration,
        policy: RustMarketPolicy,
        reservationLimits: PaperReservationLimits,
        riskGroupId: String,
        nowMs: Long,
        maxQuoteAgeMs: Long,
        additionalMarketQuotes: List<RustMarketQuoteInput> = emptyList()
    ): GatewayResult {
        val startedAtMs = System.currentTimeMillis()
        val quoteGate = PaperQuoteGate.evaluate(quote, nowMs, maxQuoteAgeMs)
        if (quoteGate !is PaperQuoteGateResult.Staged) {
            return GatewayResult.Rejected((quoteGate as PaperQuoteGateResult.Rejected).reason)
        }
        val prediction = dao.eligiblePrediction(predictionId)
            ?: return GatewayResult.Rejected("prediction_or_model_not_approved")
        if (prediction.quoteKey != quote.quoteKey || prediction.eventId != quote.fixtureId ||
            prediction.sportId != sport || prediction.providerMarketId != quote.marketId ||
            prediction.selectionId != quote.selectionId || prediction.createdAtMs > nowMs
        ) return GatewayResult.Rejected("prediction_quote_scope_mismatch")
        val account = dao.paperAccount("primary")
            ?: return GatewayResult.Rejected("paper_account_not_initialized")
        val circuit = dao.paperCircuit("primary")
            ?: return GatewayResult.Rejected("paper_circuit_not_initialized")
        if (circuit.isTripped) return GatewayResult.Rejected("circuit_breaker_persistently_tripped")

        return try {
            val snapshots = dao.marketSnapshots(
                quote.fixtureId, quote.marketId, nowMs - maxQuoteAgeMs
            )
            val storedMarketQuotes = snapshots.map { snapshot ->
                RustMarketQuoteInput(
                    sourceId = snapshot.sourceId,
                    eventId = snapshot.fixtureId,
                    marketKey = snapshot.marketId,
                    selectionKey = snapshot.selectionId,
                    decimalOdds = snapshot.decimalOdds,
                    observedAtMs = snapshot.providerTimestampMs ?: snapshot.receivedAtMs,
                    receivedAtMs = snapshot.receivedAtMs,
                    available = true,
                    referenceEligible = snapshot.referenceEligible
                )
            }
            // Transient provider quotes enter the same Rust market-reference gate but are
            // deliberately not written to Room while provider retention terms remain unverified.
            val marketQuotes = storedMarketQuotes + additionalMarketQuotes.filter {
                it.eventId == quote.fixtureId && it.marketKey == quote.marketId
            }
            val requestLatencyMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
            val request = RustEvaluationRequest(
                eventId = prediction.eventId, sport = prediction.sportId,
                marketId = prediction.providerMarketId, selectionId = prediction.selectionId,
                bookmakerId = prediction.bookmakerId, modelId = prediction.modelId,
                modelVersion = prediction.modelVersion, modelEligible = true,
                probability = prediction.probability, probabilityStandardError = prediction.standardError,
                uncertaintyZ = prediction.uncertaintyZ, decimalOdds = quote.decimalOdds,
                expectedOdds = policy.expectedOdds, costsPerUnit = risk.costsPerUnit,
                quoteObservedAtMs = quote.lastSeenAtMs, nowMs = nowMs,
                maxQuoteAgeMs = maxQuoteAgeMs, requestLatencyMs = requestLatencyMs,
                maxRequestLatencyMs = policy.maxRequestLatencyMs,
                maxPriceDeterioration = policy.maxPriceDeterioration,
                minimumMarketEdge = policy.minimumMarketEdge,
                maximumReferenceDispersion = policy.maximumReferenceDispersion,
                devigMethod = policy.devigMethod, marketQuotes = marketQuotes,
                minNetEv = risk.minimumNetEv, bankroll = account.bankrollBalance,
                currentExposure = account.totalExposure, fractionalKelly = risk.fractionalKelly,
                maxStakeFraction = risk.maxStakeFraction, minStake = risk.minimumStake,
                maxStake = risk.maximumStake, maxTotalExposureFraction = risk.maxTotalExposureFraction,
                marketOpen = quote.isOpen, consecutiveLosses = policy.consecutiveLosses,
                intradayDrawdown = policy.intradayDrawdown, weeklyDrawdown = policy.weeklyDrawdown,
                feedErrorRate = policy.feedErrorRate, balanceDiscrepancy = policy.balanceDiscrepancy,
                maxConsecutiveLosses = policy.maxConsecutiveLosses,
                maxIntradayDrawdown = policy.maxIntradayDrawdown,
                maxWeeklyDrawdown = policy.maxWeeklyDrawdown, maxFeedErrorRate = policy.maxFeedErrorRate,
                maxBalanceDiscrepancy = policy.maxBalanceDiscrepancy
            )
            val response = RustEvaluationResponse.parse(RustEngine.evaluate(request.toJson()))
            if (response.status != "approved") {
                return GatewayResult.Rejected(response.reason ?: "rust_pipeline_rejected")
            }
            val elapsedMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
            when (val stored = paperRepository.reserve(
                prediction, quote, response, riskGroupId, reservationLimits, nowMs, elapsedMs
            )) {
                is PaperReservationResult.Recorded -> GatewayResult.Recorded(response, stored.idempotencyKey)
                is PaperReservationResult.Rejected -> GatewayResult.Rejected(stored.reason)
            }
        } catch (_: UnsatisfiedLinkError) {
            GatewayResult.NativeEngineUnavailable
        } catch (_: Exception) {
            GatewayResult.Rejected("paper_pipeline_failed_closed")
        }
    }
}
