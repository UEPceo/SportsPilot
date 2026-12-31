package com.sportspilot.app

import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.pow

enum class ReferenceSelection { HOME, DRAW, AWAY }

data class ReferenceOpportunity(
    val selection: ReferenceSelection,
    val modelProbability: Double,
    val marketFairProbability: Double,
    val referenceOdds: Double,
    val edge: Double,
    val referenceEv: Double,
    val status: String
)

data class ReferenceEventEvaluation(
    val providerEventId: String,
    val matched: Boolean,
    val reason: String?,
    val opportunities: List<ReferenceOpportunity>
)

/**
 * Research-only comparison of the football-data Poisson baseline with Pinnacle.
 * Pinnacle is a market reference, never an executable bookmaker quote.
 */
object ReferenceOpportunityEngine {
    fun evaluate(
        estimate: FootballDataMatchEstimate?,
        event: OddsApiReferenceEvent,
        nowMs: Long,
        maximumAgeMs: Long = 120_000L,
        maximumKickoffDifferenceMs: Long = 90L * 60L * 1_000L,
        minimumEdge: Double = 0.02,
        minimumReferenceEv: Double = 0.02
    ): ReferenceEventEvaluation {
        fun rejected(reason: String) = ReferenceEventEvaluation(
            event.providerEventId, false, reason, emptyList()
        )
        if (estimate == null) return rejected("insufficient_model_history")
        if (nowMs <= 0L || maximumAgeMs <= 0L || maximumKickoffDifferenceMs < 0L ||
            !minimumEdge.isFinite() || minimumEdge < 0.0 ||
            !minimumReferenceEv.isFinite()
        ) return rejected("invalid_policy")
        val kickoff = event.commenceAtMs ?: return rejected("missing_provider_kickoff")
        val updated = event.marketUpdatedAtMs ?: return rejected("missing_market_timestamp")
        if (kickoff <= nowMs || estimate.asOfMs > nowMs) return rejected("not_pre_match")
        if (updated > nowMs || nowMs - updated > maximumAgeMs) return rejected("stale_reference_quote")
        if (abs(kickoff - estimateKickoff(event, estimate)) > maximumKickoffDifferenceMs) {
            return rejected("kickoff_mismatch")
        }
        if (normalize(event.homeTeam) != normalize(estimate.homeTeamName) ||
            normalize(event.awayTeam) != normalize(estimate.awayTeamName)
        ) return rejected("team_identity_mismatch")

        val prices = mutableMapOf<ReferenceSelection, Double>()
        for (outcome in event.outcomes) {
            val selection = when {
                normalize(outcome.name) == normalize(event.homeTeam) -> ReferenceSelection.HOME
                normalize(outcome.name) == normalize(event.awayTeam) -> ReferenceSelection.AWAY
                normalize(outcome.name) in setOf("draw", "tie", "empate") -> ReferenceSelection.DRAW
                else -> null
            } ?: continue
            if (prices.put(selection, outcome.decimalOdds) != null) return rejected("duplicate_market_outcome")
        }
        if (prices.keys != ReferenceSelection.entries.toSet() ||
            prices.values.any { !it.isFinite() || it <= 1.0 }
        ) return rejected("incomplete_reference_market")

        val raw = ReferenceSelection.entries.map { 1.0 / prices.getValue(it) }
        val fair = powerDevig(raw) ?: return rejected("reference_devig_failed")
        val probabilities = listOf(estimate.homeProbability, estimate.drawProbability, estimate.awayProbability)
        if (probabilities.any { !it.isFinite() || it <= 0.0 || it >= 1.0 } ||
            kotlin.math.abs(probabilities.sum() - 1.0) > 1e-6
        ) return rejected("invalid_model_probabilities")

        val opportunities = ReferenceSelection.entries.mapIndexed { index, selection ->
            val modelP = probabilities[index]
            val marketP = fair[index]
            val odds = prices.getValue(selection)
            val edge = modelP - marketP
            val ev = modelP * odds - 1.0
            ReferenceOpportunity(
                selection, modelP, marketP, odds, edge, ev,
                if (edge >= minimumEdge && ev >= minimumReferenceEv) "research_candidate"
                else "below_research_threshold"
            )
        }.sortedByDescending { it.referenceEv }
        return ReferenceEventEvaluation(event.providerEventId, true, null, opportunities)
    }

    private fun estimateKickoff(event: OddsApiReferenceEvent, estimate: FootballDataMatchEstimate): Long =
        event.commenceAtMs ?: estimate.asOfMs

    private fun normalize(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "")
        .lowercase()
        .replace(Regex("[^a-z0-9]+"), " ")
        .trim()

    private fun powerDevig(raw: List<Double>): List<Double>? {
        if (raw.size != 3 || raw.any { !it.isFinite() || it <= 0.0 }) return null
        var low = 0.01
        var high = 20.0
        repeat(100) {
            val mid = (low + high) / 2.0
            if (raw.sumOf { it.pow(mid) } > 1.0) low = mid else high = mid
        }
        val values = raw.map { it.pow((low + high) / 2.0) }
        val sum = values.sum()
        if (!sum.isFinite() || sum <= 0.0) return null
        return values.map { it / sum }
    }
}
