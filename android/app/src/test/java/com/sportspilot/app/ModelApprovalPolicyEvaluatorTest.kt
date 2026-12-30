package com.sportspilot.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModelApprovalPolicyEvaluatorTest {
    private val now = 2_000_000_000L
    private val policy = ModelApprovalPolicy(
        minimumOosSamples = 500,
        maximumBrierScore = 0.24,
        maximumEce = 0.05,
        minimumOosWindowMs = 30L * 24L * 60L * 60L * 1000L
    )

    private fun candidate() = ModelRegistryRecord(
        modelId = "football-1x2",
        modelVersion = "2026.12.1",
        sportId = "football",
        marketId = "match-result",
        status = ModelRegistryRepository.STATUS_CANDIDATE,
        trainedThroughMs = now - 90L * 24L * 60L * 60L * 1000L,
        oosStartMs = now - 60L * 24L * 60L * 60L * 1000L,
        oosEndMs = now - 1_000L,
        oosSampleCount = 1_200,
        brierScore = 0.21,
        expectedCalibrationError = 0.025,
        netYieldLower95 = 0.012,
        validationReportSha256 = ModelRegistryRepository.validationReportDigest("""{"validation":"oos"}"""),
        validationReportJson = """{"validation":"oos"}""",
        registeredAtMs = now - 500L,
        approvedAtMs = null,
        revokedAtMs = null
    )

    @Test
    fun acceptsSufficientPositiveOutOfSampleEvidence() {
        assertNull(ModelApprovalPolicyEvaluator.rejectionReason(candidate(), policy, now))
    }

    @Test
    fun rejectsInsufficientOutOfSampleSampleCount() {
        val model = candidate().copy(oosSampleCount = 499)
        assertEquals(
            "insufficient_oos_samples",
            ModelApprovalPolicyEvaluator.rejectionReason(model, policy, now)
        )
    }

    @Test
    fun rejectsOutOfSampleWindowOverlappingTraining() {
        val model = candidate().copy(oosStartMs = modelTrainingCutoff())
        assertEquals(
            "invalid_oos_window",
            ModelApprovalPolicyEvaluator.rejectionReason(model, policy, now)
        )
    }

    @Test
    fun rejectsPoorCalibration() {
        val model = candidate().copy(expectedCalibrationError = 0.08)
        assertEquals(
            "calibration_gate_failed",
            ModelApprovalPolicyEvaluator.rejectionReason(model, policy, now)
        )
    }

    @Test
    fun rejectsNonPositiveNetYieldConfidenceBound() {
        val model = candidate().copy(netYieldLower95 = 0.0)
        assertEquals(
            "net_yield_not_positive_at_95pct",
            ModelApprovalPolicyEvaluator.rejectionReason(model, policy, now)
        )
    }

    @Test
    fun rejectsValidationReportPayloadTampering() {
        val model = candidate().copy(validationReportJson = """{"validation":"changed"}""")
        assertEquals(
            "invalid_validation_report_integrity",
            ModelApprovalPolicyEvaluator.rejectionReason(model, policy, now)
        )
    }

    @Test
    fun rejectsRevokedOrNonCandidateModel() {
        val model = candidate().copy(status = ModelRegistryRepository.STATUS_REVOKED)
        assertEquals(
            "model_not_candidate",
            ModelApprovalPolicyEvaluator.rejectionReason(model, policy, now)
        )
    }

    private fun modelTrainingCutoff(): Long =
        now - 90L * 24L * 60L * 60L * 1000L
}
