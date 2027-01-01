package com.sportspilot.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MatchEventAlertClassifierTest {
    private fun state(
        evidence: String,
        phase: String = "in_progress",
        minute: Int? = 10,
        home: Int? = 0,
        away: Int? = 0
    ) = InPlayEventStateRecord(
        stateEvidenceId = evidence,
        eventId = "soccer:fixture-1",
        sportId = "soccer",
        sourceId = "bwin",
        sourceEventId = "fixture-1",
        eventSequence = evidence.removePrefix("0").length.toLong().coerceAtLeast(1L),
        observedAtMs = 1_000L,
        receivedAtMs = 1_000L,
        phase = phase,
        minute = minute,
        homeScore = home,
        awayScore = away,
        homeRedCards = null,
        awayRedCards = null,
        evidenceJson = "{}"
    )

    @Test fun reportsScoreChangesAndIncludesMinute() {
        val message = MatchEventAlertClassifier.message(
            state("0000001", home = 0, away = 0),
            state("0000002", minute = 24, home = 1, away = 0)
        )
        assertEquals("Marcador actualizado: 1-0 · minuto 24", message)
    }

    @Test fun reportsPhaseChangesEvenWhenScoreIsUnchanged() {
        assertEquals(
            "Descanso · 1-0",
            MatchEventAlertClassifier.message(
                state("0000001", home = 1, away = 0),
                state("0000002", phase = "half_time", minute = 45, home = 1, away = 0)
            )
        )
    }

    @Test fun ignoresMinuteOnlyUpdatesAndFirstObservation() {
        assertNull(
            MatchEventAlertClassifier.message(
                state("0000001", minute = 10),
                state("0000002", minute = 11)
            )
        )
        assertNull(MatchEventAlertClassifier.message(null, state("0000003")))
    }

    @Test fun ignoresUnconfirmedScoreTransitionsAndOtherEvents() {
        assertNull(
            MatchEventAlertClassifier.message(
                state("0000001", home = null, away = null),
                state("0000002", home = 1, away = 0)
            )
        )
        assertNull(
            MatchEventAlertClassifier.message(
                state("0000001"),
                state("0000002").copy(eventId = "soccer:other")
            )
        )
    }
}
