package com.meloadryan.auditkm

import android.content.ContentValues
import android.content.Context
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.util.UUID

internal data class TripQueueStatus(val pendingCount: Int, val lastConfirmedAt: Instant?)

internal object TripPointQueue {
    private inline fun <T> transaction(context: Context, block: (SQLiteDatabase) -> T): T =
        GpsQueueDatabase(context).use { helper ->
            val database = helper.writableDatabase
            database.beginTransaction()
            try {
                val result = block(database)
                database.setTransactionSuccessful()
                result
            } finally {
                database.endTransaction()
            }
        }

    private fun normalized(point: JSONObject): JSONObject = JSONObject(point.toString()).apply {
        put("point_id", UUID.fromString(getString("point_id")).toString())
        val latitude = BigDecimal(getString("latitude"))
        val longitude = BigDecimal(getString("longitude"))
        require(latitude >= BigDecimal(-90) && latitude <= BigDecimal(90))
        require(longitude >= BigDecimal(-180) && longitude <= BigDecimal(180))
        put("latitude", latitude.setScale(7, RoundingMode.HALF_UP).toPlainString())
        put("longitude", longitude.setScale(7, RoundingMode.HALF_UP).toPlainString())
        if (isNull("accuracy_m")) put("accuracy_m", JSONObject.NULL)
        else {
            val accuracy = BigDecimal(getString("accuracy_m"))
            require(accuracy.signum() >= 0)
            put("accuracy_m", accuracy.setScale(2, RoundingMode.HALF_UP).toPlainString())
        }
        put("recorded_at", Instant.parse(getString("recorded_at")).toString())
    }

    private fun samePoint(left: JSONObject, right: JSONObject): Boolean {
        val keys = left.keys().asSequence().toSet()
        return keys == right.keys().asSequence().toSet() && keys.all {
            (left.isNull(it) && right.isNull(it)) || left.get(it).toString() == right.get(it).toString()
        }
    }

    private fun insert(database: SQLiteDatabase, tripId: Int, point: JSONObject) {
        val value = normalized(point)
        val id = value.getString("point_id")
        database.rawQuery("SELECT payload FROM queue_points WHERE trip_id=? AND point_id=?",
            arrayOf(tripId.toString(), id)).use { cursor ->
            if (cursor.moveToFirst()) {
                check(samePoint(JSONObject(cursor.getString(0)), value)) {
                    "O mesmo identificador GPS apareceu com dados diferentes. Os dados existentes foram preservados."
                }
                return
            }
        }
        database.insertOrThrow("queue_points", null, ContentValues().apply {
            put("trip_id", tripId); put("point_id", id); put("payload", value.toString())
        })
    }

    /** Executada dentro da mesma transacao da operacao que solicitou a fila. */
    private fun importLegacy(database: SQLiteDatabase, context: Context, tripId: Int) {
        require(tripId > 0)
        database.rawQuery("SELECT legacy_imported FROM queue_state WHERE trip_id=?",
            arrayOf(tripId.toString())).use { cursor ->
            if (cursor.moveToFirst() && cursor.getInt(0) == 1) return
        }
        val storage = AtomicFile(File(context.noBackupFilesDir, "gps/trip-$tripId.jsonl"))
        val input = try {
            storage.openRead()
        } catch (failure: FileNotFoundException) {
            if (storage.baseFile.exists() || File(storage.baseFile.path + ".bak").exists()) throw failure
            null
        }
        input?.bufferedReader(Charsets.UTF_8)?.use { reader ->
            reader.forEachLine { line ->
                if (line.isNotBlank()) insert(database, tripId, JSONObject(line))
            }
        }
        // Marcador persistente impede reimportar pontos antigos ja confirmados.
        val timestamp = context.getSharedPreferences("gps_sync_status", Context.MODE_PRIVATE)
            .getLong("confirmed_$tripId", 0L)
        database.insertOrThrow("queue_state", null, ContentValues().apply {
            put("trip_id", tripId); put("legacy_imported", 1); put("last_confirmed_ms", timestamp)
        })
    }

    @Synchronized
    fun append(context: Context, tripId: Int, point: JSONObject) = transaction(context) { database ->
        importLegacy(database, context, tripId)
        insert(database, tripId, point)
    }

    @Synchronized
    fun batch(context: Context, tripId: Int): List<JSONObject> = transaction(context) { database ->
        importLegacy(database, context, tripId)
        database.rawQuery("SELECT payload FROM queue_points WHERE trip_id=? ORDER BY sequence LIMIT 50",
            arrayOf(tripId.toString())).use { cursor ->
            buildList { while (cursor.moveToNext()) add(JSONObject(cursor.getString(0))) }
        }
    }

    @Synchronized
    fun acknowledge(context: Context, tripId: Int, ids: Set<String>) = transaction(context) { database ->
        importLegacy(database, context, tripId)
        var deleted = 0
        for (id in ids) deleted += database.delete("queue_points", "trip_id=? AND point_id=?",
            arrayOf(tripId.toString(), UUID.fromString(id).toString()))
        if (deleted > 0) database.execSQL("UPDATE queue_state SET last_confirmed_ms=? WHERE trip_id=?",
            arrayOf(System.currentTimeMillis(), tripId))
    }

    @Synchronized
    fun status(context: Context, tripId: Int): TripQueueStatus = transaction(context) { database ->
        importLegacy(database, context, tripId)
        val count = DatabaseUtils.longForQuery(database, "SELECT COUNT(*) FROM queue_points WHERE trip_id=?",
            arrayOf(tripId.toString())).toInt()
        val timestamp = DatabaseUtils.longForQuery(database,
            "SELECT last_confirmed_ms FROM queue_state WHERE trip_id=?", arrayOf(tripId.toString()))
        TripQueueStatus(count, timestamp.takeIf { it > 0 }?.let(Instant::ofEpochMilli))
    }

    @Synchronized
    fun pendingTripIds(context: Context): List<Int> = transaction(context) { database ->
        val pending = sortedSetOf<Int>()
        database.rawQuery("SELECT DISTINCT trip_id FROM queue_points", null).use { cursor ->
            while (cursor.moveToNext()) pending.add(cursor.getInt(0))
        }
        val legacy = File(context.noBackupFilesDir, "gps").listFiles().orEmpty()
            .filter { it.isFile && it.length() > 0 }
            .mapNotNull { Regex("trip-(\\d+)\\.jsonl(?:\\.bak)?").matchEntire(it.name)?.groupValues?.get(1)?.toIntOrNull() }
            .filter { it > 0 }.distinct()
        for (trip in legacy) {
            val imported = DatabaseUtils.longForQuery(database,
                "SELECT COUNT(*) FROM queue_state WHERE trip_id=? AND legacy_imported=1", arrayOf(trip.toString()))
            if (imported == 0L) pending.add(trip)
        }
        pending.toList()
    }
}
