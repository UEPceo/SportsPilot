package com.sportspilot.app

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Immutable model identity plus explicitly reviewed out-of-sample evidence.
 * Status transitions are controlled by ModelRegistryRepository; model versions
 * are never silently overwritten or auto-promoted by the learner.
 */
@Entity(
    tableName = "model_registry",
    primaryKeys = ["modelId", "modelVersion"],
    indices = [Index(value = ["sportId", "marketId", "status"])]
)
data class ModelRegistryRecord(
    val modelId: String,
    val modelVersion: String,
    val sportId: String,
    val marketId: String,
    val status: String,
    val trainedThroughMs: Long,
    val oosStartMs: Long,
    val oosEndMs: Long,
    val oosSampleCount: Int,
    val brierScore: Double,
    val expectedCalibrationError: Double,
    val netYieldLower95: Double,
    val validationReportSha256: String,
    val validationReportJson: String,
    val registeredAtMs: Long,
    val approvedAtMs: Long?,
    val revokedAtMs: Long?,
    @ColumnInfo(defaultValue = "'pre_match'") val modelKind: String = "pre_match"
)

@Entity(
    tableName = "feature_snapshots",
    indices = [Index(value = ["eventId", "sportId", "marketId"]), Index(value = ["asOfMs"])]
)
data class FeatureSnapshotRecord(
    @PrimaryKey val snapshotSha256: String,
    val eventId: String,
    val sportId: String,
    val marketId: String,
    val asOfMs: Long,
    val capturedAtMs: Long,
    val sourceIdsJson: String,
    val featuresJson: String
)

@Entity(
    tableName = "predictions",
    foreignKeys = [
        ForeignKey(
            entity = ModelRegistryRecord::class,
            parentColumns = ["modelId", "modelVersion"],
            childColumns = ["modelId", "modelVersion"],
            onDelete = ForeignKey.NO_ACTION
        ),
        ForeignKey(
            entity = FeatureSnapshotRecord::class,
            parentColumns = ["snapshotSha256"],
            childColumns = ["featureSnapshotSha256"],
            onDelete = ForeignKey.NO_ACTION
        )
    ],
    indices = [
        Index(value = ["eventId", "marketId"]),
        Index(value = ["modelId", "modelVersion"]),
        Index(value = ["quoteKey"]),
        Index(value = ["featureSnapshotSha256"]),
        Index(value = ["createdAtMs"])
    ]
)
data class PredictionRecord(
    @PrimaryKey val predictionId: String,
    val eventId: String,
    val sportId: String,
    val marketId: String,
    val providerMarketId: String,
    val selectionId: String,
    val bookmakerId: String,
    val modelId: String,
    val modelVersion: String,
    val probability: Double,
    val standardError: Double,
    val uncertaintyZ: Double,
    val featureSnapshotSha256: String,
    val createdAtMs: Long,
    val quoteKey: String
)

class FeatureSnapshotRepository(
    private val dao: SportsPilotDao,
    private val clock: () -> Long = System::currentTimeMillis
) {
    suspend fun store(snapshot: FeatureSnapshotRecord): Boolean {
        if (snapshot.eventId.isBlank() || snapshot.sportId.isBlank() ||
            snapshot.marketId.isBlank() || snapshot.asOfMs <= 0L ||
            snapshot.capturedAtMs < snapshot.asOfMs || snapshot.capturedAtMs > clock()
        ) return false
        val validSources = runCatching { JSONArray(snapshot.sourceIdsJson).length() > 0 }.getOrDefault(false)
        val validFeatures = runCatching { JSONObject(snapshot.featuresJson).length() > 0 }.getOrDefault(false)
        if (!validSources || !validFeatures) return false
        if (snapshot.snapshotSha256 != digest(snapshot)) return false
        return try {
            dao.insertFeatureSnapshot(snapshot)
            dao.featureSnapshot(snapshot.snapshotSha256) == snapshot
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        internal fun digest(snapshot: FeatureSnapshotRecord): String {
            val canonical = listOf(
                snapshot.eventId,
                snapshot.sportId,
                snapshot.marketId,
                snapshot.asOfMs.toString(),
                snapshot.capturedAtMs.toString(),
                snapshot.sourceIdsJson,
                snapshot.featuresJson
            ).joinToString("") { "${it.length}:$it" }
            return MessageDigest.getInstance("SHA-256")
                .digest(canonical.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        }
    }
}

data class ModelApprovalPolicy(
    val minimumOosSamples: Int = 500,
    val maximumBrierScore: Double = 0.24,
    val maximumEce: Double = 0.05,
    val minimumOosWindowMs: Long = 30L * 24L * 60L * 60L * 1000L
)

sealed interface ModelRegistryResult {
    data object Registered : ModelRegistryResult
    data object Approved : ModelRegistryResult
    data object Revoked : ModelRegistryResult
    data class Rejected(val reason: String) : ModelRegistryResult
}

class ModelRegistryRepository(
    private val dao: SportsPilotDao,
    private val clock: () -> Long = System::currentTimeMillis
) {
    suspend fun registerCandidate(record: ModelRegistryRecord): ModelRegistryResult {
        val now = clock()
        if (record.modelId.isBlank() || record.modelVersion.isBlank() ||
            record.sportId.isBlank() || record.marketId.isBlank()
        ) return ModelRegistryResult.Rejected("missing_model_identity")
        if (record.modelKind !in setOf(MODEL_KIND_PRE_MATCH, MODEL_KIND_IN_PLAY)) return ModelRegistryResult.Rejected("invalid_model_kind")
        if (record.status != STATUS_CANDIDATE || record.approvedAtMs != null ||
            record.revokedAtMs != null
        ) return ModelRegistryResult.Rejected("candidate_must_start_unapproved")
        if (record.registeredAtMs <= 0L || record.registeredAtMs > now ||
            record.trainedThroughMs <= 0L || record.trainedThroughMs > record.registeredAtMs
        ) return ModelRegistryResult.Rejected("invalid_model_timestamps")
        if (!record.brierScore.isFinite() || !record.expectedCalibrationError.isFinite() ||
            !record.netYieldLower95.isFinite()
        ) return ModelRegistryResult.Rejected("invalid_validation_metrics")
        val validReport = runCatching { JSONObject(record.validationReportJson) }.isSuccess
        if (!validReport || !SHA256.matches(record.validationReportSha256) ||
            validationReportDigest(record.validationReportJson) != record.validationReportSha256
        ) return ModelRegistryResult.Rejected("invalid_validation_report_integrity")
        return try {
            dao.insertModel(record)
            ModelRegistryResult.Registered
        } catch (_: Exception) {
            ModelRegistryResult.Rejected("model_version_already_registered")
        }
    }

    /**
     * Promotion is an explicit operator action, never an automatic learner side
     * effect. Evidence must be genuinely out-of-sample and net-positive at the
     * lower 95% confidence bound after all recorded costs.
     */
    suspend fun approve(
        modelId: String,
        modelVersion: String,
        policy: ModelApprovalPolicy = ModelApprovalPolicy()
    ): ModelRegistryResult {
        val model = dao.model(modelId, modelVersion)
            ?: return ModelRegistryResult.Rejected("model_not_found")
        val now = clock()
        if (model.status != STATUS_CANDIDATE) {
            return ModelRegistryResult.Rejected("model_not_candidate")
        }
        ModelApprovalPolicyEvaluator.rejectionReason(model, policy, now)?.let {
            return ModelRegistryResult.Rejected(it)
        }
        return if (dao.approveCandidate(modelId, modelVersion, now) == 1) {
            ModelRegistryResult.Approved
        } else {
            ModelRegistryResult.Rejected("model_state_changed")
        }
    }

    suspend fun revoke(modelId: String, modelVersion: String): ModelRegistryResult {
        val changed = dao.revokeApproved(modelId, modelVersion, clock())
        return if (changed == 1) ModelRegistryResult.Revoked
        else ModelRegistryResult.Rejected("model_not_approved")
    }

    companion object {
        const val MODEL_KIND_PRE_MATCH = "pre_match"
        const val MODEL_KIND_IN_PLAY = "in_play"
        const val STATUS_CANDIDATE = "candidate"
        const val STATUS_APPROVED = "approved"
        const val STATUS_REVOKED = "revoked"
        private val SHA256 = Regex("^[a-f0-9]{64}$")

        fun validationReportDigest(reportJson: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest(reportJson.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}

internal object ModelApprovalPolicyEvaluator {
    fun rejectionReason(
        model: ModelRegistryRecord,
        policy: ModelApprovalPolicy,
        nowMs: Long
    ): String? {
        if (model.status != ModelRegistryRepository.STATUS_CANDIDATE) return "model_not_candidate"
        if (policy.minimumOosSamples <= 0 || policy.minimumOosWindowMs <= 0L ||
            !policy.maximumBrierScore.isFinite() || policy.maximumBrierScore !in 0.0..1.0 ||
            !policy.maximumEce.isFinite() || policy.maximumEce !in 0.0..1.0
        ) return "invalid_approval_policy"
        if (model.oosStartMs <= model.trainedThroughMs ||
            model.oosEndMs <= model.oosStartMs || model.oosEndMs > nowMs ||
            model.oosEndMs - model.oosStartMs < policy.minimumOosWindowMs
        ) return "invalid_oos_window"
        if (model.oosSampleCount < policy.minimumOosSamples) return "insufficient_oos_samples"
        if (!model.brierScore.isFinite() || !model.expectedCalibrationError.isFinite() ||
            model.brierScore !in 0.0..1.0 || model.expectedCalibrationError !in 0.0..1.0
        ) return "invalid_calibration_metrics"
        if (model.brierScore > policy.maximumBrierScore ||
            model.expectedCalibrationError > policy.maximumEce
        ) return "calibration_gate_failed"
        if (!model.netYieldLower95.isFinite() || model.netYieldLower95 <= 0.0) {
            return "net_yield_not_positive_at_95pct"
        }
        val validReport = runCatching { JSONObject(model.validationReportJson) }.isSuccess
        if (!validReport || !Regex("^[a-f0-9]{64}$").matches(model.validationReportSha256) ||
            ModelRegistryRepository.validationReportDigest(model.validationReportJson) != model.validationReportSha256
        ) return "invalid_validation_report_integrity"
        return null
    }
}

sealed interface PredictionPersistenceResult {
    data object Stored : PredictionPersistenceResult
    data class Rejected(val reason: String) : PredictionPersistenceResult
}

class PredictionRepository(
    private val dao: SportsPilotDao,
    private val clock: () -> Long = System::currentTimeMillis
) {
    suspend fun store(prediction: PredictionRecord): PredictionPersistenceResult {
        if (prediction.predictionId.isBlank() || prediction.eventId.isBlank() ||
            prediction.sportId.isBlank() || prediction.marketId.isBlank() ||
            prediction.providerMarketId.isBlank() || prediction.selectionId.isBlank() ||
            prediction.bookmakerId.isBlank() ||
            prediction.modelId.isBlank() || prediction.modelVersion.isBlank() ||
            prediction.quoteKey.isBlank()
        ) return PredictionPersistenceResult.Rejected("missing_prediction_identity")
        if (!prediction.probability.isFinite() || prediction.probability <= 0.0 ||
            prediction.probability >= 1.0 || !prediction.standardError.isFinite() ||
            prediction.standardError < 0.0 || !prediction.uncertaintyZ.isFinite() ||
            prediction.uncertaintyZ <= 0.0
        ) return PredictionPersistenceResult.Rejected("invalid_prediction_values")
        if (prediction.createdAtMs <= 0L || prediction.createdAtMs > clock()) {
            return PredictionPersistenceResult.Rejected("invalid_prediction_timestamp")
        }
        if (!Regex("^[a-f0-9]{64}$").matches(prediction.featureSnapshotSha256)) {
            return PredictionPersistenceResult.Rejected("missing_feature_snapshot_hash")
        }
        val model = dao.model(prediction.modelId, prediction.modelVersion)
            ?: return PredictionPersistenceResult.Rejected("model_not_found")
        if (model.status != ModelRegistryRepository.STATUS_APPROVED ||
            model.approvedAtMs == null || model.approvedAtMs > prediction.createdAtMs
        ) return PredictionPersistenceResult.Rejected("model_not_approved_at_prediction_time")
        if (model.sportId != prediction.sportId || model.marketId != prediction.marketId ||
            model.trainedThroughMs >= prediction.createdAtMs
        ) return PredictionPersistenceResult.Rejected("model_prediction_scope_mismatch")
        return try {
            if (dao.insertPredictionIfApproved(prediction)) PredictionPersistenceResult.Stored
            else PredictionPersistenceResult.Rejected("model_or_quote_changed_before_commit")
        } catch (_: Exception) {
            PredictionPersistenceResult.Rejected("prediction_id_already_exists_or_constraint_failed")
        }
    }
}
