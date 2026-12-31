package com.sportspilot.app

import org.json.JSONArray
import org.json.JSONObject

/**
 * Maps the documented Entain Scoreboard contract. The provider does not publish a
 * per-update sequence or publication timestamp; Room assigns a local sequence and
 * capture time is used for freshness. Unknown score/time fields remain null.
 */
object BwinScoreboardNormalizer {
    fun normalize(sportId: String, items: List<JSONObject>, receivedAtMs: Long): List<InPlayEventStateInput> {
        require(sportId.isNotBlank() && receivedAtMs > 0L)
        return items.mapNotNull { item ->
            val ids = item.optJSONArray("id") ?: return@mapNotNull null
            val sourceEventId = (0 until ids.length()).asSequence()
                .mapNotNull { ids.optJSONObject(it) }
                .map { it.optString("full").ifBlank { it.optString("entityId") } }
                .firstOrNull { it.isNotBlank() } ?: return@mapNotNull null
            val state = item.optString("state").trim().lowercase()
            val period = item.optString("period").trim().lowercase()
            val phase = when {
                state in setOf("finished", "resulted", "settled") -> "finished"
                state == "suspended" -> "suspended"
                state != "started" -> return@mapNotNull null
                period.contains("half-time") || period.contains("halftime") -> "half_time"
                period.contains("first half") || period.contains("1st half") -> "first_half"
                period.contains("second half") || period.contains("2nd half") -> "second_half"
                period.contains("extra") -> "extra_time"
                period.contains("break") || period.contains("interval") -> "break"
                else -> "in_progress"
            }
            val score = parseScore(item.optString("score"))
            val time = item.optJSONArray("time")?.optJSONObject(0)
            val minute = time?.takeIf { it.has("minutes") && !it.isNull("minutes") }
                ?.optInt("minutes")?.takeIf { it in 0..300 }
            InPlayEventStateInput(
                eventId = "$sportId:$sourceEventId",
                sportId = sportId,
                sourceId = "bwin",
                sourceEventId = sourceEventId,
                observedAtMs = receivedAtMs,
                receivedAtMs = receivedAtMs,
                phase = phase,
                minute = minute,
                homeScore = score?.first,
                awayScore = score?.second,
                homeRedCards = null,
                awayRedCards = null,
                evidenceJson = item.toString()
            )
        }
    }

    private fun parseScore(raw: String): Pair<Int, Int>? {
        val match = Regex("^\\s*(\\d{1,2})\\s*:\\s*(\\d{1,2})\\s*$").matchEntire(raw) ?: return null
        val home = match.groupValues[1].toIntOrNull() ?: return null
        val away = match.groupValues[2].toIntOrNull() ?: return null
        return if (home in 0..99 && away in 0..99) home to away else null
    }
}
