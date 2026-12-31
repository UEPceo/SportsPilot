package com.sportspilot.app

import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import kotlin.math.abs

data class OddsReferencePipelineResult(
    val fetchedMarkets: Int,
    val matchedProviderMarkets: Int,
    val unmatchedEvents: Int,
    val ambiguousEvents: Int,
    val incompleteMarkets: Int,
    val independentReferenceSources: Int,
    val referenceEligible: Boolean,
    val quotes: List<RustMarketQuoteInput>,
    val reason: String?
)

/**
 * Transient adapter from The Odds API EU 1X2 prices to SportsPilot's canonical Bwin
 * event/market/selection keys. Provider odds are never persisted by this class.
 */
class OddsReferencePipeline(private val dao: SportsPilotDao) {
    suspend fun collect(
        client: TheOddsApiClient,
        sportKey: String,
        bwinSportId: String,
        nowMs: Long,
        maxReferenceAgeMs: Long = 120_000L,
        maxKickoffDifferenceMs: Long = 90L * 60L * 1_000L,
        pinnacleAndBookmakerDelayVerified: Boolean = false,
        approvedFixedOddsBookmakers: Set<String> = emptySet()
    ): OddsReferencePipelineResult {
        require(bwinSportId.isNotBlank() && nowMs > 0L)
        require(maxReferenceAgeMs > 0L && maxKickoffDifferenceMs >= 0L)

        val providerMarkets = client.fetchEuropeanReferenceMarkets(sportKey)
        val approvedSources = approvedFixedOddsBookmakers.map { it.trim().lowercase() }.toSet()
        val fixtures = dao.fixturesForSport(bwinSportId)
        var unmatched = 0
        var ambiguous = 0
        var incomplete = 0
        var matched = 0
        val quotes = mutableListOf<RustMarketQuoteInput>()

        for (providerMarket in providerMarkets) {
            val providerStart = providerMarket.commenceAtMs
            val candidates = fixtures.filter { fixture ->
                val raw = runCatching { JSONObject(fixture.rawJson) }.getOrNull() ?: return@filter false
                val teams = participants(raw) ?: return@filter false
                val bwinStart = startAtMs(raw) ?: return@filter false
                providerStart != null && providerStart > nowMs && bwinStart > nowMs &&
                    OddsReferenceIdentity.normalized(teams.first) == OddsReferenceIdentity.normalized(providerMarket.homeTeam) &&
                    OddsReferenceIdentity.normalized(teams.second) == OddsReferenceIdentity.normalized(providerMarket.awayTeam) &&
                    abs(bwinStart - providerStart) <= maxKickoffDifferenceMs
            }
            if (candidates.isEmpty()) {
                unmatched += 1
                continue
            }
            if (candidates.size != 1) {
                ambiguous += 1
                continue
            }
            val fixture = candidates.single()
            val fixtureJson = runCatching { JSONObject(fixture.rawJson) }.getOrNull()
            val teams = fixtureJson?.let(::participants)
            if (teams == null) {
                incomplete += 1
                continue
            }
            val markets = dao.marketsForFixture(fixture.fixtureId)
                .filter { record ->
                    runCatching { isOneXTwoMarket(JSONObject(record.rawJson)) }.getOrDefault(false)
                }
            if (markets.size != 1) {
                incomplete += 1
                continue
            }
            val market = markets.single()
            val marketJson = runCatching { JSONObject(market.rawJson) }.getOrNull()
            if (marketJson == null) {
                incomplete += 1
                continue
            }
            val options = marketJson.optJSONArray("options") ?: JSONArray()
            val openQuotes = dao.openQuotesForMarket(market.marketId)
            val bwinSelectionIds = mutableMapOf<String, String>()
            for (index in 0 until options.length()) {
                val option = options.optJSONObject(index) ?: continue
                val selection = OddsReferenceIdentity.selection(option.optString("name"), teams.first, teams.second) ?: continue
                val optionId = entityId(option) ?: continue
                val candidatesForOption = openQuotes.filter { quote ->
                    quote.selectionId.contains(":$optionId:") &&
                        quote.lastSeenAtMs <= nowMs &&
                        nowMs - quote.lastSeenAtMs <= maxReferenceAgeMs
                }
                if (candidatesForOption.size == 1) {
                    bwinSelectionIds[selection] = candidatesForOption.single().selectionId
                }
            }
            if (bwinSelectionIds.keys != setOf("home", "draw", "away")) {
                incomplete += 1
                continue
            }

            val referencePrices = mutableMapOf<String, Double>()
            for (outcome in providerMarket.outcomes) {
                val key = OddsReferenceIdentity.selection(outcome.name, providerMarket.homeTeam, providerMarket.awayTeam) ?: continue
                if (referencePrices.put(key, outcome.decimalOdds) != null) {
                    referencePrices.clear()
                    break
                }
            }
            val updatedAt = providerMarket.marketUpdatedAtMs
            if (referencePrices.keys != setOf("home", "draw", "away") ||
                updatedAt == null || updatedAt > nowMs || nowMs - updatedAt > maxReferenceAgeMs
            ) {
                incomplete += 1
                continue
            }

            matched += 1
            for (selectionKey in listOf("home", "draw", "away")) {
                quotes += RustMarketQuoteInput(
                    sourceId = "the_odds_api:${providerMarket.bookmakerKey}",
                    eventId = fixture.fixtureId,
                    marketKey = market.marketId,
                    selectionKey = bwinSelectionIds.getValue(selectionKey),
                    decimalOdds = referencePrices.getValue(selectionKey),
                    observedAtMs = updatedAt,
                    receivedAtMs = nowMs,
                    available = true,
                    referenceEligible = pinnacleAndBookmakerDelayVerified &&
                        providerMarket.bookmakerKey.lowercase() in approvedSources,
                    isExchange = false,
                    commissionRate = 0.0
                )
            }
        }

        val independentSources = quotes.asSequence()
            .filter { it.referenceEligible }
            .map { it.sourceId }
            .distinct()
            .count()
        val eligible = pinnacleAndBookmakerDelayVerified &&
            approvedSources.size >= 2 && independentSources >= 2
        val reason = when {
            providerMarkets.isEmpty() -> "no_european_reference_markets"
            matched == 0 -> "no_unambiguous_complete_bwin_market_match"
            !pinnacleAndBookmakerDelayVerified -> "reference_delay_not_verified"
            approvedSources.size < 2 -> "fewer_than_two_fixed_odds_sources_approved"
            independentSources < 2 -> "fewer_than_two_independent_reference_bookmakers"
            else -> null
        }
        return OddsReferencePipelineResult(
            fetchedMarkets = providerMarkets.size,
            matchedProviderMarkets = matched,
            unmatchedEvents = unmatched,
            ambiguousEvents = ambiguous,
            incompleteMarkets = incomplete,
            independentReferenceSources = independentSources,
            referenceEligible = eligible,
            quotes = quotes,
            reason = reason
        )
    }

    private fun isOneXTwoMarket(market: JSONObject): Boolean {
        val label = market.optString("name").lowercase()
        val type = market.optString("marketType").lowercase()
        return listOf("1x2", "match result", "full time result", "resultado final", "ganador del partido")
            .any { label.contains(it) || type.contains(it) }
    }

    private fun participants(fixture: JSONObject): Pair<String, String>? {
        val directHome = participantName(fixture.opt("homeTeam") ?: fixture.opt("homeParticipant"))
        val directAway = participantName(fixture.opt("awayTeam") ?: fixture.opt("awayParticipant"))
        if (!directHome.isNullOrBlank() && !directAway.isNullOrBlank()) return directHome to directAway
        val participants = fixture.optJSONArray("participants") ?: return null
        val homes = mutableListOf<String>()
        val aways = mutableListOf<String>()
        for (index in 0 until participants.length()) {
            val item = participants.optJSONObject(index) ?: continue
            val name = participantName(item.opt("name")) ?: continue
            val role = item.optString("role").ifBlank { item.optString("position") }.lowercase()
            when {
                item.opt("isHome") == true || role in setOf("home", "home_team", "1") -> homes += name
                (item.has("isHome") && item.opt("isHome") == false) ||
                    role in setOf("away", "away_team", "2") -> aways += name
            }
        }
        return if (homes.size == 1 && aways.size == 1) homes.single() to aways.single() else null
    }

    private fun participantName(value: Any?): String? = when (value) {
        is String -> value.takeIf { it.isNotBlank() }
        is JSONObject -> value.optString("name").takeIf { it.isNotBlank() }
        else -> null
    }

    private fun startAtMs(fixture: JSONObject): Long? {
        val raw = fixture.optString("startDateUtc").ifBlank { fixture.optString("startDate") }
        return runCatching { java.time.Instant.parse(raw).toEpochMilli() }.getOrNull()
    }

    private fun entityId(value: JSONObject): String? {
        val ids = value.optJSONArray("id")
        if (ids != null) {
            for (index in 0 until ids.length()) {
                val item = ids.optJSONObject(index) ?: continue
                val id = item.optString("full").ifBlank { item.optString("entityId") }
                if (id.isNotBlank()) return id
            }
        }
        return value.optString("id").takeIf { it.isNotBlank() }
    }
}

internal object OddsReferenceIdentity {
    fun selection(name: String, home: String, away: String): String? {
        val key = normalized(name)
        return when {
            key == normalized(home) || key == "home" || key == "1" -> "home"
            key == normalized(away) || key == "away" || key == "2" -> "away"
            key in setOf("draw", "tie", "x", "empate", "e") -> "draw"
            else -> null
        }
    }

    fun normalized(value: String): String {
        val ascii = Normalizer.normalize(value, Normalizer.Form.NFKD)
            .replace(Regex("\\p{M}+"), "")
        return ascii.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
    }
}
