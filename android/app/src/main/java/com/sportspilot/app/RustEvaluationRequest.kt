package com.sportspilot.app

import org.json.JSONObject

/**
 * Versioned wire contract mirrored by engine/sportspilot-core/src/ffi.rs.
 * Keep field names and units identical; timestamps are Unix epoch milliseconds.
 */
data class RustEvaluationRequest(
    val eventId: String,
    val sport: String,
    val marketId: String,
    val selectionId: String,
    val bookmakerId: String,
    val modelId: String,
    val modelVersion: String,
    val modelEligible: Boolean,
    val probability: Double,
    val probabilityStandardError: Double,
    val uncertaintyZ: Double,
    val decimalOdds: Double,
    val costsPerUnit: Double,
    val quoteObservedAtMs: Long,
    val nowMs: Long,
    val maxQuoteAgeMs: Long,
    val minNetEv: Double,
    val bankroll: Double,
    val currentExposure: Double,
    val fractionalKelly: Double,
    val maxStakeFraction: Double,
    val minStake: Double,
    val maxStake: Double,
    val maxTotalExposureFraction: Double,
    val marketOpen: Boolean
) {
    fun toJson(): String = JSONObject()
        .put("event_id", eventId)
        .put("sport", sport)
        .put("market_id", marketId)
        .put("selection_id", selectionId)
        .put("bookmaker_id", bookmakerId)
        .put("model_id", modelId)
        .put("model_version", modelVersion)
        .put("model_eligible", modelEligible)
        .put("probability", probability)
        .put("probability_standard_error", probabilityStandardError)
        .put("uncertainty_z", uncertaintyZ)
        .put("decimal_odds", decimalOdds)
        .put("costs_per_unit", costsPerUnit)
        .put("quote_observed_at_ms", quoteObservedAtMs)
        .put("now_ms", nowMs)
        .put("max_quote_age_ms", maxQuoteAgeMs)
        .put("min_net_ev", minNetEv)
        .put("bankroll", bankroll)
        .put("current_exposure", currentExposure)
        .put("fractional_kelly", fractionalKelly)
        .put("max_stake_fraction", maxStakeFraction)
        .put("min_stake", minStake)
        .put("max_stake", maxStake)
        .put("max_total_exposure_fraction", maxTotalExposureFraction)
        .put("market_open", marketOpen)
        .toString()
}

data class RustEvaluationResponse(
    val status: String,
    val reason: String?,
    val conservativeProbability: Double?,
    val netEv: Double?,
    val quoteAgeMs: Long?,
    val stake: Double?
) {
    companion object {
        fun parse(json: String): RustEvaluationResponse {
            val value = JSONObject(json)
            return RustEvaluationResponse(
                status = value.optString("status", "error"),
                reason = value.optString("reason").takeIf { it.isNotBlank() },
                conservativeProbability = value.optionalDouble("conservative_probability"),
                netEv = value.optionalDouble("net_ev"),
                quoteAgeMs = value.optionalLong("quote_age_ms"),
                stake = value.optionalDouble("stake")
            )
        }

        private fun JSONObject.optionalDouble(key: String): Double? =
            if (isNull(key) || !has(key)) null else optDouble(key).takeIf { it.isFinite() }

        private fun JSONObject.optionalLong(key: String): Long? =
            if (isNull(key) || !has(key)) null else optLong(key)
    }
}
