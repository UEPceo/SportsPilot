package com.sportspilot.app

import org.json.JSONObject
import kotlin.math.exp

/**
 * Interpretable research baseline. All features are computed strictly from records
 * received no later than asOfMs and matches kicked off before asOfMs.
 * This is not a promoted model and must never bypass ModelRegistry.
 */
data class FootballDataMatchEstimate(
    val fixtureId: String,
    val asOfMs: Long,
    val homeTeamId: Long,
    val awayTeamId: Long,
    val homeTeamName: String,
    val awayTeamName: String,
    val homeProbability: Double,
    val drawProbability: Double,
    val awayProbability: Double,
    val expectedHomeGoals: Double,
    val expectedAwayGoals: Double,
    val trainingMatches: Int,
    val homeVenueMatches: Int,
    val awayVenueMatches: Int,
    val homeRecentPointsPerMatch: Double = 0.0,
    val awayRecentPointsPerMatch: Double = 0.0,
    val homeRecentGoalDifferencePerMatch: Double = 0.0,
    val awayRecentGoalDifferencePerMatch: Double = 0.0,
    val homeRestDays: Double = 0.0,
    val awayRestDays: Double = 0.0,
    val homeRecentMatches: Int = 0,
    val awayRecentMatches: Int = 0,
    val sourceId: String = "football-data.org",
    val modelId: String = "football_data_poisson_context_research_v2",
    val competitionCode: String = "PD"
) {
    init {
        require(asOfMs > 0L && homeTeamId > 0L && awayTeamId > 0L && homeTeamId != awayTeamId)
        require(listOf(homeProbability, drawProbability, awayProbability).all { it.isFinite() && it in 0.0..1.0 })
        require(kotlin.math.abs(homeProbability + drawProbability + awayProbability - 1.0) < 1e-8)
        require(expectedHomeGoals.isFinite() && expectedHomeGoals > 0.0)
        require(expectedAwayGoals.isFinite() && expectedAwayGoals > 0.0)
        require(trainingMatches > 0 && homeVenueMatches > 0 && awayVenueMatches > 0)
        require(listOf(homeRecentPointsPerMatch, awayRecentPointsPerMatch).all { it.isFinite() && it in 0.0..3.0 })
        require(listOf(homeRecentGoalDifferencePerMatch, awayRecentGoalDifferencePerMatch).all { it.isFinite() })
        require(homeRestDays.isFinite() && homeRestDays >= 0.0 && awayRestDays.isFinite() && awayRestDays >= 0.0)
        require(homeRecentMatches in 0..5 && awayRecentMatches in 0..5)
    }
}

object FootballDataFeatureEngine {
    private data class Result(
        val kickoffMs: Long, val homeId: Long, val awayId: Long,
        val homeGoals: Int, val awayGoals: Int
    )

    private data class TeamRates(
        var homeN: Int = 0, var homeFor: Int = 0, var homeAgainst: Int = 0,
        var awayN: Int = 0, var awayFor: Int = 0, var awayAgainst: Int = 0,
        val recent: MutableList<TeamMatch> = mutableListOf()
    )

    private data class TeamMatch(
        val kickoffMs: Long, val points: Int, val goalDifference: Int
    )

    suspend fun estimate(
        dao: SportsPilotDao,
        targetFixtureId: String,
        asOfMs: Long,
        priorStrengthMatches: Double = 5.0,
        maximumGoals: Int = 15,
        competitionCode: String = "PD"
    ): FootballDataMatchEstimate? {
        require(targetFixtureId.isNotBlank() && asOfMs > 0L)
        require(priorStrengthMatches.isFinite() && priorStrengthMatches > 0.0)
        require(maximumGoals in 5..20)
        return estimateFromRecords(
            dao.fixturesForSport(FootballCompetitionRegistry.get(competitionCode).sportId), targetFixtureId, asOfMs,
            priorStrengthMatches, maximumGoals, competitionCode
        )
    }

    internal fun estimateFromRecords(
        fixtures: List<FixtureRecord>,
        targetFixtureId: String,
        asOfMs: Long,
        priorStrengthMatches: Double = 5.0,
        maximumGoals: Int = 15,
        competitionCode: String = "PD"
    ): FootballDataMatchEstimate? {
        require(targetFixtureId.isNotBlank() && asOfMs > 0L)
        require(priorStrengthMatches.isFinite() && priorStrengthMatches > 0.0)
        require(maximumGoals in 5..20)
        val targetRecord = fixtures.singleOrNull { it.fixtureId == targetFixtureId } ?: return null
        if (targetRecord.lastSeenAtMs > asOfMs) return null
        val competition = FootballCompetitionRegistry.get(competitionCode)
        if (targetRecord.sportId != competition.sportId) return null
        val target = parseTarget(targetRecord.rawJson) ?: return null
        if (target.competitionCode != competition.code) return null
        if (target.kickoffMs <= asOfMs || target.homeId <= 0L || target.awayId <= 0L ||
            target.homeId == target.awayId) return null

        // Restrict the baseline to the preceding 365 days; no future or post-decision
        // ingestion can enter the feature set. The ingestion timestamp is a local
        // observation time, not proof of the provider's original publication time.
        val windowStart = asOfMs - HISTORY_WINDOW_MS
        val history = fixtures.asSequence()
            .filter { it.fixtureId != targetFixtureId && it.lastSeenAtMs <= asOfMs }
            .mapNotNull { parseResult(it.rawJson, competition.code) }
            .filter { it.kickoffMs in windowStart until asOfMs }
            .sortedBy { it.kickoffMs }
            .toList()
        if (history.isEmpty()) return null

        val leagueHome = history.sumOf { it.homeGoals }.toDouble() / history.size
        val leagueAway = history.sumOf { it.awayGoals }.toDouble() / history.size
        if (leagueHome <= 0.0 || leagueAway <= 0.0) return null

        val rates = mutableMapOf<Long, TeamRates>()
        history.forEach { match ->
            val home = rates.getOrPut(match.homeId) { TeamRates() }
            home.homeN++
            home.homeFor += match.homeGoals
            home.homeAgainst += match.awayGoals
            home.recent += TeamMatch(
                match.kickoffMs,
                when { match.homeGoals > match.awayGoals -> 3; match.homeGoals == match.awayGoals -> 1; else -> 0 },
                match.homeGoals - match.awayGoals
            )

            val away = rates.getOrPut(match.awayId) { TeamRates() }
            away.awayN++
            away.awayFor += match.awayGoals
            away.awayAgainst += match.homeGoals
            away.recent += TeamMatch(
                match.kickoffMs,
                when { match.awayGoals > match.homeGoals -> 3; match.awayGoals == match.homeGoals -> 1; else -> 0 },
                match.awayGoals - match.homeGoals
            )
        }
        val home = rates[target.homeId] ?: return null
        val away = rates[target.awayId] ?: return null
        if (home.homeN == 0 || away.awayN == 0) return null

        fun shrink(goals: Int, count: Int, prior: Double): Double =
            (goals + priorStrengthMatches * prior) / (count + priorStrengthMatches)

        val homeAttack = shrink(home.homeFor, home.homeN, leagueHome) / leagueHome
        val awayDefence = shrink(away.awayAgainst, away.awayN, leagueHome) / leagueHome
        val awayAttack = shrink(away.awayFor, away.awayN, leagueAway) / leagueAway
        val homeDefence = shrink(home.homeAgainst, home.homeN, leagueAway) / leagueAway
        val expectedHome = (leagueHome * homeAttack * awayDefence).coerceIn(0.05, 6.0)
        val expectedAway = (leagueAway * awayAttack * homeDefence).coerceIn(0.05, 6.0)

        val hp = poisson(expectedHome, maximumGoals)
        val ap = poisson(expectedAway, maximumGoals)
        var homeWin = 0.0
        var draw = 0.0
        var awayWin = 0.0
        hp.forEachIndexed { hg, ph ->
            ap.forEachIndexed { ag, pa ->
                val p = ph * pa
                when { hg > ag -> homeWin += p; hg == ag -> draw += p; else -> awayWin += p }
            }
        }
        val total = homeWin + draw + awayWin
        if (!total.isFinite() || total <= 0.0) return null

        fun recent(team: TeamRates): List<TeamMatch> = team.recent.sortedByDescending { it.kickoffMs }.take(5)
        fun pointsPerMatch(rows: List<TeamMatch>): Double =
            if (rows.isEmpty()) 0.0 else rows.sumOf { it.points }.toDouble() / rows.size
        fun goalDifferencePerMatch(rows: List<TeamMatch>): Double =
            if (rows.isEmpty()) 0.0 else rows.sumOf { it.goalDifference }.toDouble() / rows.size
        fun restDays(team: TeamRates): Double {
            val last = team.recent.maxOfOrNull { it.kickoffMs } ?: return 0.0
            return ((asOfMs - last).toDouble() / DAY_MS).coerceAtLeast(0.0)
        }

        val homeRecent = recent(home)
        val awayRecent = recent(away)
        return FootballDataMatchEstimate(
            fixtureId = targetFixtureId,
            asOfMs = asOfMs,
            homeTeamId = target.homeId,
            awayTeamId = target.awayId,
            homeTeamName = target.homeName,
            awayTeamName = target.awayName,
            homeProbability = homeWin / total,
            drawProbability = draw / total,
            awayProbability = awayWin / total,
            expectedHomeGoals = expectedHome,
            expectedAwayGoals = expectedAway,
            trainingMatches = history.size,
            homeVenueMatches = home.homeN,
            awayVenueMatches = away.awayN,
            homeRecentPointsPerMatch = pointsPerMatch(homeRecent),
            awayRecentPointsPerMatch = pointsPerMatch(awayRecent),
            homeRecentGoalDifferencePerMatch = goalDifferencePerMatch(homeRecent),
            awayRecentGoalDifferencePerMatch = goalDifferencePerMatch(awayRecent),
            homeRestDays = restDays(home),
            awayRestDays = restDays(away),
            homeRecentMatches = homeRecent.size,
            awayRecentMatches = awayRecent.size,
            modelId = "football_data_poisson_context_research_v2:${competition.code}",
            competitionCode = competition.code
        )
    }

    private data class Target(
        val kickoffMs: Long, val homeId: Long, val awayId: Long,
        val homeName: String, val awayName: String, val competitionCode: String
    )

    private fun parseTarget(raw: String): Target? = runCatching {
        val json = JSONObject(raw)
        val kickoff = java.time.Instant.parse(json.getString("utcDate")).toEpochMilli()
        Target(
            kickoff, json.optLong("homeTeamId", -1L), json.optLong("awayTeamId", -1L),
            json.optString("homeTeam").takeIf { it.isNotBlank() } ?: "Local",
            json.optString("awayTeam").takeIf { it.isNotBlank() } ?: "Visitante",
            json.optString("competition", "PD")
        )
    }.getOrNull()

    private fun parseResult(raw: String, competitionCode: String): Result? = runCatching {
        val json = JSONObject(raw)
        if (json.optString("provider") != "football-data.org" ||
            json.optString("competition") != competitionCode || json.optString("status") != "FINISHED") return null
        val kickoff = java.time.Instant.parse(json.getString("utcDate")).toEpochMilli()
        val homeId = json.optLong("homeTeamId", -1L)
        val awayId = json.optLong("awayTeamId", -1L)
        val homeGoals = json.optInt("homeGoals", -1)
        val awayGoals = json.optInt("awayGoals", -1)
        if (homeId <= 0L || awayId <= 0L || homeId == awayId ||
            homeGoals !in 0..20 || awayGoals !in 0..20) return null
        Result(kickoff, homeId, awayId, homeGoals, awayGoals)
    }.getOrNull()

    private fun poisson(rate: Double, maximum: Int): DoubleArray {
        val values = DoubleArray(maximum + 1)
        values[0] = exp(-rate)
        for (goals in 1..maximum) values[goals] = values[goals - 1] * rate / goals
        val sum = values.sum()
        require(sum.isFinite() && sum > 0.0)
        for (index in values.indices) values[index] /= sum
        return values
    }

    private const val DAY_MS = 86_400_000.0
    private const val HISTORY_WINDOW_MS = 365L * 86_400_000L
}
