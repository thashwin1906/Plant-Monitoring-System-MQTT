package com.example.mqtttemp

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.concurrent.Executors

/**
 * Rolling history on the phone (SQLite file inside the app).
 * - at most one point per signal every SAVE_EVERY_MS
 * - anything older than KEEP_HOURS is deleted automatically
 */
class HistoryStore(ctx: Context) : SQLiteOpenHelper(ctx, "history.db", null, 1) {
    companion object {
        const val SAVE_EVERY_MS = 10_000L
        const val KEEP_HOURS = 24
    }

    private val io = Executors.newSingleThreadExecutor()
    private val lastSaved = HashMap<String, Long>()
    private var lastPurge = 0L

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE readings(tag TEXT NOT NULL, ts INTEGER NOT NULL, v REAL NOT NULL)")
        db.execSQL("CREATE INDEX idx_tag_ts ON readings(tag, ts)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    fun save(tag: String, value: Double) {
        val now = System.currentTimeMillis()
        synchronized(lastSaved) {
            if (now - (lastSaved[tag] ?: 0L) < SAVE_EVERY_MS) return
            lastSaved[tag] = now
        }
        io.execute {
            val cv = ContentValues().apply { put("tag", tag); put("ts", now); put("v", value) }
            writableDatabase.insert("readings", null, cv)
            if (now - lastPurge > 10 * 60 * 1000L) { lastPurge = now; purge() }
        }
    }

    fun purgeNow() { io.execute { purge() } }

    private fun purge() {
        val cutoff = System.currentTimeMillis() - KEEP_HOURS * 3_600_000L
        writableDatabase.delete("readings", "ts < ?", arrayOf(cutoff.toString()))
    }

    /** Call from a background thread. */
    fun query(tag: String, sinceMs: Long): List<Pair<Long, Double>> {
        val out = ArrayList<Pair<Long, Double>>()
        readableDatabase.rawQuery(
            "SELECT ts, v FROM readings WHERE tag=? AND ts>=? ORDER BY ts",
            arrayOf(tag, sinceMs.toString())
        ).use { c -> while (c.moveToNext()) out.add(Pair(c.getLong(0), c.getDouble(1))) }
        return out
    }
}
