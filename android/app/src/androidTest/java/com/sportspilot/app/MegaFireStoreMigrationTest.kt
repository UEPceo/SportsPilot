package com.sportspilot.app

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MegaFireStoreMigrationTest {
    @Test
    fun v2MigrationAddsFireVerificationAndKeepsSessionIsolation() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        context.deleteDatabase("mega_fire.db")
        val path = context.getDatabasePath("mega_fire.db")
        path.parentFile?.mkdirs()
        val legacy = SQLiteDatabase.openOrCreateDatabase(path, null)
        legacy.execSQL(
            """CREATE TABLE spins(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                pocket INTEGER NOT NULL CHECK(pocket BETWEEN 0 AND 36),
                fire_numbers TEXT NOT NULL,
                timestamp_ms INTEGER NOT NULL,
                confidence REAL NOT NULL,
                confirmed INTEGER NOT NULL,
                source TEXT NOT NULL,
                session_id TEXT NOT NULL DEFAULT 'legacy',
                event_key TEXT NOT NULL UNIQUE
            )"""
        )
        legacy.execSQL("CREATE INDEX idx_spins_timestamp ON spins(timestamp_ms)")
        legacy.execSQL("CREATE INDEX idx_spins_session_time ON spins(session_id,timestamp_ms)")
        legacy.insertOrThrow("spins", null, ContentValues().apply {
            put("pocket", 7)
            put("fire_numbers", "")
            put("timestamp_ms", 1000L)
            put("confidence", 1.0)
            put("confirmed", 1)
            put("source", "legacy")
            put("session_id", "legacy-session")
            put("event_key", "legacy-session:1000:7:legacy")
        })
        legacy.version = 2
        legacy.close()

        val store = MegaFireStore(context)
        try {
            val migrated = JSONArray(store.exportJson("legacy-session"))
            assertEquals(1, migrated.length())
            assertFalse(migrated.getJSONObject(0).getBoolean("fire_confirmed"))

            assertTrue(store.insert(MegaFireSpin(
                pocket = 12,
                fireNumbers = listOf(3, 9),
                timestampMs = 2000L,
                sessionId = "legacy-session",
                fireConfirmed = true
            )))
            val updated = JSONArray(store.exportJson("legacy-session"))
            assertEquals(2, updated.length())
            assertTrue(updated.getJSONObject(1).getBoolean("fire_confirmed"))
            assertEquals(2, JSONArray(store.exportJson("other-session")).length().let { 0 })
        } finally {
            store.close()
            context.deleteDatabase("mega_fire.db")
        }
    }
}
