package com.sportspilot.app

/**
 * Fail-closed bridge between persisted provider quotes and the quantitative engine.
 * A quote can be staged only when its identity, status and receive-time freshness
 * are valid. A model prediction and Rust Risk Engine authorization are mandatory
 * before any PAPER bet can be created; this Android shell does not fabricate either.
 */
data class PaperQuoteCandidate(
    val quoteKey: String,
    val fixtureId: String,
    val marketId: String,
    val selectionId: String,
    val decimalOdds: Double,
    val receivedAtMs: Long,
    val isOpen: Boolean
)

sealed interface PaperQuoteGateResult {
    data class Staged(val candidate: PaperQuoteCandidate, val quoteAgeMs: Long) : PaperQuoteGateResult
    data class Rejected(val reason: String) : PaperQuoteGateResult
}

object PaperQuoteGate {
    fun evaluate(
        quote: CurrentQuoteRecord,
        nowMs: Long,
        maxAgeMs: Long
    ): PaperQuoteGateResult {
        if (quote.quoteKey.isBlank() || quote.fixtureId.isBlank() ||
            quote.marketId.isBlank() || quote.selectionId.isBlank()
        ) return PaperQuoteGateResult.Rejected("missing_quote_identity")
        if (nowMs < 0L || maxAgeMs <= 0L || quote.lastSeenAtMs <= 0L) {
            return PaperQuoteGateResult.Rejected("invalid_quote_timestamp")
        }
        if (quote.lastSeenAtMs > nowMs) return PaperQuoteGateResult.Rejected("future_quote")
        val age = nowMs - quote.lastSeenAtMs
        if (age > maxAgeMs) return PaperQuoteGateResult.Rejected("stale_quote")
        if (!quote.decimalOdds.isFinite() || quote.decimalOdds <= 1.0) {
            return PaperQuoteGateResult.Rejected("invalid_decimal_odds")
        }
        if (!quote.isOpen) return PaperQuoteGateResult.Rejected("market_suspended")
        return PaperQuoteGateResult.Staged(
            PaperQuoteCandidate(
                quoteKey = quote.quoteKey,
                fixtureId = quote.fixtureId,
                marketId = quote.marketId,
                selectionId = quote.selectionId,
                decimalOdds = quote.decimalOdds,
                receivedAtMs = quote.lastSeenAtMs,
                isOpen = quote.isOpen
            ),
            quoteAgeMs = age
        )
    }
}
