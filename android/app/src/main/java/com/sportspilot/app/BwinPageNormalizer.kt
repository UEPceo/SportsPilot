package com.sportspilot.app

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

data class NormalizedBwinPage(
    val fixtures: List<FixtureRecord>,
    val markets: List<MarketRecord>,
    val quotes: List<CurrentQuoteRecord>,
    val snapshots: List<QuoteSnapshotRecord>
)

object BwinPageNormalizer {
    fun normalize(sportId: String, items: List<JSONObject>, receivedAtMs: Long): NormalizedBwinPage {
        val fixtures = mutableListOf<FixtureRecord>()
        val markets = mutableListOf<MarketRecord>()
        val quotes = mutableListOf<CurrentQuoteRecord>()
        val snapshots = mutableListOf<QuoteSnapshotRecord>()

        items.forEach { fixture ->
            val fixtureOpen = fixture.optBoolean("isOpenForBetting", false)
            val fixtureId = entityId(fixture, "fixture") ?: return@forEach
            fixtures += FixtureRecord(
                fixtureId = "$sportId:$fixtureId",
                sportId = sportId,
                rawJson = fixture.toString(),
                lastSeenAtMs = receivedAtMs
            )
            val rawMarkets = fixture.optJSONArray("markets") ?: JSONArray()
            for (marketIndex in 0 until rawMarkets.length()) {
                val market = rawMarkets.optJSONObject(marketIndex) ?: continue
                val marketId = entityId(market, "market-$marketIndex") ?: continue
                val scopedMarketId = "$sportId:$fixtureId:$marketId"
                markets += MarketRecord(
                    marketId = scopedMarketId,
                    fixtureId = "$sportId:$fixtureId",
                    rawJson = market.toString(),
                    lastSeenAtMs = receivedAtMs
                )
                val options = market.optJSONArray("options") ?: JSONArray()
                for (optionIndex in 0 until options.length()) {
                    val option = options.optJSONObject(optionIndex) ?: continue
                    val selectionId = entityId(option, "selection-$optionIndex") ?: continue
                    val prices = option.optJSONArray("price") ?: continue
                    for (priceIndex in 0 until prices.length()) {
                        val price = prices.optJSONObject(priceIndex) ?: continue
                        val odds = price.optDouble("odds", Double.NaN)
                        if (!odds.isFinite() || odds <= 1.0) continue
                        val priceType = price.optString("type").ifBlank { "default" }
                        val scopedSelectionId = "$sportId:$fixtureId:$marketId:$selectionId:$priceType"
                        val raw = price.toString()
                        val providerTimestamp = optionalEpochMillis(price)
                        val quoteKey = scopedSelectionId
                        quotes += CurrentQuoteRecord(
                            quoteKey = quoteKey,
                            fixtureId = "$sportId:$fixtureId",
                            marketId = scopedMarketId,
                            selectionId = scopedSelectionId,
                            priceType = priceType,
                            decimalOdds = odds,
                            isOpen = fixtureOpen &&
                                market.optBoolean("isOpenForBetting", false) &&
                                option.optBoolean("isOpenForBetting", false) &&
                                !price.optBoolean("isSuspended", false) &&
                                !option.optBoolean("isSuspended", false) &&
                                !market.optBoolean("isSuspended", false),
                            rawJson = raw,
                            lastSeenAtMs = receivedAtMs,
                            providerTimestampMs = providerTimestamp
                        )
                        val snapshotId = sha256(
                            "$scopedSelectionId|$odds|$raw|$receivedAtMs"
                        )
                        snapshots += QuoteSnapshotRecord(
                            snapshotId = snapshotId,
                            fixtureId = "$sportId:$fixtureId",
                            marketId = scopedMarketId,
                            selectionId = scopedSelectionId,
                            priceType = priceType,
                            decimalOdds = odds,
                            receivedAtMs = receivedAtMs,
                            providerTimestampMs = providerTimestamp,
                            rawJson = raw
                        )
                    }
                }
            }
        }
        return NormalizedBwinPage(fixtures, markets, quotes, snapshots)
    }

    private fun entityId(json: JSONObject, fallback: String): String? {
        val ids = json.optJSONArray("id")
        if (ids != null) {
            for (index in 0 until ids.length()) {
                val item = ids.optJSONObject(index) ?: continue
                val id = item.optString("full").ifBlank { item.optString("entityId") }
                if (id.isNotBlank()) return id
            }
        }
        val direct = json.optString("id")
        return direct.takeIf { it.isNotBlank() } ?: fallback
    }

    private fun optionalEpochMillis(price: JSONObject): Long? {
        val raw = price.opt("timestampMs") ?: price.opt("lastUpdateMs") ?: return null
        return when (raw) {
            is Number -> raw.toLong().takeIf { it > 0L }
            is String -> raw.toLongOrNull()?.takeIf { it > 0L }
            else -> null
        }
    }

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
