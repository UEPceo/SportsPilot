package com.sportspilot.app

import org.junit.Assert.*
import org.junit.Test

class FootballDataFeatureEngineTest {
    private val asOf = java.time.Instant.parse("2026-12-30T12:00:00Z").toEpochMilli()

    private fun match(
        id: Long, date: String, home: Long, away: Long,
        hg: Int?, ag: Int?, status: String = "FINISHED", seen: Long = asOf
    ) = FixtureRecord(
        fixtureId = "football-data:$id",
        sportId = "soccer_spain_la_liga",
        lastSeenAtMs = seen,
        rawJson = """{"provider":"football-data.org","competition":"PD","utcDate":"$date","status":"$status","homeTeamId":$home,"awayTeamId":$away,"homeGoals":${hg?.toString() ?: "null"},"awayGoals":${ag?.toString() ?: "null"}}"""
    )

    @Test fun estimatesProbabilitiesFromOnlyPriorFinishedMatches() {
        val history = listOf(
            match(1, "2026-11-01T15:00:00Z", 1, 3, 3, 0),
            match(2, "2026-11-08T15:00:00Z", 1, 4, 2, 1),
            match(3, "2026-11-02T15:00:00Z", 5, 2, 1, 0),
            match(4, "2026-11-09T15:00:00Z", 6, 2, 0, 1),
            match(5, "2026-12-31T15:00:00Z", 1, 2, 9, 0, seen = asOf),
            match(6, "2026-12-01T15:00:00Z", 1, 2, null, null, "SCHEDULED")
        ) + match(99, "2027-01-03T20:00:00Z", 1, 2, null, null, "SCHEDULED")

        val result = FootballDataFeatureEngine.estimateFromRecords(history, "football-data:99", asOf)
        assertNotNull("Valid football-data.org JSON and prior finished history must produce an estimate", result)
        result!!
        assertEquals(4, result.trainingMatches)
        assertEquals(2, result.homeVenueMatches)
        assertEquals(2, result.awayVenueMatches)
        assertEquals(1.0, result.homeProbability + result.drawProbability + result.awayProbability, 1e-8)
        assertTrue(result.homeProbability > result.awayProbability)
        assertTrue(result.expectedHomeGoals.isFinite() && result.expectedHomeGoals > 0.0)
        assertEquals(3.0, result.homeRecentPointsPerMatch, 1e-8)
        assertEquals(1.5, result.awayRecentPointsPerMatch, 1e-8)
        assertEquals(2, result.homeRecentMatches)
        assertEquals(2, result.awayRecentMatches)
        assertTrue(result.homeRestDays > 0.0 && result.awayRestDays > 0.0)
    }

    @Test fun limitsContextToFiveRecentMatchesAndOneYearWindow() {
        val rows = mutableListOf<FixtureRecord>()
        repeat(6) { index ->
            val day = 1 + index * 3
            rows += match(
                id = 100L + index,
                date = "2026-11-" + day.toString().padStart(2, '0') + "T15:00:00Z",
                home = 1, away = 10L + index,
                hg = 2, ag = 0
            )
        }
        rows += match(201, "2026-11-20T15:00:00Z", 50, 2, 1, 1)
        rows += match(200, "2025-08-01T15:00:00Z", 1, 2, 0, 4)
        rows += match(99, "2027-01-03T20:00:00Z", 1, 2, null, null, "SCHEDULED")
        val result = FootballDataFeatureEngine.estimateFromRecords(rows, "football-data:99", asOf)
        assertNotNull("Valid football-data.org JSON and prior finished history must produce an estimate", result)
        result!!
        assertEquals(7, result.trainingMatches)
        assertEquals(5, result.homeRecentMatches)
        assertEquals(3.0, result.homeRecentPointsPerMatch, 1e-8)
        assertEquals(2.0, result.homeRecentGoalDifferencePerMatch, 1e-8)
    }
    @Test fun rejectsHistoryIngestedAfterDecisionTime() {
        val late = asOf + 1_000L
        val rows = listOf(
            match(1, "2026-11-01T15:00:00Z", 1, 3, 2, 0, seen = late),
            match(2, "2026-11-02T15:00:00Z", 5, 2, 0, 2, seen = late),
            match(99, "2027-01-03T20:00:00Z", 1, 2, null, null, "SCHEDULED")
        )
        assertNull(FootballDataFeatureEngine.estimateFromRecords(rows, "football-data:99", asOf))
    }

    @Test fun rejectsTargetThatHasAlreadyStarted() {
        val rows = listOf(
            match(1, "2026-11-01T15:00:00Z", 1, 3, 2, 0),
            match(2, "2026-11-02T15:00:00Z", 5, 2, 0, 2),
            match(99, "2026-12-29T20:00:00Z", 1, 2, null, null, "IN_PLAY")
        )
        assertNull(FootballDataFeatureEngine.estimateFromRecords(rows, "football-data:99", asOf))
    }
}

    @Test fun neverPoolsFinishedHistoryFromAnotherCompetition() {
        val pdHistory = listOf(
            match(1, "2026-11-01T15:00:00Z", 1, 3, 3, 0),
            match(2, "2026-11-08T15:00:00Z", 1, 4, 2, 1),
            match(3, "2026-11-02T15:00:00Z", 5, 2, 1, 0),
            match(4, "2026-11-09T15:00:00Z", 6, 2, 0, 1)
        )
        val plRows = pdHistory.mapIndexed { index, row ->
            val raw = org.json.JSONObject(row.rawJson).put("competition", "PL").toString()
            row.copy(
                fixtureId = "football-data:PL:${index + 1}",
                sportId = "soccer_epl",
                rawJson = raw
            )
        }
        val plTarget = FixtureRecord(
            fixtureId = "football-data:PL:99",
            sportId = "soccer_epl",
            lastSeenAtMs = asOf,
            rawJson = """{"provider":"football-data.org","competition":"PL","utcDate":"2027-01-03T20:00:00Z","status":"SCHEDULED","homeTeamId":1,"awayTeamId":2,"homeTeam":"Home","awayTeam":"Away","homeGoals":null,"awayGoals":null}"""
        )
        val result = FootballDataFeatureEngine.estimateFromRecords(
            plRows + pdHistory + plTarget, plTarget.fixtureId, asOf, competitionCode = "PL"
        )
        assertNotNull(result)
        result!!
        assertEquals("PL", result.competitionCode)
        assertEquals("football_data_poisson_context_research_v2:PL", result.modelId)
        assertEquals(4, result.trainingMatches)
    }
