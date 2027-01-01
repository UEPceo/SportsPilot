package com.sportspilot.app

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap

data class BwinApiPage(
    val items: List<JSONObject>,
    val count: Int,
    val responseType: String,
    val nextUrl: String?
)

data class BwinSyncSummary(
    val sportsDiscovered: Int,
    val fixturesReceived: Int,
    val marketsReceived: Int,
    val pricedSelectionsReceived: Int,
    val failedSports: List<String>
)

class BwinApiException(message: String, val retryable: Boolean = false) : RuntimeException(message)

class BwinSportsApiClient(context: Context) {
    private val appContext = context.applicationContext
    private val baseUrl = "https://sportsapi.bwin.es"
    private val country = "es"
    private val language = "es"
    companion object {
        // Shared across Worker and foreground Service instances to enforce one session per endpoint/sport.
        private val endpointLocks = ConcurrentHashMap<String, Mutex>()
        private val rateLocks = ConcurrentHashMap<String, Mutex>()
        private val lastRequestAt = ConcurrentHashMap<String, Long>()
        private val globalRequestLock = Mutex()
        private val requestTimes = ArrayDeque<Long>()
        private val fixtureCache = ConcurrentHashMap<String, JSONObject>()
        private val scoreboardCache = ConcurrentHashMap<String, JSONObject>()
    }

    suspend fun getSports(): BwinApiPage = getPage(
        endpoint = "sports",
        sportId = "",
        path = "/offer/api/$country/sports",
        params = mapOf("language" to language),
        minimumIntervalMs = 1_000L
    )

    suspend fun getCompetitions(sportId: String): BwinApiPage {
        require(sportId.isNotBlank())
        return getPage(
            endpoint = "competitions",
            sportId = sportId,
            path = "/offer/api/$sportId/$country/competitions",
            params = mapOf("participants" to "true", "language" to language),
            minimumIntervalMs = 1_000L
        )
    }

    suspend fun getFixtures(
        sportId: String,
        inPlay: Boolean? = null,
        onlyMainMarkets: Boolean = false,
        nextUrl: String? = null
    ): BwinApiPage {
        require(sportId.isNotBlank())
        val params = mutableMapOf(
            "language" to language,
            "onlyMainMarkets" to onlyMainMarkets.toString()
        )
        if (inPlay != null) params["isInPlay"] = inPlay.toString()
        val path = "/offer/api/$sportId/$country/fixtures"
        val page = getPage(
            endpoint = "fixtures",
            sportId = sportId,
            path = path,
            params = params,
            nextUrl = nextUrl,
            minimumIntervalMs = 2_000L
        )
        mergeFixtureCache(sportId, page)
        return page
    }


    suspend fun getScoreboards(
        sportId: String,
        fixtureIds: List<String> = emptyList(),
        nextUrl: String? = null
    ): BwinApiPage {
        require(sportId.isNotBlank())
        val params = if (fixtureIds.isEmpty()) emptyMap() else mapOf("fixtureIds" to fixtureIds.joinToString(","))
        val path = "/offer/api/$sportId/$country/scoreboards"
        val page = getPage(
            endpoint = "scoreboards", sportId = sportId, path = path, params = params,
            nextUrl = nextUrl, minimumIntervalMs = 2_000L
        )
        mergeScoreboardCache(sportId, page)
        return page
    }

    fun cachedScoreboards(sportId: String): List<JSONObject> =
        scoreboardCache.filterKeys { it.startsWith("$sportId:") }.values.toList()

    private fun mergeScoreboardCache(sportId: String, page: BwinApiPage) {
        val prefix = "$sportId:"
        if (page.responseType == "full") scoreboardCache.keys.filter { it.startsWith(prefix) }.forEach(scoreboardCache::remove)
        page.items.forEach { item ->
            val ids = item.optJSONArray("id") ?: return@forEach
            val id = (0 until ids.length()).asSequence().mapNotNull { ids.optJSONObject(it) }
                .map { it.optString("full").ifBlank { it.optString("entityId") } }
                .firstOrNull { it.isNotBlank() } ?: return@forEach
            scoreboardCache[prefix + id] = item
        }
    }

    suspend fun syncCurrentOffer(): BwinSyncSummary {
        val sports = getSports().items
        var fixtureCount = 0
        var marketCount = 0
        var pricedSelectionCount = 0
        val failures = mutableListOf<String>()
        for (sport in sports) {
            val sportId = sport.optString("id")
            if (sportId.isBlank()) continue
            try {
                val page = getFixtures(sportId, onlyMainMarkets = false)
                fixtureCount += page.items.size
                for (fixture in page.items) {
                    val markets = fixture.optJSONArray("markets") ?: JSONArray()
                    marketCount += markets.length()
                    for (marketIndex in 0 until markets.length()) {
                        val market = markets.optJSONObject(marketIndex) ?: continue
                        val options = market.optJSONArray("options") ?: JSONArray()
                        for (optionIndex in 0 until options.length()) {
                            val option = options.optJSONObject(optionIndex) ?: continue
                            val prices = option.optJSONArray("price") ?: JSONArray()
                            for (priceIndex in 0 until prices.length()) {
                                val price = prices.optJSONObject(priceIndex) ?: continue
                                val odds = price.optDouble("odds", Double.NaN)
                                if (odds.isFinite() && odds > 1.0) pricedSelectionCount += 1
                            }
                        }
                    }
                }
            } catch (error: Exception) {
                failures += "$sportId: " + (error.message ?: "provider request failed")
            }
        }
        return BwinSyncSummary(
            sportsDiscovered = sports.size,
            fixturesReceived = fixtureCount,
            marketsReceived = marketCount,
            pricedSelectionsReceived = pricedSelectionCount,
            failedSports = failures
        )
    }

    fun cachedFixtures(): List<JSONObject> = fixtureCache.values.toList()

    private suspend fun getPage(
        endpoint: String,
        sportId: String,
        path: String,
        params: Map<String, String>,
        nextUrl: String? = null,
        minimumIntervalMs: Long
    ): BwinApiPage {
        val credentials = BwinCredentialStore.load(appContext)
            ?: throw BwinApiException("Bwin credentials are not configured")
        if (!BwinCredentialStore.isEntainApprovalConfirmed(appContext)) {
            throw BwinApiException("Entain partner approval has not been confirmed")
        }
        val endpointKey = "$endpoint:$sportId"
        val rateScopeSport = if (endpoint == "sports" || endpoint == "competitions") "" else sportId
        val rateKey = "$endpoint:$rateScopeSport:$language"
        val endpointMutex = endpointLocks.computeIfAbsent(endpointKey) { Mutex() }
        val rateMutex = rateLocks.computeIfAbsent(rateKey) { Mutex() }
        return endpointMutex.withLock {
            rateMutex.withLock {
                val last = lastRequestAt[rateKey]
                if (last != null) {
                    val remaining = minimumIntervalMs - (SystemClock.elapsedRealtime() - last)
                    if (remaining > 0) delay(remaining)
                }
                enforceGlobalRequestLimit()
                val requestUrl = if (nextUrl == null) buildUrl(path, params)
                    else validateContinuation(nextUrl, path)
                val payload = withContext(Dispatchers.IO) { executeGet(requestUrl, credentials) }
                lastRequestAt[rateKey] = SystemClock.elapsedRealtime()
                parsePage(payload, path)
            }
        }
    }

    private suspend fun enforceGlobalRequestLimit() {
        globalRequestLock.withLock {
            var now = SystemClock.elapsedRealtime()
            while (requestTimes.isNotEmpty() &&
                now - (requestTimes.peekFirst() ?: now) >= 5_000L
            ) requestTimes.removeFirst()
            if (requestTimes.size >= 200) {
                val waitMs = 5_000L - (now - (requestTimes.peekFirst() ?: now))
                if (waitMs > 0) delay(waitMs)
                now = SystemClock.elapsedRealtime()
                while (requestTimes.isNotEmpty() &&
                    now - (requestTimes.peekFirst() ?: now) >= 5_000L
                ) requestTimes.removeFirst()
            }
            requestTimes.addLast(now)
        }
    }

    private fun executeGet(requestUrl: String, credentials: BwinCredentials): JSONObject {
        val connection = URL(requestUrl).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "GET"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Accept-Language", language)
            connection.setRequestProperty("AccessId", credentials.accessId)
            connection.setRequestProperty("AccessIdToken", credentials.accessIdToken)
            connection.setRequestProperty("User-Agent", "SportsPilot-Android/0.1")
            val status = connection.responseCode
            if (status != HttpURLConnection.HTTP_OK) {
                throw BwinApiException(
                    "Bwin API returned HTTP $status",
                    retryable = status == 429 || status >= 500
                )
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            return try {
                JSONObject(body)
            } catch (error: Exception) {
                throw BwinApiException("Bwin API returned invalid JSON")
            }
        } catch (error: BwinApiException) {
            throw error
        } catch (error: Exception) {
            throw BwinApiException("Bwin API transport failed", retryable = true)
        } finally {
            connection.disconnect()
        }
    }

    private fun buildUrl(path: String, params: Map<String, String>): String {
        val query = params.entries.joinToString("&") { (key, value) ->
            encode(key) + "=" + encode(value)
        }
        return "$baseUrl$path?$query"
    }

    private fun validateContinuation(nextUrl: String, expectedPath: String): String {
        val resolved = URI(baseUrl).resolve(nextUrl)
        if (resolved.scheme != "https" || resolved.host != URI(baseUrl).host ||
            resolved.path != expectedPath
        ) throw BwinApiException("Bwin continuation URL is outside the requested endpoint")
        return resolved.toString()
    }

    private fun parsePage(payload: JSONObject, expectedPath: String): BwinApiPage {
        val rawItems = payload.optJSONArray("items") ?: JSONArray()
        val items = buildList {
            for (index in 0 until rawItems.length()) {
                rawItems.optJSONObject(index)?.let(::add)
            }
        }
        val count = payload.optInt("count", items.size)
        if (count < 0) throw BwinApiException("Bwin API returned invalid item count")
        val responseType = payload.optString("type", "Full").lowercase()
        if (responseType != "full" && responseType != "delta") {
            throw BwinApiException("Bwin API returned an unknown response type")
        }
        val rawNext = payload.optString("next").takeIf { it.isNotBlank() }
        val next = rawNext?.let { validateContinuation(it, expectedPath) }
        return BwinApiPage(items, count, responseType, next)
    }

    private fun mergeFixtureCache(sportId: String, page: BwinApiPage) {
        val prefix = "$sportId:"
        if (page.responseType == "full") {
            fixtureCache.keys.filter { it.startsWith(prefix) }.forEach(fixtureCache::remove)
        }
        for (fixture in page.items) {
            val ids = fixture.optJSONArray("id") ?: continue
            var id = ""
            for (index in 0 until ids.length()) {
                val item = ids.optJSONObject(index) ?: continue
                id = item.optString("full").ifBlank { item.optString("entityId") }
                if (id.isNotBlank()) break
            }
            if (id.isNotBlank()) fixtureCache["$sportId:$id"] = fixture
        }
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name())
}
