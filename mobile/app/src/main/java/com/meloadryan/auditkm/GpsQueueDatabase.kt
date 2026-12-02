package com.meloadryan.auditkm

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

internal class GpsQueueDatabase(context: Context) : SQLiteOpenHelper(context, databasePath(context), null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE queue_points (
                sequence INTEGER PRIMARY KEY AUTOINCREMENT,
                trip_id INTEGER NOT NULL CHECK(trip_id > 0),
                point_id TEXT NOT NULL,
                payload TEXT NOT NULL,
                UNIQUE(trip_id, point_id)
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX queue_trip_order ON queue_points(trip_id, sequence)")
        db.execSQL("""
            CREATE TABLE queue_state (
                trip_id INTEGER PRIMARY KEY,
                legacy_imported INTEGER NOT NULL,
                last_confirmed_ms INTEGER NOT NULL DEFAULT 0
            )
        """.trimIndent())
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("A fila GPS precisa de uma migração compatível. Não apague os dados do aplicativo.")
    }

    private companion object {
        fun databasePath(context: Context): String {
            val folder = File(context.noBackupFilesDir, "gps")
            check(folder.isDirectory || folder.mkdirs()) { "Não foi possível preparar a fila GPS." }
            return File(folder, "queue-v1.sqlite3").absolutePath
        }
    }
}
