package com.sportspilot.app

data class OddsReferenceEvaluationResult(
    val pipeline: OddsReferencePipelineResult,
    val gateway: GatewayResult,
    val reason: String?
)

/**
 * Closes the live-data-to-engine path for one already approved prediction:
 * external reference collection -> canonical Bwin event/market mapping ->
 * Rust value/edge/execution/risk gates -> atomic internal reservation.
 *
 * It never places a bookmaker bet. Reference quotes remain in memory because
 * The Odds API data-retention rights have not been independently verified.
 */
object OddsReferenceEvaluationCoordinator {
    suspend fun evaluateAndRecord(
        dao: SportsPilotDao,
        paperRepository: PaperRuntimeRepository,
        client: TheOddsApiClient,
        sportKey: String,
        bwinSportId: String,
        quote: CurrentQuoteRecord,
        sport: String,
        predictionId: String,
        risk: RustRiskConfiguration,
        policy: RustMarketPolicy,
        reservationLimits: PaperReservationLimits,
        riskGroupId: String,
        nowMs: Long,
        maxQuoteAgeMs: Long,
        referenceDelayVerified: Boolean = false,
        approvedFixedOddsBookmakers: Set<String> = emptySet()
    ): OddsReferenceEvaluationResult {
        val pipeline = try {
            OddsReferencePipeline(dao).collect(
                client = client,
                sportKey = sportKey,
                bwinSportId = bwinSportId,
                nowMs = nowMs,
                maxReferenceAgeMs = maxQuoteAgeMs,
                pinnacleAndBookmakerDelayVerified = referenceDelayVerified,
                approvedFixedOddsBookmakers = approvedFixedOddsBookmakers
            )
        } catch (_: Exception) {
            val empty = OddsReferencePipelineResult(
                fetchedMarkets = 0,
                matchedProviderMarkets = 0,
                unmatchedEvents = 0,
                ambiguousEvents = 0,
                incompleteMarkets = 0,
                independentReferenceSources = 0,
                referenceEligible = false,
                quotes = emptyList(),
                reason = "reference_provider_or_mapping_failure"
            )
            return OddsReferenceEvaluationResult(
                pipeline = empty,
                gateway = GatewayResult.Rejected("reference_provider_or_mapping_failure"),
                reason = empty.reason
            )
        }

        if (!pipeline.referenceEligible) {
            val reason = pipeline.reason ?: "reference_market_not_eligible"
            return OddsReferenceEvaluationResult(
                pipeline, GatewayResult.Rejected(reason), reason
            )
        }

        val targetQuotes = pipeline.quotes.filter {
            it.eventId == quote.fixtureId && it.marketKey == quote.marketId && it.referenceEligible
        }
        val targetSources = targetQuotes.map { it.sourceId }.distinct()
        val targetOutcomes = targetQuotes.map { it.selectionKey }.distinct()
        if (targetSources.size < 2 || targetOutcomes.size != 3) {
            val reason = "target_event_has_insufficient_independent_reference_coverage"
            return OddsReferenceEvaluationResult(
                pipeline, GatewayResult.Rejected(reason), reason
            )
        }

        val gateway = RustEvaluationGateway.evaluateAndRecord(
            dao = dao,
            paperRepository = paperRepository,
            quote = quote,
            sport = sport,
            predictionId = predictionId,
            risk = risk,
            policy = policy,
            reservationLimits = reservationLimits,
            riskGroupId = riskGroupId,
            nowMs = nowMs,
            maxQuoteAgeMs = maxQuoteAgeMs,
            additionalMarketQuotes = targetQuotes
        )
        return OddsReferenceEvaluationResult(
            pipeline = pipeline,
            gateway = gateway,
            reason = (gateway as? GatewayResult.Rejected)?.reason
        )
    }
}
