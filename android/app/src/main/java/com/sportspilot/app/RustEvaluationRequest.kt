package com.sportspilot.app

import org.json.JSONArray
import org.json.JSONObject

data class RustMarketQuoteInput(
    val sourceId: String, val eventId: String, val marketKey: String, val selectionKey: String,
    val decimalOdds: Double, val observedAtMs: Long, val receivedAtMs: Long,
    val available: Boolean, val referenceEligible: Boolean = false, val isExchange: Boolean = false, val commissionRate: Double = 0.0
) {
    fun toJson(): JSONObject = JSONObject()
        .put("source_id", sourceId).put("event_id", eventId).put("market_key", marketKey)
        .put("selection_key", selectionKey).put("decimal_odds", decimalOdds)
        .put("observed_at_ms", observedAtMs).put("received_at_ms", receivedAtMs)
        .put("available", available).put("reference_eligible", referenceEligible).put("is_exchange", isExchange).put("commission_rate", commissionRate)
}

/** Wire contract mirrored by engine/sportspilot-core/src/ffi.rs. All timestamps are epoch milliseconds. */
data class RustEvaluationRequest(
    val eventId: String, val sport: String, val marketId: String, val selectionId: String,
    val bookmakerId: String, val modelId: String, val modelVersion: String, val modelEligible: Boolean,
    val probability: Double, val probabilityStandardError: Double, val uncertaintyZ: Double,
    val decimalOdds: Double, val expectedOdds: Double, val costsPerUnit: Double,
    val quoteObservedAtMs: Long, val nowMs: Long, val maxQuoteAgeMs: Long,
    val requestLatencyMs: Long, val maxRequestLatencyMs: Long, val maxPriceDeterioration: Double,
    val minimumMarketEdge: Double, val maximumReferenceDispersion: Double, val devigMethod: String,
    val marketQuotes: List<RustMarketQuoteInput>, val minNetEv: Double,
    val bankroll: Double, val currentExposure: Double, val fractionalKelly: Double,
    val maxStakeFraction: Double, val minStake: Double, val maxStake: Double,
    val maxTotalExposureFraction: Double, val marketOpen: Boolean,
    val consecutiveLosses: Int, val intradayDrawdown: Double, val weeklyDrawdown: Double,
    val feedErrorRate: Double, val balanceDiscrepancy: Double,
    val maxConsecutiveLosses: Int, val maxIntradayDrawdown: Double,
    val maxWeeklyDrawdown: Double, val maxFeedErrorRate: Double, val maxBalanceDiscrepancy: Double
) {
    fun toJson(): String = JSONObject()
        .put("event_id", eventId).put("sport", sport).put("market_id", marketId)
        .put("selection_id", selectionId).put("bookmaker_id", bookmakerId)
        .put("model_id", modelId).put("model_version", modelVersion).put("model_eligible", modelEligible)
        .put("probability", probability).put("probability_standard_error", probabilityStandardError)
        .put("uncertainty_z", uncertaintyZ).put("decimal_odds", decimalOdds)
        .put("expected_odds", expectedOdds).put("costs_per_unit", costsPerUnit)
        .put("quote_observed_at_ms", quoteObservedAtMs).put("now_ms", nowMs)
        .put("max_quote_age_ms", maxQuoteAgeMs).put("request_latency_ms", requestLatencyMs)
        .put("max_request_latency_ms", maxRequestLatencyMs).put("max_price_deterioration", maxPriceDeterioration)
        .put("minimum_market_edge", minimumMarketEdge).put("maximum_reference_dispersion", maximumReferenceDispersion)
        .put("devig_method", devigMethod)
        .put("market_quotes", JSONArray().apply { marketQuotes.forEach { put(it.toJson()) } })
        .put("min_net_ev", minNetEv).put("bankroll", bankroll).put("current_exposure", currentExposure)
        .put("fractional_kelly", fractionalKelly).put("max_stake_fraction", maxStakeFraction)
        .put("min_stake", minStake).put("max_stake", maxStake)
        .put("max_total_exposure_fraction", maxTotalExposureFraction).put("market_open", marketOpen)
        .put("consecutive_losses", consecutiveLosses).put("intraday_drawdown", intradayDrawdown)
        .put("weekly_drawdown", weeklyDrawdown).put("feed_error_rate", feedErrorRate)
        .put("balance_discrepancy", balanceDiscrepancy).put("max_consecutive_losses", maxConsecutiveLosses)
        .put("max_intraday_drawdown", maxIntradayDrawdown).put("max_weekly_drawdown", maxWeeklyDrawdown)
        .put("max_feed_error_rate", maxFeedErrorRate).put("max_balance_discrepancy", maxBalanceDiscrepancy)
        .toString()
}

data class RustEvaluationResponse(
    val status: String, val reason: String?, val conservativeProbability: Double?,
    val fairProbability: Double?, val marketEdge: Double?, val referenceSourceCount: Int?,
    val referenceDispersion: Double?, val netEv: Double?, val quoteAgeMs: Long?, val stake: Double?
) {
    companion object {
        fun parse(json: String): RustEvaluationResponse {
            val value = JSONObject(json)
            return RustEvaluationResponse(
                status=value.optString("status", "error"),
                reason=value.optString("reason").takeIf { it.isNotBlank() },
                conservativeProbability=value.optionalDouble("conservative_probability"),
                fairProbability=value.optionalDouble("fair_probability"),
                marketEdge=value.optionalDouble("market_edge"),
                referenceSourceCount=if (value.isNull("reference_source_count")) null else value.optInt("reference_source_count"),
                referenceDispersion=value.optionalDouble("reference_dispersion"),
                netEv=value.optionalDouble("net_ev"), quoteAgeMs=value.optionalLong("quote_age_ms"),
                stake=value.optionalDouble("stake")
            )
        }
        private fun JSONObject.optionalDouble(key: String): Double? =
            if (isNull(key) || !has(key)) null else optDouble(key).takeIf { it.isFinite() }
        private fun JSONObject.optionalLong(key: String): Long? =
            if (isNull(key) || !has(key)) null else optLong(key)
    }
}
