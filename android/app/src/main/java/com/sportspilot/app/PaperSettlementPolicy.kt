package com.sportspilot.app

/**
 * Deterministic gross-return rules for a single, fully settled PAPER selection.
 * Returns null for unsupported outcomes or invalid monetary inputs.
 */
internal object PaperSettlementPolicy {
    fun expectedGrossReturn(outcome: String, stake: Double, decimalOdds: Double): Double? {
        if (!stake.isFinite() || stake <= 0.0 || !decimalOdds.isFinite() || decimalOdds <= 1.0) return null
        val result = when (outcome) {
            "won" -> stake * decimalOdds
            "lost" -> 0.0
            "void", "push" -> stake
            else -> return null
        }
        return result.takeIf { it.isFinite() && it >= 0.0 }
    }
}
