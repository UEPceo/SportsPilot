package com.sportspilot.app

import kotlin.math.abs
import kotlin.math.pow

/**
 * Auditable pre-match 1X2 opportunity evaluator.
 *
 * It deliberately does not create stake sizes or promote models. The caller must
 * provide a model-registry eligibility decision and a complete, fresh independent
 * reference book. All probabilities are decimal fractions.
 */
enum class OneXTwoSelection { HOME, DRAW, AWAY }

data class OneXTwoBook(
    val sourceId: String,
    val homeOdds: Double,
    val drawOdds: Double,
    val awayOdds: Double,
    val observedAtMs: Long,
    val receivedAtMs: Long,
    val referenceEligible: Boolean
)

data class OneXTwoOpportunityInput(
    val eventId: String,
    val homeTeam: String,
    val awayTeam: String,
    val kickoffAtMs: Long,
    val asOfMs: Long,
    val modelId: String,
    val modelVersion: String,
    val modelApproved: Boolean,
    val trainingMatches: Int,
    val homeVenueMatches: Int,
    val awayVenueMatches: Int,
    val homeProbability: Double,
    val drawProbability: Double,
    val awayProbability: Double,
    val standardError: Double,
    val uncertaintyZ: Double,
    val executableOdds: Map<OneXTwoSelection, Double>,
    val executableObservedAtMs: Long,
    val executableReceivedAtMs: Long,
    val referenceBooks: List<OneXTwoBook>,
    val costsPerUnit: Double,
    val minimumNetEv: Double,
    val minimumEdge: Double,
    val maximumQuoteAgeMs: Long,
    val minimumReferenceBooks: Int = 2,
    val minimumTrainingMatches: Int = 80
)

data class OneXTwoOpportunity(
    val selection: OneXTwoSelection,
    val modelProbability: Double,
    val conservativeProbability: Double,
    val marketFairProbability: Double,
    val executableOdds: Double,
    val fairOdds: Double,
    val edge: Double,
    val grossEv: Double,
    val netEv: Double,
    val referenceBookCount: Int,
    val quoteAgeMs: Long,
    val approvedRecommendation: Boolean,
    val reasonCodes: List<String>
)

data class OneXTwoEvaluation(
    val eventId: String,
    val modelId: String,
    val modelVersion: String,
    val evaluatedAtMs: Long,
    val opportunities: List<OneXTwoOpportunity>,
    val rejectedReason: String?
)

object OneXTwoOpportunityEngine {
    fun evaluate(input: OneXTwoOpportunityInput): OneXTwoEvaluation {
        fun rejected(reason: String) = OneXTwoEvaluation(
            input.eventId, input.modelId, input.modelVersion, input.asOfMs, emptyList(), reason
        )
        if (input.eventId.isBlank() || input.homeTeam.isBlank() || input.awayTeam.isBlank() ||
            input.homeTeam == input.awayTeam || input.modelId.isBlank() || input.modelVersion.isBlank()
        ) return rejected("invalid_identity")
        if (input.asOfMs <= 0L || input.kickoffAtMs <= input.asOfMs) return rejected("not_pre_match")
        if (input.trainingMatches < input.minimumTrainingMatches ||
            input.homeVenueMatches <= 0 || input.awayVenueMatches <= 0
        ) return rejected("insufficient_model_history")
        val model = listOf(input.homeProbability, input.drawProbability, input.awayProbability)
        if (model.any { !it.isFinite() || it <= 0.0 || it >= 1.0 } ||
            abs(model.sum() - 1.0) > 1e-6
        ) return rejected("invalid_model_probabilities")
        if (!input.standardError.isFinite() || input.standardError < 0.0 ||
            !input.uncertaintyZ.isFinite() || input.uncertaintyZ < 0.0 ||
            !input.costsPerUnit.isFinite() || input.costsPerUnit < 0.0 ||
            !input.minimumNetEv.isFinite() || !input.minimumEdge.isFinite() ||
            input.maximumQuoteAgeMs <= 0L
        ) return rejected("invalid_policy")
        if (input.executableOdds.keys != OneXTwoSelection.entries.toSet()) return rejected("incomplete_executable_market")
        if (input.executableOdds.values.any { !it.isFinite() || it <= 1.0 }) return rejected("invalid_executable_odds")
        if (input.executableObservedAtMs > input.asOfMs ||
            input.executableReceivedAtMs > input.asOfMs ||
            input.executableReceivedAtMs < input.executableObservedAtMs
        ) return rejected("invalid_executable_quote_time")
        val executableAge = input.asOfMs - input.executableReceivedAtMs
        if (executableAge > input.maximumQuoteAgeMs) return rejected("stale_executable_quote")

        val validBooks = input.referenceBooks
            .filter { it.referenceEligible && it.sourceId.isNotBlank() &&
                it.sourceId != "bwin" && it.observedAtMs <= input.asOfMs &&
                it.receivedAtMs <= input.asOfMs && it.receivedAtMs >= it.observedAtMs &&
                input.asOfMs - it.receivedAtMs <= input.maximumQuoteAgeMs &&
                listOf(it.homeOdds, it.drawOdds, it.awayOdds).all { odd -> odd.isFinite() && odd > 1.0 }
            }
            .distinctBy { it.sourceId }
        if (validBooks.size < input.minimumReferenceBooks) return rejected("insufficient_independent_reference_books")

        val fairBooks = validBooks.map { book ->
            powerDevig(listOf(1.0 / book.homeOdds, 1.0 / book.drawOdds, 1.0 / book.awayOdds))
                ?: return rejected("reference_devig_failed")
        }
        val market = OneXTwoSelection.entries.map { selection ->
            val index = selection.ordinal
            fairBooks.map { it[index] }.sorted().let { values ->
                if (values.size % 2 == 1) values[values.size / 2]
                else (values[values.size / 2 - 1] + values[values.size / 2]) / 2.0
            }
        }
        val marketTotal = market.sum()
        if (!marketTotal.isFinite() || marketTotal <= 0.0) return rejected("invalid_market_consensus")
        val normalizedMarket = market.map { it / marketTotal }
        val modelValues = listOf(input.homeProbability, input.drawProbability, input.awayProbability)

        val opportunities = OneXTwoSelection.entries.map { selection ->
            val index = selection.ordinal
            val p = modelValues[index]
            val conservative = (p - input.uncertaintyZ * input.standardError).coerceIn(0.001, 0.999)
            val odds = input.executableOdds.getValue(selection)
            val fairProbability = normalizedMarket[index]
            val edge = conservative - fairProbability
            val grossEv = conservative * (odds - 1.0) - (1.0 - conservative)
            val netEv = grossEv - input.costsPerUnit
            val reasons = mutableListOf<String>()
            if (!input.modelApproved) reasons += "model_not_approved"
            if (edge < input.minimumEdge) reasons += "edge_below_threshold"
            if (netEv < input.minimumNetEv) reasons += "net_ev_below_threshold"
            OneXTwoOpportunity(
                selection, p, conservative, fairProbability, odds,
                1.0 / fairProbability, edge, grossEv, netEv, validBooks.size,
                executableAge, input.modelApproved && reasons.isEmpty(), reasons
            )
        }.sortedByDescending { it.netEv }

        return OneXTwoEvaluation(
            input.eventId, input.modelId, input.modelVersion, input.asOfMs,
            opportunities, null
        )
    }

    /** Power-method de-vig: solve sum(rawProbability^k) = 1 by bisection. */
    private fun powerDevig(raw: List<Double>): List<Double>? {
        if (raw.size != 3 || raw.any { !it.isFinite() || it <= 0.0 }) return null
        var low = 0.01
        var high = 20.0
        repeat(100) {
            val mid = (low + high) / 2.0
            val sum = raw.sumOf { it.pow(mid) }
            if (sum > 1.0) low = mid else high = mid
        }
        val exponent = (low + high) / 2.0
        val values = raw.map { it.pow(exponent) }
        val total = values.sum()
        if (!total.isFinite() || total <= 0.0) return null
        return values.map { it / total }
    }
}
