package com.sportspilot.app

import org.json.JSONObject
import kotlin.math.exp

/**
 * Interpretable research baseline built only from football-data.org fixtures already
 * persisted in Room. It is not a promoted model and must not bypass ModelRegistry.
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
    val sourceId: String = "football-data.org",
    val modelId: String = "football_data_poisson_venue_research_v1"
) {
    init {
        require(asOfMs > 0L && homeTeamId > 0L && awayTeamId > 0L && homeTeamId != awayTeamId)
        val probabilities = listOf(homeProbability, drawProbability, awayProbability)
        require(probabilities.all { it.isFinite() && it in 0.0..1.0 })
        require(kotlin.math.abs(probabilities.sum() - 1.0) < 1e-8)
        require(expectedHomeGoals.isFinite() && expectedHomeGoals > 0.0)
        require(expectedAwayGoals.isFinite() && expectedAwayGoals > 0.0)
        require(trainingMatches > 0 && homeVenueMatches > 0 && awayVenueMatches > 0)
    }
}

/**
 * As-of Poisson baseline. Both the match kickoff and the Room ingestion timestamp
 * must be <= decision time for historical observations; target kickoff must be later.
 * This intentionally rejects data downloaded after the requested decision time.
 */
object FootballDataFeatureEngine {
    private data class Result(
        val kickoffMs: Long, val homeId: Long, val awayId: Long,
        val homeGoals: Int, val awayGoals: Int
    )

    private data class TeamRates(
        var homeN: Int = 0, var homeFor: Int = 0, var homeAgainst: Int = 0,
        var awayN: Int = 0, var awayFor: Int = 0, var awayAgainst: Int = 0
    )

    suspend fun estimate(
        dao: SportsPilotDao,
        targetFixtureId: String,
        asOfMs: Long,
        priorStrengthMatches: Double = 5.0,
        maximumGoals: Int = 15
    ): FootballDataMatchEstimate? {
        require(targetFixtureId.isNotBlank() && asOfMs > 0L)
        require(priorStrengthMatches.isFinite() && priorStrengthMatches > 0.0)
        require(maximumGoals in 5..20)

        return estimateFromRecords(
            dao.fixturesForSport("soccer_spain_la_liga"), targetFixtureId, asOfMs,
            priorStrengthMatches, maximumGoals
        )
    }

    internal fun estimateFromRecords(
        fixtures: List<FixtureRecord>,
        targetFixtureId: String,
        asOfMs: Long,
        priorStrengthMatches: Double = 5.0,
        maximumGoals: Int = 15
    ): FootballDataMatchEstimate? {
        require(targetFixtureId.isNotBlank() && asOfMs > 0L)
        require(priorStrengthMatches.isFinite() && priorStrengthMatches > 0.0)
        require(maximumGoals in 5..20)
        val targetRecord = fixtures.singleOrNull { it.fixtureId == targetFixtureId } ?: return null
        if (targetRecord.lastSeenAtMs > asOfMs) return null
        val target = parseTarget(targetRecord.rawJson) ?: return null
        if (target.kickoffMs <= asOfMs || target.homeId <= 0L || target.awayId <= 0L ||
            target.homeId == target.awayId) return null

        val history = fixtures.asSequence()
            .filter { it.fixtureId != targetFixtureId && it.lastSeenAtMs <= asOfMs }
            .mapNotNull { parseResult(it.rawJson) }
            .filter { it.kickoffMs < asOfMs }
            .toList()
        if (history.isEmpty()) return null

        val leagueHome = history.sumOf { it.homeGoals }.toDouble() / history.size
        val leagueAway = history.sumOf { it.awayGoals }.toDouble() / history.size
        if (leagueHome <= 0.0 || leagueAway <= 0.0) return null

        val rates = mutableMapOf<Long, TeamRates>()
        history.forEach { match ->
            val home = rates.getOrPut(match.homeId) { TeamRates() }
            home.homeN++; home.homeFor += match.homeGoals; home.homeAgainst += match.awayGoals
            val away = rates.getOrPut(match.awayId) { TeamRates() }
            away.awayN++; away.awayFor += match.awayGoals; away.awayAgainst += match.homeGoals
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
        val expectedHome = leagueHome * homeAttack * awayDefence
        val expectedAway = leagueAway * awayAttack * homeDefence
        if (!expectedHome.isFinite() || !expectedAway.isFinite() ||
            expectedHome <= 0.0 || expectedAway <= 0.0) return null

        val hp = poisson(expectedHome, maximumGoals)
        val ap = poisson(expectedAway, maximumGoals)
        var homeWin = 0.0; var draw = 0.0; var awayWin = 0.0
        hp.forEachIndexed { hg, ph ->
            ap.forEachIndexed { ag, pa ->
                val p = ph * pa
                when {
                    hg > ag -> homeWin += p
                    hg == ag -> draw += p
                    else -> awayWin += p
                }
            }
        }
        val total = homeWin + draw + awayWin
        if (!total.isFinite() || total <= 0.0) return null
        return FootballDataMatchEstimate(
            fixtureId = targetFixtureId, asOfMs = asOfMs,
            homeTeamId = target.homeId, awayTeamId = target.awayId,
            homeTeamName = target.homeName, awayTeamName = target.awayName,
            homeProbability = homeWin / total, drawProbability = draw / total,
            awayProbability = awayWin / total,
            expectedHomeGoals = expectedHome, expectedAwayGoals = expectedAway,
            trainingMatches = history.size, homeVenueMatches = home.homeN,
            awayVenueMatches = away.awayN
        )
    }

    private data class Target(val kickoffMs: Long, val homeId: Long, val awayId: Long, val homeName: String, val awayName: String)

    private fun parseTarget(raw: String): Target? = runCatching {
        val json = JSONObject(raw)
        val kickoff = java.time.Instant.parse(json.getString("utcDate")).toEpochMilli()
        Target(kickoff, json.optLong("homeTeamId", -1L), json.optLong("awayTeamId", -1L),
            json.optString("homeTeam").takeIf { it.isNotBlank() } ?: "Local",
            json.optString("awayTeam").takeIf { it.isNotBlank() } ?: "Visitante")
    }.getOrNull()

    private fun parseResult(raw: String): Result? = runCatching {
        val json = JSONObject(raw)
        if (json.optString("provider") != "football-data.org" ||
            json.optString("competition") != "PD" || json.optString("status") != "FINISHED") return null
        val kickoff = java.time.Instant.parse(json.getString("utcDate")).toEpochMilli()
        val homeId = json.optLong("homeTeamId", -1L)
        val awayId = json.optLong("awayTeamId", -1L)
        val homeGoals = json.optInt("homeGoals", -1)
        val awayGoals = json.optInt("awayGoals", -1)
        if (homeId <= 0L || awayId <= 0L || homeId == awayId ||
            homeGoals < 0 || awayGoals < 0) return null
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
}
