package com.sportspilot.app

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import org.json.JSONObject
import java.security.MessageDigest

@Entity(tableName = "in_play_event_states", indices = [Index(value = ["eventId", "eventSequence"], unique = true), Index("observedAtMs")])
data class InPlayEventStateRecord(
    @PrimaryKey val stateEvidenceId: String,
    val eventId: String,
    val sportId: String,
    val sourceId: String,
    val sourceEventId: String,
    val eventSequence: Long,
    val observedAtMs: Long,
    val receivedAtMs: Long,
    val phase: String,
    val minute: Int?,
    val homeScore: Int?,
    val awayScore: Int?,
    val homeRedCards: Int?,
    val awayRedCards: Int?,
    val evidenceJson: String
)

@Entity(
    tableName = "in_play_predictions",
    indices = [Index(value = ["positionId", "eventSequence"], unique = true)],
    foreignKeys = [
        ForeignKey(entity = ModelRegistryRecord::class, parentColumns = ["modelId", "modelVersion"], childColumns = ["modelId", "modelVersion"], onDelete = ForeignKey.NO_ACTION),
        ForeignKey(entity = InPlayEventStateRecord::class, parentColumns = ["stateEvidenceId"], childColumns = ["stateEvidenceId"], onDelete = ForeignKey.NO_ACTION)
    ]
)
data class InPlayPredictionRecord(
    @PrimaryKey val predictionId: String,
    val positionId: String,
    val eventId: String,
    val sportId: String,
    val marketId: String,
    val selectionId: String,
    val modelId: String,
    val modelVersion: String,
    val eventSequence: Long,
    val stateEvidenceId: String,
    val probability: Double,
    val standardError: Double,
    val predictedAtMs: Long
)

@Entity(tableName = "in_play_decisions", indices = [Index(value = ["eventId", "createdAtMs"])])
data class InPlayDecisionRecord(
    @PrimaryKey val idempotencyKey: String,
    val positionId: String,
    val eventId: String,
    val eventSequence: Long,
    val stateEvidenceId: String,
    val predictionId: String,
    val modelId: String,
    val modelVersion: String,
    val actionJson: String,
    val createdAtMs: Long
)

data class InPlayEventStateInput(
    val eventId: String, val sportId: String, val sourceId: String, val sourceEventId: String,
    val observedAtMs: Long, val receivedAtMs: Long, val phase: String,
    val minute: Int?, val homeScore: Int?, val awayScore: Int?, val homeRedCards: Int?,
    val awayRedCards: Int?, val evidenceJson: String
)

sealed interface InPlayIngestResult {
    data class Stored(val stateEvidenceId: String) : InPlayIngestResult
    data class Rejected(val reason: String) : InPlayIngestResult
    data object Duplicate : InPlayIngestResult
}

/** Provider-neutral boundary. A provider adapter must map documented fields and sequence numbers. */
class InPlayEventStateRepository(private val dao: SportsPilotDao) {
    suspend fun ingest(input: InPlayEventStateInput): InPlayIngestResult {
        if (input.eventId.isBlank() || input.sportId.isBlank() || input.sourceId.isBlank() ||
            input.sourceEventId.isBlank() || input.observedAtMs <= 0L ||
            input.receivedAtMs < input.observedAtMs || (input.minute != null && input.minute !in 0..300) ||
            (input.homeScore != null && input.homeScore !in 0..99) || (input.awayScore != null && input.awayScore !in 0..99) ||
            (input.homeRedCards != null && input.homeRedCards !in 0..10) || (input.awayRedCards != null && input.awayRedCards !in 0..10) ||
            input.phase !in setOf("first_half", "half_time", "second_half", "extra_time", "in_progress", "break", "finished", "suspended") ||
            runCatching { JSONObject(input.evidenceJson) }.isFailure
        ) return InPlayIngestResult.Rejected("invalid_event_state")
        val stateId = digest(listOf(input.eventId, input.sportId, input.sourceId, input.sourceEventId,
            input.phase, input.minute.toString(), input.homeScore.toString(), input.awayScore.toString(), input.homeRedCards.toString(),
            input.awayRedCards.toString(), input.evidenceJson).joinToString("|"))
        val record = InPlayEventStateRecord(
            stateEvidenceId = stateId, eventId = input.eventId, sportId = input.sportId,
            sourceId = input.sourceId, sourceEventId = input.sourceEventId,
            eventSequence = 1L, observedAtMs = input.observedAtMs,
            receivedAtMs = input.receivedAtMs, phase = input.phase, minute = input.minute,
            homeScore = input.homeScore, awayScore = input.awayScore,
            homeRedCards = input.homeRedCards, awayRedCards = input.awayRedCards,
            evidenceJson = input.evidenceJson
        )
        return try {
            val inserted = dao.insertNextInPlayState(record)
            if (inserted == -2L) InPlayIngestResult.Rejected("out_of_order_event_state")
            else if (inserted == -1L) {
                val existing = dao.inPlayEventState(input.eventId, input.eventSequence)
                if (existing?.stateEvidenceId == stateId) InPlayIngestResult.Duplicate
                else InPlayIngestResult.Rejected("conflicting_event_sequence")
            } else InPlayIngestResult.Stored(stateId)
        } catch (_: Exception) {
            InPlayIngestResult.Rejected("event_state_persistence_failed")
        }
    }

    private fun digest(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}

/** Only approved modelKind=in_play versions can write probabilities for a specific event sequence. */
class InPlayPredictionRepository(private val dao: SportsPilotDao) {
    suspend fun store(record: InPlayPredictionRecord): Boolean =
        try { dao.insertInPlayPredictionIfEligible(record) } catch (_: Exception) { false }
}

data class InPlayManagementPolicy(
    val maxSnapshotAgeMs: Long,
    val maxModelAgeMs: Long,
    val uncertaintyZ: Double,
    val minAdditionalNetEv: Double,
    val minAdditionalStake: Double,
    val maxAdditionalStake: Double,
    val maxAdditionalBankrollFraction: Double,
    val fractionalKelly: Double,
    val maxTotalExposure: Double,
    val maxEventExposure: Double,
    val maxSportExposure: Double,
    val maxMarketExposure: Double,
    val maxBookmakerExposure: Double,
    val maxRiskGroupExposure: Double,
    val closeAdvantage: Double,
    val costsPerUnit: Double
)

sealed interface InPlayEvaluationResult {
    data class Evaluated(val decisionsPersisted: Int) : InPlayEvaluationResult
    data class Rejected(val reason: String) : InPlayEvaluationResult
}

/**
 * Persists Rust recommendations against open PAPER positions. It never mutates
 * stakes, cashes out or settles positions. Those require separate atomic execution paths.
 */
class InPlayPositionManagementRepository(private val dao: SportsPilotDao) {
    suspend fun evaluateOpenPositions(eventId: String, nowMs: Long, policy: InPlayManagementPolicy): InPlayEvaluationResult {
        if (eventId.isBlank() || nowMs <= 0L || policy.maxSnapshotAgeMs < 0L || policy.maxModelAgeMs < 0L ||
            !policy.uncertaintyZ.isFinite() || policy.uncertaintyZ < 0.0 ||
            !policy.minAdditionalNetEv.isFinite() || policy.minAdditionalNetEv < 0.0 ||
            !policy.minAdditionalStake.isFinite() || policy.minAdditionalStake < 0.0 ||
            !policy.maxAdditionalStake.isFinite() || policy.maxAdditionalStake < 0.0 ||
            !policy.maxAdditionalBankrollFraction.isFinite() || policy.maxAdditionalBankrollFraction !in 0.0..1.0 ||
            !policy.fractionalKelly.isFinite() || policy.fractionalKelly !in 0.0..1.0 ||
            !policy.maxTotalExposure.isFinite() || policy.maxTotalExposure < 0.0 ||
            !policy.maxEventExposure.isFinite() || policy.maxEventExposure < 0.0 ||
            !policy.maxSportExposure.isFinite() || policy.maxSportExposure < 0.0 ||
            !policy.maxMarketExposure.isFinite() || policy.maxMarketExposure < 0.0 ||
            !policy.maxBookmakerExposure.isFinite() || policy.maxBookmakerExposure < 0.0 ||
            !policy.maxRiskGroupExposure.isFinite() || policy.maxRiskGroupExposure < 0.0 ||
            !policy.closeAdvantage.isFinite() || policy.closeAdvantage < 0.0 ||
            !policy.costsPerUnit.isFinite() || policy.costsPerUnit !in 0.0..1.0
        ) return InPlayEvaluationResult.Rejected("invalid_in_play_management_policy")
        val state = dao.latestInPlayEventState(eventId)
            ?: return InPlayEvaluationResult.Rejected("event_state_unavailable")
        val positions = dao.openPaperPositions(eventId)
        if (positions.isEmpty()) return InPlayEvaluationResult.Evaluated(0)
        val account = dao.paperAccount("primary")
            ?: return InPlayEvaluationResult.Rejected("paper_account_not_initialized")

        var persisted = 0
        for (position in positions) {
            val prediction = dao.inPlayPrediction(position.idempotencyKey, state.eventSequence) ?: continue
            if (prediction.stateEvidenceId != state.stateEvidenceId || prediction.eventId != position.eventId ||
                prediction.sportId != position.sportId || prediction.marketId != position.marketId ||
                prediction.selectionId != position.selectionId) continue
            val quote = dao.inPlayCurrentQuote(position.quoteKey) ?: continue
            val stateAge = nowMs - state.observedAtMs
            val quoteAge = nowMs - quote.lastSeenAtMs
            val modelAge = nowMs - prediction.predictedAtMs
            if (stateAge < 0L || quoteAge < 0L || modelAge < 0L) continue
            val remainingTotal = (policy.maxTotalExposure - account.totalExposure).coerceAtLeast(0.0)
            val remainingEvent = (policy.maxEventExposure - (dao.paperExposure("event", eventId)?.amount ?: 0.0)).coerceAtLeast(0.0)
            val remainingSport = (policy.maxSportExposure - (dao.paperExposure("sport", position.sportId)?.amount ?: 0.0)).coerceAtLeast(0.0)
            val remainingMarket = (policy.maxMarketExposure - (dao.paperExposure("market", position.marketId)?.amount ?: 0.0)).coerceAtLeast(0.0)
            val remainingBookmaker = (policy.maxBookmakerExposure - (dao.paperExposure("bookmaker", position.bookmakerId)?.amount ?: 0.0)).coerceAtLeast(0.0)
            val remainingRiskGroup = (policy.maxRiskGroupExposure - (dao.paperExposure("risk_group", position.riskGroupId)?.amount ?: 0.0)).coerceAtLeast(0.0)
            val request = JSONObject().apply {
                put("position", JSONObject().apply {
                    put("position_id", position.idempotencyKey)
                    put("original_stake", position.stake)
                    put("potential_return", position.stake * position.executableOdds)
                    put("cashout_available", false)
                    put("cashout_value", 0.0)
                    put("additional_stake_already_added", 0.0)
                })
                put("snapshot", JSONObject().apply {
                    put("event_sequence", state.eventSequence)
                    put("observed_at_ms", state.observedAtMs)
                    put("now_ms", nowMs)
                    put("phase", state.phase)
                    put("minute", state.minute ?: JSONObject.NULL)
                    put("home_score", state.homeScore ?: JSONObject.NULL)
                    put("away_score", state.awayScore ?: JSONObject.NULL)
                    put("home_red_cards", state.homeRedCards ?: JSONObject.NULL)
                    put("away_red_cards", state.awayRedCards ?: JSONObject.NULL)
                    put("updated_probability", prediction.probability)
                    put("probability_standard_error", prediction.standardError)
                    put("decimal_odds_now", quote.decimalOdds)
                    put("costs_per_unit", policy.costsPerUnit)
                    put("quote_age_ms", quoteAge)
                    put("model_age_ms", modelAge)
                    put("feed_healthy", true)
                    put("market_open", quote.isOpen)
                    put("state_evidence_id", state.stateEvidenceId)
                })
                put("policy", JSONObject().apply {
                    put("max_snapshot_age_ms", policy.maxSnapshotAgeMs)
                    put("max_model_age_ms", policy.maxModelAgeMs)
                    put("uncertainty_z", policy.uncertaintyZ)
                    put("min_additional_net_ev", policy.minAdditionalNetEv)
                    put("min_additional_stake", policy.minAdditionalStake)
                    put("max_additional_stake", policy.maxAdditionalStake)
                    put("max_additional_bankroll_fraction", policy.maxAdditionalBankrollFraction)
                    put("available_bankroll", account.bankrollBalance)
                    put("fractional_kelly", policy.fractionalKelly)
                    put("remaining_total_risk_capacity", remainingTotal)
                    put("remaining_event_risk_capacity", remainingEvent)
                    put("remaining_sport_risk_capacity", remainingSport)
                    put("remaining_market_risk_capacity", remainingMarket)
                    put("remaining_bookmaker_risk_capacity", remainingBookmaker)
                    put("remaining_risk_group_capacity", remainingRiskGroup)
                    put("close_advantage", policy.closeAdvantage)
                })
            }
            val response = runCatching { JSONObject(RustEngine.evaluateInPlay(request.toString())) }.getOrNull()
                ?: continue
            if (response.has("error") || response.optString("position_id") != position.idempotencyKey ||
                response.optLong("event_sequence", -1L) != state.eventSequence ||
                response.optString("state_evidence_id") != state.stateEvidenceId) continue
            val key = digest(position.idempotencyKey + "|" + state.eventSequence + "|" +
                state.stateEvidenceId + "|" + prediction.predictionId + "|" + quote.lastSeenAtMs)
            val record = InPlayDecisionRecord(
                idempotencyKey = key, positionId = position.idempotencyKey, eventId = eventId,
                eventSequence = state.eventSequence, stateEvidenceId = state.stateEvidenceId,
                predictionId = prediction.predictionId, modelId = prediction.modelId,
                modelVersion = prediction.modelVersion, actionJson = response.toString(), createdAtMs = nowMs
            )
            if (dao.insertInPlayDecision(record) != -1L) persisted++
        }
        return InPlayEvaluationResult.Evaluated(persisted)
    }

    private fun digest(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}

/** Provider adapters feed normalized state here; only validated in-play models may emit probabilities. */
interface InPlayProbabilityModel {
    suspend fun predict(
        position: PaperDecisionRecord,
        state: InPlayEventStateRecord,
        currentQuote: CurrentQuoteRecord
    ): InPlayPredictionRecord?
}

class InPlayMonitorCoordinator(
    private val dao: SportsPilotDao,
    private val states: InPlayEventStateRepository,
    private val predictions: InPlayPredictionRepository,
    private val positions: InPlayPositionManagementRepository
) {
    suspend fun onEventState(
        input: InPlayEventStateInput,
        nowMs: Long,
        policy: InPlayManagementPolicy,
        model: InPlayProbabilityModel
    ): InPlayEvaluationResult {
        when (val ingest = states.ingest(input)) {
            is InPlayIngestResult.Rejected -> return InPlayEvaluationResult.Rejected(ingest.reason)
            is InPlayIngestResult.Stored, InPlayIngestResult.Duplicate -> Unit
        }
        val state = dao.latestInPlayEventState(input.eventId)
            ?: return InPlayEvaluationResult.Rejected("persisted_event_state_missing")
        for (position in dao.openPaperPositions(input.eventId)) {
            val quote = dao.inPlayCurrentQuote(position.quoteKey) ?: continue
            val prediction = try { model.predict(position, state, quote) } catch (_: Exception) { null } ?: continue
            if (prediction.positionId != position.idempotencyKey ||
                prediction.eventId != state.eventId || prediction.eventSequence != state.eventSequence ||
                prediction.stateEvidenceId != state.stateEvidenceId) continue
            predictions.store(prediction)
        }
        return positions.evaluateOpenPositions(input.eventId, nowMs, policy)
    }
}
