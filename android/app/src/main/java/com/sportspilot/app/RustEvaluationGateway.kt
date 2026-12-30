package com.sportspilot.app

/**
 * Application-level adapter: freshness is checked locally, then all value and
 * stake sizing decisions are delegated to Rust. It never creates a PAPER bet.
 */
data class ValidatedPrediction(
    val modelId: String,
    val modelVersion: String,
    val eligible: Boolean,
    val probability: Double,
    val standardError: Double,
    val uncertaintyZ: Double
)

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
    fun evaluate(
        quote: CurrentQuoteRecord,
        sport: String,
        prediction: ValidatedPrediction,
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
        if (!prediction.eligible) return GatewayResult.Rejected("model_not_eligible")
        return try {
            val request = RustEvaluationRequest(
                eventId = quote.fixtureId,
                sport = sport,
                marketId = quote.marketId,
                selectionId = quote.selectionId,
                bookmakerId = "bwin",
                modelId = prediction.modelId,
                modelVersion = prediction.modelVersion,
                modelEligible = prediction.eligible,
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
            GatewayResult.Evaluated(RustEvaluationResponse.parse(RustEngine.evaluate(request.toJson())))
        } catch (_: UnsatisfiedLinkError) {
            GatewayResult.NativeEngineUnavailable
        } catch (_: Exception) {
            GatewayResult.Rejected("rust_engine_evaluation_failed")
        }
    }
}
