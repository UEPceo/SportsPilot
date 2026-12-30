package com.sportspilot.app

/**
 * Resolves the prediction from the durable approved registry before invoking
 * Rust. Callers cannot inject a free-form probability or an eligibility boolean.
 * This remains an evaluation only: it does not reserve exposure or create a bet.
 */
data class RustRiskConfiguration(
    val bankroll: Double,
    val currentExposure: Double,
    val costsPerUnit: Double,
    val minimumNetEv: Double,
    val fractionalKelly: Double,
    val maxStakeFraction: Double,
    val minimumStake: Double,
    val maximumStake: Double,
    val maxTotalExposureFraction: Double
)

sealed interface GatewayResult {
    data class Evaluated(val response: RustEvaluationResponse) : GatewayResult
    data class Rejected(val reason: String) : GatewayResult
    data object NativeEngineUnavailable : GatewayResult
}

object RustEvaluationGateway {
    suspend fun evaluate(
        dao: SportsPilotDao,
        quote: CurrentQuoteRecord,
        sport: String,
        predictionId: String,
        risk: RustRiskConfiguration,
        nowMs: Long,
        maxQuoteAgeMs: Long
    ): GatewayResult {
        val quoteGate = PaperQuoteGate.evaluate(quote, nowMs, maxQuoteAgeMs)
        if (quoteGate !is PaperQuoteGateResult.Staged) {
            return GatewayResult.Rejected(
                (quoteGate as PaperQuoteGateResult.Rejected).reason
            )
        }
        val prediction = dao.eligiblePrediction(predictionId)
            ?: return GatewayResult.Rejected("prediction_or_model_not_approved")
        if (prediction.quoteKey != quote.quoteKey ||
            prediction.eventId != quote.fixtureId ||
            prediction.sportId != sport ||
            prediction.providerMarketId != quote.marketId ||
            prediction.selectionId != quote.selectionId ||
            prediction.createdAtMs > nowMs
        ) return GatewayResult.Rejected("prediction_quote_scope_mismatch")

        return try {
            val request = RustEvaluationRequest(
                eventId = prediction.eventId,
                sport = prediction.sportId,
                marketId = prediction.marketId,
                selectionId = prediction.selectionId,
                bookmakerId = prediction.bookmakerId,
                modelId = prediction.modelId,
                modelVersion = prediction.modelVersion,
                modelEligible = true,
                probability = prediction.probability,
                probabilityStandardError = prediction.standardError,
                uncertaintyZ = prediction.uncertaintyZ,
                decimalOdds = quote.decimalOdds,
                costsPerUnit = risk.costsPerUnit,
                quoteObservedAtMs = quote.lastSeenAtMs,
                nowMs = nowMs,
                maxQuoteAgeMs = maxQuoteAgeMs,
                minNetEv = risk.minimumNetEv,
                bankroll = risk.bankroll,
                currentExposure = risk.currentExposure,
                fractionalKelly = risk.fractionalKelly,
                maxStakeFraction = risk.maxStakeFraction,
                minStake = risk.minimumStake,
                maxStake = risk.maximumStake,
                maxTotalExposureFraction = risk.maxTotalExposureFraction,
                marketOpen = quote.isOpen
            )
            GatewayResult.Evaluated(
                RustEvaluationResponse.parse(RustEngine.evaluate(request.toJson()))
            )
        } catch (_: UnsatisfiedLinkError) {
            GatewayResult.NativeEngineUnavailable
        } catch (_: Exception) {
            GatewayResult.Rejected("rust_engine_evaluation_failed")
        }
    }
}
