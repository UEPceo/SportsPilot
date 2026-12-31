package com.sportspilot.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant

data class OddsApiSport(val key: String, val title: String, val active: Boolean)

data class OddsApiReferenceOutcome(val name: String, val decimalOdds: Double)

data class OddsApiReferenceEvent(
    val providerEventId: String,
    val bookmakerKey: String,
    val homeTeam: String,
    val awayTeam: String,
    val commenceAtMs: Long?,
    val marketUpdatedAtMs: Long?,
    val outcomes: List<OddsApiReferenceOutcome>
)

data class OddsApiProbeResult(
    val events: Int,
    val pinnacleEvents: Int,
    val completeOneXTwoMarkets: Int,
    val creditsRemaining: Int?,
    val creditsUsed: Int?,
    val lastRequestCost: Int?
)

class TheOddsApiClient(
    private val apiKey: String,
    private val reserveCredits: Int = 50
) {
    private var remainingCredits: Int? = null

    init {
        require(apiKey.isNotBlank()) { "The Odds API key is required." }
        require(reserveCredits >= 0) { "Credit reserve cannot be negative." }
    }

    suspend fun getSports(): Triple<List<OddsApiSport>, Int?, Int?> = withContext(Dispatchers.IO) {
        val response = request("/sports", emptyMap(), quotaCost = 0)
        val json = JSONArray(response.body)
        val sports = (0 until json.length()).mapNotNull { index ->
            val item = json.optJSONObject(index) ?: return@mapNotNull null
            val key = item.optString("key")
            if (key.isBlank()) return@mapNotNull null
            OddsApiSport(key, item.optString("title", key), item.optBoolean("active", false))
        }
        remainingCredits = response.remaining
        Triple(sports, response.remaining, response.used)
    }

    suspend fun fetchPinnacleMarkets(sportKey: String): List<OddsApiReferenceEvent> = withContext(Dispatchers.IO) {
        require(sportKey.matches(Regex("soccer_[a-zA-Z0-9_]+"))) { "Invalid soccer sport key." }
        val remaining = remainingCredits
            ?: throw IllegalStateException("Refresh the free sports catalogue before spending odds credits.")
        if (remaining - 1 < reserveCredits) {
            throw IllegalStateException("Free-credit reserve reached. Odds request blocked.")
        }
        val response = request(
            "/sports/$sportKey/odds",
            mapOf(
                "bookmakers" to "pinnacle",
                "markets" to "h2h",
                "oddsFormat" to "decimal",
                "dateFormat" to "iso"
            ),
            quotaCost = 1
        )
        val events = JSONArray(response.body)
        val result = mutableListOf<OddsApiReferenceEvent>()
        for (index in 0 until events.length()) {
            val event = events.optJSONObject(index) ?: continue
            val eventId = event.optString("id")
            val home = event.optString("home_team")
            val away = event.optString("away_team")
            if (eventId.isBlank() || home.isBlank() || away.isBlank()) continue
            val commenceAt = runCatching { Instant.parse(event.optString("commence_time")).toEpochMilli() }.getOrNull()
            val bookmakers = event.optJSONArray("bookmakers") ?: continue
            for (bookIndex in 0 until bookmakers.length()) {
                val bookmaker = bookmakers.optJSONObject(bookIndex) ?: continue
                if (bookmaker.optString("key") != "pinnacle") continue
                val markets = bookmaker.optJSONArray("markets") ?: continue
                for (marketIndex in 0 until markets.length()) {
                    val market = markets.optJSONObject(marketIndex) ?: continue
                    if (market.optString("key") != "h2h") continue
                    val updatedAt = runCatching {
                        Instant.parse(market.optString("last_update")).toEpochMilli()
                    }.getOrNull()
                    val outcomes = mutableListOf<OddsApiReferenceOutcome>()
                    val rawOutcomes = market.optJSONArray("outcomes") ?: continue
                    for (outcomeIndex in 0 until rawOutcomes.length()) {
                        val outcome = rawOutcomes.optJSONObject(outcomeIndex) ?: continue
                        val price = outcome.optDouble("price", Double.NaN)
                        val name = outcome.optString("name")
                        if (name.isNotBlank() && price.isFinite() && price > 1.0) {
                            outcomes += OddsApiReferenceOutcome(name, price)
                        }
                    }
                    if (outcomes.isNotEmpty()) {
                        result += OddsApiReferenceEvent(
                            providerEventId = eventId,
                            bookmakerKey = "pinnacle",
                            homeTeam = home,
                            awayTeam = away,
                            commenceAtMs = commenceAt,
                            marketUpdatedAtMs = updatedAt,
                            outcomes = outcomes
                        )
                    }
                }
            }
        }
        remainingCredits = response.remaining
        result
    }

    suspend fun fetchEuropeanReferenceMarkets(sportKey: String): List<OddsApiReferenceEvent> = withContext(Dispatchers.IO) {
        require(sportKey.matches(Regex("soccer_[a-zA-Z0-9_]+"))) { "Invalid soccer sport key." }
        val remaining = remainingCredits
            ?: throw IllegalStateException("Refresh the free sports catalogue before spending odds credits.")
        if (remaining - 1 < reserveCredits) {
            throw IllegalStateException("Free-credit reserve reached. Odds request blocked.")
        }
        val response = request(
            "/sports/$sportKey/odds",
            mapOf(
                "regions" to "eu",
                "markets" to "h2h",
                "oddsFormat" to "decimal",
                "dateFormat" to "iso"
            ),
            quotaCost = 1
        )
        val events = JSONArray(response.body)
        val result = mutableListOf<OddsApiReferenceEvent>()
        for (index in 0 until events.length()) {
            val event = events.optJSONObject(index) ?: continue
            val eventId = event.optString("id")
            val home = event.optString("home_team")
            val away = event.optString("away_team")
            if (eventId.isBlank() || home.isBlank() || away.isBlank()) continue
            val commenceAt = runCatching { Instant.parse(event.optString("commence_time")).toEpochMilli() }.getOrNull()
            val bookmakers = event.optJSONArray("bookmakers") ?: continue
            for (bookIndex in 0 until bookmakers.length()) {
                val bookmaker = bookmakers.optJSONObject(bookIndex) ?: continue
                val bookmakerKey = bookmaker.optString("key")
                if (bookmakerKey.isBlank() || bookmakerKey.startsWith("bwin", ignoreCase = true)) continue
                val markets = bookmaker.optJSONArray("markets") ?: continue
                for (marketIndex in 0 until markets.length()) {
                    val market = markets.optJSONObject(marketIndex) ?: continue
                    if (market.optString("key") != "h2h") continue
                    val updatedAt = runCatching {
                        Instant.parse(market.optString("last_update")).toEpochMilli()
                    }.getOrNull()
                    val outcomes = mutableListOf<OddsApiReferenceOutcome>()
                    val rawOutcomes = market.optJSONArray("outcomes") ?: continue
                    for (outcomeIndex in 0 until rawOutcomes.length()) {
                        val outcome = rawOutcomes.optJSONObject(outcomeIndex) ?: continue
                        val price = outcome.optDouble("price", Double.NaN)
                        val name = outcome.optString("name")
                        if (name.isNotBlank() && price.isFinite() && price > 1.0) {
                            outcomes += OddsApiReferenceOutcome(name, price)
                        }
                    }
                    if (outcomes.isNotEmpty()) {
                        result += OddsApiReferenceEvent(
                            providerEventId = eventId,
                            bookmakerKey = bookmakerKey,
                            homeTeam = home,
                            awayTeam = away,
                            commenceAtMs = commenceAt,
                            marketUpdatedAtMs = updatedAt,
                            outcomes = outcomes
                        )
                    }
                }
            }
        }
        remainingCredits = response.remaining
        result
    }

    suspend fun getPinnacle1x2(sportKey: String): OddsApiProbeResult = withContext(Dispatchers.IO) {
        require(sportKey.matches(Regex("soccer_[a-zA-Z0-9_]+"))) { "Invalid soccer sport key." }
        val remaining = remainingCredits
            ?: throw IllegalStateException("Refresh the free sports catalogue before spending odds credits.")
        if (remaining - 1 < reserveCredits) {
            throw IllegalStateException("Free-credit reserve reached. Odds request blocked.")
        }
        val response = request(
            "/sports/$sportKey/odds",
            mapOf(
                "bookmakers" to "pinnacle",
                "markets" to "h2h",
                "oddsFormat" to "decimal",
                "dateFormat" to "iso"
            ),
            quotaCost = 1
        )
        val events = JSONArray(response.body)
        var pinnacleEvents = 0
        var completeMarkets = 0
        for (index in 0 until events.length()) {
            val event = events.optJSONObject(index) ?: continue
            val bookmakers = event.optJSONArray("bookmakers") ?: continue
            var hasPinnacle = false
            for (bookIndex in 0 until bookmakers.length()) {
                val bookmaker = bookmakers.optJSONObject(bookIndex) ?: continue
                if (bookmaker.optString("key") != "pinnacle") continue
                hasPinnacle = true
                val markets = bookmaker.optJSONArray("markets") ?: continue
                for (marketIndex in 0 until markets.length()) {
                    val market = markets.optJSONObject(marketIndex) ?: continue
                    if (market.optString("key") != "h2h") continue
                    val outcomes = market.optJSONArray("outcomes") ?: continue
                    val names = mutableSetOf<String>()
                    for (outcomeIndex in 0 until outcomes.length()) {
                        val outcome = outcomes.optJSONObject(outcomeIndex) ?: continue
                        val price = outcome.optDouble("price", Double.NaN)
                        if (price.isFinite() && price > 1.0) names += outcome.optString("name")
                    }
                    val home = event.optString("home_team")
                    val away = event.optString("away_team")
                    if (names.contains(home) && names.contains(away) &&
                        names.any { it.equals("Draw", true) || it.equals("Tie", true) }
                    ) completeMarkets += 1
                }
            }
            if (hasPinnacle) pinnacleEvents += 1
        }
        remainingCredits = response.remaining
        OddsApiProbeResult(
            events = events.length(),
            pinnacleEvents = pinnacleEvents,
            completeOneXTwoMarkets = completeMarkets,
            creditsRemaining = response.remaining,
            creditsUsed = response.used,
            lastRequestCost = response.last
        )
    }

    internal fun creditReserveForTest(): Int = reserveCredits

    private data class Response(
        val body: String,
        val remaining: Int?,
        val used: Int?,
        val last: Int?
    )

    private fun request(
        path: String,
        parameters: Map<String, String>,
        quotaCost: Int
    ): Response {
        val query = parameters.entries.joinToString("&") { (key, value) ->
            "${URLEncoder.encode(key, "UTF-8")}=${URLEncoder.encode(value, "UTF-8")}"
        }
        val url = URL("https://api.the-odds-api.com/v4$path" + if (query.isBlank()) "" else "?$query")
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("x-api-key", apiKey)
            val status = try {
                connection.responseCode
            } catch (error: IOException) {
                if (quotaCost > 0) remainingCredits = null
                throw IllegalStateException("The Odds API connection failed; refresh quota before retrying.", error)
            }
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val bytes = try {
                stream?.use { input ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(8_192)
                    var total = 0
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > 8_000_000) {
                            if (quotaCost > 0) remainingCredits = null
                            throw IllegalStateException("Odds API response exceeded 8 MB; refresh quota before retrying.")
                        }
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray()
                } ?: ByteArray(0)
            } catch (error: IOException) {
                if (quotaCost > 0) remainingCredits = null
                throw IllegalStateException("The Odds API response was interrupted; refresh quota before retrying.", error)
            }
            if (status !in 200..299) {
                remainingCredits = if (status == 429) 0 else null
                val safeMessage = when (status) {
                    401, 403 -> "The Odds API rejected the key or account authorization (HTTP $status)."
                    429 -> "The Odds API rate or usage limit was reached (HTTP 429)."
                    else -> "The Odds API request failed (HTTP $status); quota must be refreshed."
                }
                throw IllegalStateException(safeMessage)
            }
            val remaining = connection.getHeaderField("x-requests-remaining")?.toIntOrNull()
            val used = connection.getHeaderField("x-requests-used")?.toIntOrNull()
            val last = connection.getHeaderField("x-requests-last")?.toIntOrNull()
            if (quotaCost > 0 && (remaining == null || last == null)) {
                remainingCredits = null
                throw IllegalStateException("Quota headers missing; further odds requests are blocked.")
            }
            if (remaining != null) remainingCredits = remaining
            return Response(String(bytes, Charsets.UTF_8), remaining, used, last)
        } finally {
            connection.disconnect()
        }
    }
}