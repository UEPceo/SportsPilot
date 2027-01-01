package com.sportspilot.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

data class MegaFireSpin(
    val pocket: Int, val fireNumbers: List<Int>, val timestampMs: Long,
    val confidence: Double = 1.0, val confirmed: Boolean = true, val source: String = "manual"
)

class MegaFireStore(context: Context) : SQLiteOpenHelper(context, "mega_fire.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE spins(id INTEGER PRIMARY KEY AUTOINCREMENT,
            pocket INTEGER NOT NULL CHECK(pocket BETWEEN 0 AND 36), fire_numbers TEXT NOT NULL,
            timestamp_ms INTEGER NOT NULL, confidence REAL NOT NULL, confirmed INTEGER NOT NULL,
            source TEXT NOT NULL)""")
        db.execSQL("CREATE INDEX idx_spins_timestamp ON spins(timestamp_ms)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    @Synchronized fun insert(spin: MegaFireSpin) {
        require(spin.pocket in 0..36 && spin.fireNumbers.all { it in 0..36 })
        val values = ContentValues().apply {
            put("pocket", spin.pocket); put("fire_numbers", spin.fireNumbers.distinct().joinToString(","))
            put("timestamp_ms", spin.timestampMs); put("confidence", spin.confidence)
            put("confirmed", if (spin.confirmed) 1 else 0); put("source", spin.source)
        }
        writableDatabase.insertOrThrow("spins", null, values)
    }
    @Synchronized fun exportJson(): String {
        val out = JSONArray()
        readableDatabase.rawQuery("SELECT pocket,fire_numbers,timestamp_ms,confidence,confirmed,source FROM spins ORDER BY id", null).use { c ->
            while (c.moveToNext()) {
                val fires = JSONArray()
                c.getString(1).split(",").filter { it.isNotBlank() }.forEach { fires.put(it.toInt()) }
                out.put(JSONObject().apply {
                    put("pocket", c.getInt(0)); put("fire_numbers", fires); put("timestamp_ms", c.getLong(2))
                    put("confidence", c.getDouble(3)); put("confirmed", c.getInt(4) == 1); put("source", c.getString(5))
                })
            }
        }
        return out.toString()
    }
    @Synchronized fun count(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM spins", null).use { c -> return if (c.moveToFirst()) c.getInt(0) else 0 }
    }
    @Synchronized fun topNumbers(limit: Int = 3): List<Pair<Int, Int>> {
        val counts = IntArray(37)
        readableDatabase.rawQuery("SELECT pocket,COUNT(*) FROM spins WHERE confirmed=1 GROUP BY pocket", null).use { c ->
            while (c.moveToNext()) counts[c.getInt(0)] = c.getInt(1)
        }
        return counts.indices.map { it to counts[it] }.sortedWith(compareByDescending<Pair<Int,Int>> { it.second }.thenBy { it.first }).take(limit)
    }
}
