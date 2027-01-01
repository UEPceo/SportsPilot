package com.sportspilot.app

import kotlin.math.abs
import kotlin.math.pow

data class ReferenceConsensusEvaluation(
    val providerEventId: String,
    val matched: Boolean,
    val reason: String?,
    val sourceCount: Int,
    val sourceNames: List<String>,
    val opportunities: List<ReferenceOpportunity>
)

/**
 * Builds a cross-book 1X2 reference from distinct bookmaker prices returned by
 * The Odds API. It is still one aggregator/vendor feed, not two independent
 * data vendors, and results are research-only until a model is approved.
 */
object ReferenceConsensusEngine {
    fun evaluate(
        estimate: FootballDataMatchEstimate?,
        events: List<OddsApiReferenceEvent>,
        targetKickoffAtMs: Long,
        nowMs: Long,
        minimumSources: Int = 2,
        maximumAgeMs: Long = 120_000L,
        maximumTimestampSkewMs: Long = 30_000L,
        maximumKickoffDifferenceMs: Long = 90L * 60L * 1_000L,
        minimumEdge: Double = 0.02,
        minimumReferenceEv: Double = 0.02
    ): ReferenceConsensusEvaluation {
        fun rejected(reason: String, sources: List<String> = emptyList()) =
            ReferenceConsensusEvaluation("", false, reason, sources.size, sources, emptyList())
        if (estimate == null) return rejected("insufficient_model_history")
        require(minimumSources >= 2 && maximumAgeMs > 0L && maximumTimestampSkewMs >= 0L)
        if (nowMs <= 0L || targetKickoffAtMs <= nowMs || estimate.asOfMs > nowMs) {
            return rejected("invalid_or_non_prematch_time")
        }
        val candidates = events.filter { event ->
            event.commenceAtMs != null && event.commenceAtMs > nowMs &&
                abs(event.commenceAtMs - targetKickoffAtMs) <= maximumKickoffDifferenceMs &&
                ReferenceIdentity.same(event.homeTeam, estimate.homeTeamName) &&
                ReferenceIdentity.same(event.awayTeam, estimate.awayTeamName)
        }
        if (candidates.isEmpty()) return rejected("no_exact_provider_event_match")
        if (candidates.map { it.providerEventId }.distinct().size != 1) {
            return rejected("ambiguous_provider_event_match")
        }
        val grouped = candidates.groupBy { it.bookmakerKey.lowercase() }
        val valid = mutableListOf<Pair<String, Map<ReferenceSelection, Double>>>()
        for ((bookmaker, rows) in grouped) {
            if (bookmaker.isBlank() || rows.size != 1) continue
            val row = rows.single()
            val updated = row.marketUpdatedAtMs ?: continue
            if (updated > nowMs || nowMs - updated > maximumAgeMs) continue
            val kickoff = row.commenceAtMs ?: continue
            if (kickoff <= nowMs || abs(kickoff - targetKickoffAtMs) > maximumKickoffDifferenceMs) continue
            val prices = mutableMapOf<ReferenceSelection, Double>()
            for (outcome in row.outcomes) {
                val selection = when {
                    ReferenceIdentity.same(outcome.name, row.homeTeam) -> ReferenceSelection.HOME
                    ReferenceIdentity.same(outcome.name, row.awayTeam) -> ReferenceSelection.AWAY
                    outcome.name.trim().equals("draw", true) ||
                        outcome.name.trim().equals("tie", true) ||
                        outcome.name.trim().equals("empate", true) -> ReferenceSelection.DRAW
                    else -> null
                } ?: continue
                if (!outcome.decimalOdds.isFinite() || outcome.decimalOdds <= 1.0 ||
                    prices.put(selection, outcome.decimalOdds) != null) {
                    prices.clear()
                    break
                }
            }
            if (prices.keys == ReferenceSelection.entries.toSet()) valid += bookmaker to prices
        }
        val sources = valid.map { it.first }.distinct().sorted()
        if (sources.size < minimumSources) {
            return rejected("fewer_than_${minimumSources}_fresh_complete_bookmakers", sources)
        }
        val timestamps = candidates.filter { it.bookmakerKey.lowercase() in sources }
            .mapNotNull { it.marketUpdatedAtMs }
        val minimumTimestamp = timestamps.minOrNull()
            ?: return rejected("missing_reference_timestamp", sources)
        val maximumTimestamp = timestamps.maxOrNull()
            ?: return rejected("missing_reference_timestamp", sources)
        if (maximumTimestamp - minimumTimestamp > maximumTimestampSkewMs) {
            return rejected("reference_timestamp_skew_exceeded", sources)
        }
        val modelProbabilities = listOf(
            estimate.homeProbability, estimate.drawProbability, estimate.awayProbability
        )
        if (modelProbabilities.any { !it.isFinite() || it <= 0.0 || it >= 1.0 } ||
            kotlin.math.abs(modelProbabilities.sum() - 1.0) > 1e-6) {
            return rejected("invalid_model_probabilities", sources)
        }
        val fairBySource = valid.map { (_, prices) -> devig(prices) ?: return rejected("reference_devig_failed", sources) }
        val opportunities = ReferenceSelection.entries.mapIndexed { index, selection ->
            val fairValues = fairBySource.map { it[index] }.sorted()
            val marketFair = median(fairValues)
            val bestOdds = valid.maxOf { it.second.getValue(selection) }
            val modelP = modelProbabilities[index]
            val edge = modelP - marketFair
            val ev = modelP * bestOdds - 1.0
            ReferenceOpportunity(
                selection, modelP, marketFair, bestOdds, edge, ev,
                if (edge >= minimumEdge && ev >= minimumReferenceEv) "research_candidate"
                else "below_research_threshold"
            )
        }.sortedByDescending { it.referenceEv }
        return ReferenceConsensusEvaluation(
            candidates.first().providerEventId, true, null, sources.size, sources, opportunities
        )
    }

    private fun devig(prices: Map<ReferenceSelection, Double>): List<Double>? {
        val raw = ReferenceSelection.entries.map { 1.0 / prices.getValue(it) }
        if (raw.any { !it.isFinite() || it <= 0.0 }) return null
        var low = 0.01
        var high = 20.0
        repeat(100) {
            val mid = (low + high) / 2.0
            if (raw.sumOf { it.pow(mid) } > 1.0) low = mid else high = mid
        }
        val power = (low + high) / 2.0
        val fair = raw.map { it.pow(power) }
        val total = fair.sum()
        if (!total.isFinite() || total <= 0.0) return null
        return fair.map { it / total }
    }

    private fun median(sorted: List<Double>): Double =
        if (sorted.size % 2 == 1) sorted[sorted.size / 2]
        else (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2.0
}

private object ReferenceIdentity {
    fun same(left: String, right: String): Boolean =
        OddsReferenceIdentity.normalized(left) == OddsReferenceIdentity.normalized(right)
}
