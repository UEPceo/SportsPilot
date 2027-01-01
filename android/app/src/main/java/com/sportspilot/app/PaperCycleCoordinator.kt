package com.sportspilot.app

/**
 * Orchestration boundary for candidate evaluation, verified settlement and
 * post-mutation reconciliation. All risk and bankroll policy is explicit input.
 */
class PaperCycleCoordinator(
    private val dao: SportsPilotDao,
    private val paper: PaperRuntimeRepository,
    private val errors: ErrorTraceRepository,
    private val reconciliation: PaperReconciliationRepository
) {
    suspend fun evaluateCandidate(
        quote: CurrentQuoteRecord, sport: String, predictionId: String,
        risk: RustRiskConfiguration, policy: RustMarketPolicy,
        limits: PaperReservationLimits, riskGroupId: String, nowMs: Long, maxQuoteAgeMs: Long
    ): GatewayResult {
        val correlation = "paper-" + predictionId + "-" + nowMs
        return try {
            val result = RustEvaluationGateway.evaluateAndRecord(
                dao, paper, quote, sport, predictionId, risk, policy, limits,
                riskGroupId, nowMs, maxQuoteAgeMs
            )
            when (result) {
                GatewayResult.NativeEngineUnavailable -> errors.record(
                    "paper_runtime", "evaluate_candidate", "native_engine_unavailable",
                    "critical", false, "Rust native engine could not be loaded.", nowMs, correlation
                )
                is GatewayResult.Recorded -> reconciliation.reconcile(System.currentTimeMillis())
                is GatewayResult.Rejected -> Unit
            }
            result
        } catch (error: Exception) {
            errors.record(
                "paper_runtime", "evaluate_candidate", "paper_cycle_unhandled", "error", true,
                "PAPER candidate processing failed: " + error.javaClass.simpleName,
                nowMs, correlation, ErrorTraceRepository.stackDigest(error)
            )
            GatewayResult.Rejected("paper_cycle_failed_closed")
        }
    }

    suspend fun evaluateCandidateWithOddsReference(
        client: TheOddsApiClient,
        sportKey: String,
        bwinSportId: String,
        quote: CurrentQuoteRecord,
        sport: String,
        predictionId: String,
        risk: RustRiskConfiguration,
        policy: RustMarketPolicy,
        limits: PaperReservationLimits,
        riskGroupId: String,
        nowMs: Long,
        maxQuoteAgeMs: Long,
        referenceDelayVerified: Boolean = false,
        approvedFixedOddsBookmakers: Set<String> = emptySet()
    ): OddsReferenceEvaluationResult {
        val correlation = "odds-reference-" + predictionId + "-" + nowMs
        return try {
            val result = OddsReferenceEvaluationCoordinator.evaluateAndRecord(
                dao = dao,
                paperRepository = paper,
                client = client,
                sportKey = sportKey,
                bwinSportId = bwinSportId,
                quote = quote,
                sport = sport,
                predictionId = predictionId,
                risk = risk,
                policy = policy,
                reservationLimits = limits,
                riskGroupId = riskGroupId,
                nowMs = nowMs,
                maxQuoteAgeMs = maxQuoteAgeMs,
                referenceDelayVerified = referenceDelayVerified,
                approvedFixedOddsBookmakers = approvedFixedOddsBookmakers
            )
            when (val gateway = result.gateway) {
                GatewayResult.NativeEngineUnavailable -> errors.record(
                    "market_edge_pipeline", "evaluate_candidate", "native_engine_unavailable",
                    "critical", false, "Rust native engine could not be loaded.", nowMs, correlation
                )
                is GatewayResult.Recorded -> reconciliation.reconcile(System.currentTimeMillis())
                is GatewayResult.Rejected -> if (gateway.reason.contains("failure")) {
                    errors.record(
                        "market_edge_pipeline", "evaluate_candidate", "reference_pipeline_failed",
                        "warning", true, "External reference evaluation failed closed.",
                        nowMs, correlation
                    )
                }
            }
            result
        } catch (error: Exception) {
            errors.record(
                "market_edge_pipeline", "evaluate_candidate", "reference_pipeline_unhandled",
                "error", true, "Reference pipeline failed: " + error.javaClass.simpleName,
                nowMs, correlation, ErrorTraceRepository.stackDigest(error)
            )
            val empty = OddsReferencePipelineResult(
                fetchedMarkets = 0, matchedProviderMarkets = 0, unmatchedEvents = 0,
                ambiguousEvents = 0, incompleteMarkets = 0, independentReferenceSources = 0,
                referenceEligible = false, quotes = emptyList(),
                reason = "reference_pipeline_failed_closed"
            )
            OddsReferenceEvaluationResult(
                empty, GatewayResult.Rejected("reference_pipeline_failed_closed"),
                "reference_pipeline_failed_closed"
            )
        }
    }

    suspend fun settleVerifiedResult(
        decisionKey: String, outcome: String, nowMs: Long, resultSourceId: String
    ): PaperSettlementResult {
        if (resultSourceId.isBlank()) return PaperSettlementResult.Rejected("missing_result_source")
        val result = paper.settle(decisionKey, outcome, nowMs, resultSourceId)
        if (result is PaperSettlementResult.Rejected) {
            errors.record(
                "paper_settlement", "settle_verified_result", "paper_settlement_rejected",
                "warning", false, "Settlement rejected by an invariant or input gate.",
                nowMs, "settlement-" + decisionKey + "-" + nowMs,
                contextJson = "{}"
            )
        } else {
            reconciliation.reconcile(nowMs)
        }
        return result
    }
}
