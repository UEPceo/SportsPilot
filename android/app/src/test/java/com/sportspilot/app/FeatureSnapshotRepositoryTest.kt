package com.sportspilot.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class FeatureSnapshotRepositoryTest {
    private fun snapshot(features: String) = FeatureSnapshotRecord(
        snapshotSha256 = "",
        eventId = "fixture-1",
        sportId = "football",
        marketId = "match-result",
        asOfMs = 1_000L,
        capturedAtMs = 1_100L,
        sourceIdsJson = """["provider-a","provider-b"]""",
        featuresJson = features
    )

    @Test
    fun digestIsDeterministicForIdenticalProvenanceAndFeatures() {
        val first = FeatureSnapshotRepository.digest(snapshot("""{"home_form":0.7}"""))
        val second = FeatureSnapshotRepository.digest(snapshot("""{"home_form":0.7}"""))
        assertEquals(first, second)
        assertEquals(64, first.length)
    }

    @Test
    fun digestChangesWhenFeaturePayloadChanges() {
        val first = FeatureSnapshotRepository.digest(snapshot("""{"home_form":0.7}"""))
        val second = FeatureSnapshotRepository.digest(snapshot("""{"home_form":0.8}"""))
        assertNotEquals(first, second)
    }
}
