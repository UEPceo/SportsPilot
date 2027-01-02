package com.sportspilot.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

data class MegaFireSpin(
    val pocket: Int, val fireNumbers: List<Int>, val timestampMs: Long,
    val confidence: Double = 1.0, val confirmed: Boolean = true, val source: String = "manual",
    val sessionId: String = "manual",
    val fireConfirmed: Boolean = true
) {
    val eventKey: String get() = "$sessionId:$timestampMs:$pocket:$source"
}

class MegaFireStore(context: Context) : SQLiteOpenHelper(context, "mega_fire.db", null, 3) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE spins(id INTEGER PRIMARY KEY AUTOINCREMENT,
            pocket INTEGER NOT NULL CHECK(pocket BETWEEN 0 AND 36), fire_numbers TEXT NOT NULL,
            timestamp_ms INTEGER NOT NULL, confidence REAL NOT NULL, confirmed INTEGER NOT NULL,
            source TEXT NOT NULL, session_id TEXT NOT NULL DEFAULT 'legacy',
            event_key TEXT NOT NULL UNIQUE, fire_confirmed INTEGER NOT NULL DEFAULT 0)""")
        db.execSQL("CREATE INDEX idx_spins_timestamp ON spins(timestamp_ms)")
        db.execSQL("CREATE INDEX idx_spins_session_time ON spins(session_id,timestamp_ms)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE spins ADD COLUMN session_id TEXT NOT NULL DEFAULT 'legacy'")
            db.execSQL("ALTER TABLE spins ADD COLUMN event_key TEXT")
            db.execSQL("UPDATE spins SET event_key = 'legacy:' || id")
            db.execSQL("CREATE UNIQUE INDEX idx_spins_event_key ON spins(event_key)")
            db.execSQL("CREATE INDEX idx_spins_session_time ON spins(session_id,timestamp_ms)")
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE spins ADD COLUMN fire_confirmed INTEGER NOT NULL DEFAULT 0")
        }
    }
    @Synchronized fun insert(spin: MegaFireSpin): Boolean {
        require(spin.pocket in 0..36 && spin.fireNumbers.all { it in 0..36 })
        require(spin.confidence.isFinite() && spin.confidence in 0.0..1.0)
        val values = ContentValues().apply {
            put("pocket", spin.pocket); put("fire_numbers", spin.fireNumbers.distinct().joinToString(","))
            put("timestamp_ms", spin.timestampMs); put("confidence", spin.confidence)
            put("confirmed", if (spin.confirmed) 1 else 0); put("source", spin.source)
            put("session_id", spin.sessionId); put("event_key", spin.eventKey)
            put("fire_confirmed", if (spin.fireConfirmed) 1 else 0)
        }
        return writableDatabase.insertWithOnConflict("spins", null, values, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }
    @Synchronized fun latestSessionId(): String? {
        readableDatabase.rawQuery("SELECT session_id FROM spins ORDER BY id DESC LIMIT 1", null).use { c ->
            return if (c.moveToFirst()) c.getString(0) else null
        }
    }
    @Synchronized fun exportJson(sessionId: String? = null): String {
        val out = JSONArray()
        val sql = if (sessionId == null) "SELECT pocket,fire_numbers,timestamp_ms,confidence,confirmed,source,session_id,fire_confirmed FROM spins ORDER BY id"
            else "SELECT pocket,fire_numbers,timestamp_ms,confidence,confirmed,source,session_id,fire_confirmed FROM spins WHERE session_id=? ORDER BY id"
        readableDatabase.rawQuery(sql, if (sessionId == null) null else arrayOf(sessionId)).use { c ->
            while (c.moveToNext()) {
                val fires = JSONArray()
                c.getString(1).split(",").filter { it.isNotBlank() }.forEach { fires.put(it.toInt()) }
                out.put(JSONObject().apply {
                    put("pocket", c.getInt(0)); put("fire_numbers", fires); put("timestamp_ms", c.getLong(2))
                    put("confidence", c.getDouble(3)); put("confirmed", c.getInt(4) == 1); put("source", c.getString(5)); put("session_id", c.getString(6))
                    put("fire_confirmed", c.getInt(7) == 1)
                })
            }
        }
        return out.toString()
    }
    @Synchronized fun count(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM spins", null).use { c -> return if (c.moveToFirst()) c.getInt(0) else 0 }
    }
    @Synchronized fun latestSessionCount(): Int {
        val sessionId = latestSessionId() ?: return 0
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM spins WHERE confirmed=1 AND session_id=?",
            arrayOf(sessionId)
        ).use { c -> return if (c.moveToFirst()) c.getInt(0) else 0 }
    }
    @Synchronized fun latestSessionFireObservationCount(): Int {
        val sessionId = latestSessionId() ?: return 0
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM spins WHERE confirmed=1 AND fire_confirmed=1 AND session_id=?",
            arrayOf(sessionId)
        ).use { c -> return if (c.moveToFirst()) c.getInt(0) else 0 }
    }
    @Synchronized fun topFireNumbers(limit: Int = 5): List<Pair<Int, Int>> {
        val sessionId = latestSessionId() ?: return emptyList()
        val counts = IntArray(37)
        readableDatabase.rawQuery(
            "SELECT fire_numbers FROM spins WHERE confirmed=1 AND fire_confirmed=1 AND session_id=? ORDER BY timestamp_ms",
            arrayOf(sessionId)
        ).use { c ->
            while (c.moveToNext()) {
                c.getString(0).split(",").mapNotNull { it.toIntOrNull() }
                    .filter { it in 0..36 }.distinct().forEach { counts[it]++ }
            }
        }
        return counts.indices.map { it to counts[it] }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<Int,Int>> { it.second }.thenBy { it.first })
            .take(limit)
    }
    @Synchronized fun topNumbers(limit: Int = 5): List<Pair<Int, Int>> {
        val counts = IntArray(37)
        val sessionId = latestSessionId() ?: return emptyList()
        readableDatabase.rawQuery(
            "SELECT pocket,COUNT(*) FROM spins WHERE confirmed=1 AND session_id=? GROUP BY pocket",
            arrayOf(sessionId)
        ).use { c ->
            while (c.moveToNext()) counts[c.getInt(0)] = c.getInt(1)
        }
        return counts.indices.map { it to counts[it] }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<Int,Int>> { it.second }.thenBy { it.first })
            .take(limit)
    }
}
