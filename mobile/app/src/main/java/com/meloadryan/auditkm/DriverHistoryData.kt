package com.meloadryan.auditkm

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.time.Instant

internal data class DriverHistoryRecord(val trip: MobileTrip, val endedAt: Instant?, val updatedAt: Instant?)
internal data class DriverHistoryPage(val entries: List<DriverHistoryRecord>, val nextPage: Int?, val fetchedAt: Instant?)
internal data class DriverHistoryRow(val record: DriverHistoryRecord, val deviceTime: Instant?, val pendingPoints: Int?, val finishPending: Boolean, val readError: Boolean) {
    val hasPending: Boolean get() = finishPending || (pendingPoints ?: 0) > 0
    val timestamp: Instant? get() = if (record.trip.status == "CANCELLED") record.updatedAt else record.endedAt ?: deviceTime
}

internal object DriverHistoryData {
    fun timestamp(value: JSONObject, key: String): Instant? = value.optString(key)
        .takeIf { it.isNotBlank() && it != "null" }?.let { runCatching { Instant.parse(it) }.getOrNull() }

    fun page(context: Context, session: DriverSession, number: Int): DriverHistoryPage {
        require(number > 0)
        val response = session.authenticatedRequest("/api/trips/?page=$number")
        val rows = response.getJSONArray("results")
        val trips = List(rows.length()) { index ->
            val value = rows.getJSONObject(index)
            DriverHistoryRecord(value.toMobileTrip(), timestamp(value, "ended_at"), timestamp(value, "updated_at"))
        }
        runCatching { TripRecoveryStore.saveTrips(context, session.username, trips.map { it.trip }) }
        return DriverHistoryPage(trips, if (response.isNull("next")) null else number + 1, Instant.now())
    }

    fun merge(previous: List<DriverHistoryRecord>, incoming: List<DriverHistoryRecord>): List<DriverHistoryRecord> =
        (previous + incoming).associateBy { it.trip.id }.values.toList()

    fun localRows(context: Context, username: String, records: List<DriverHistoryRecord>): List<DriverHistoryRow> {
        val cached = TripRecoveryStore.trips(context, username).trips
        val pendingFinishes = TripFinishQueue.pendingTrips(context, username)
        val known = records.associateBy { it.trip.id }
        val combined = merge((cached + pendingFinishes).map { DriverHistoryRecord(it, null, null) }, records)
        return combined.mapNotNull { record ->
            val overlay = TripFinishQueue.overlay(context, username, record.trip)
            if (overlay.status !in setOf("COMPLETED", "FINISH_PENDING", "CANCELLED")) return@mapNotNull null
            var failed = false
            val pendingPoints = try { TripPointQueue.status(context, overlay.id).pendingCount } catch (_: Exception) { failed = true; null }
            val detail = if (overlay.status == "FINISH_PENDING") try { TripFinishQueue.details(context, username, overlay.id) }
                catch (_: Exception) { failed = true; null } else null
            val date = known[overlay.id] ?: record
            DriverHistoryRow(date.copy(trip = overlay), detail?.capturedAt, pendingPoints, overlay.status == "FINISH_PENDING", failed)
        }
    }

    private fun storage(context: Context, username: String): AtomicFile {
        val owner = java.security.MessageDigest.getInstance("SHA-256").digest(username.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        return AtomicFile(File(context.noBackupFilesDir, "driver-history/$owner.json"))
    }

    @Synchronized
    fun load(context: Context, username: String): DriverHistoryPage? {
        val storage = storage(context, username)
        val value = try { JSONObject(storage.readFully().decodeToString()) }
        catch (failure: FileNotFoundException) {
            if (storage.baseFile.exists() || File(storage.baseFile.path + ".bak").exists()) throw failure
            return null
        }
        check(value.getString("owner") == username && value.getInt("version") == 1)
        val rows = value.getJSONArray("entries")
        return DriverHistoryPage(List(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            DriverHistoryRecord(row.getJSONObject("trip").toMobileTrip(), timestamp(row, "ended_at"), timestamp(row, "updated_at"))
        }, null, timestamp(value, "fetched_at"))
    }

    @Synchronized
    fun save(context: Context, username: String, page: DriverHistoryPage) {
        val rows = JSONArray()
        page.entries.forEach { record ->
            val trip = record.trip
            rows.put(JSONObject().put("ended_at", record.endedAt?.toString() ?: JSONObject.NULL).put("updated_at", record.updatedAt?.toString() ?: JSONObject.NULL)
                .put("trip", JSONObject().put("id", trip.id).put("origin", trip.origin).put("destination", trip.destination)
                    .put("vehicle_plate", trip.plate).put("status", trip.status).put("notes", trip.notes)
                    .put("start_km", trip.startKm ?: JSONObject.NULL).put("end_km", trip.endKm ?: JSONObject.NULL)))
        }
        val value = JSONObject().put("version", 1).put("owner", username).put("fetched_at", page.fetchedAt?.toString() ?: JSONObject.NULL).put("entries", rows)
        val storage = storage(context, username)
        val directory = requireNotNull(storage.baseFile.parentFile)
        check(directory.isDirectory || directory.mkdirs())
        val output = storage.startWrite()
        try { output.write(value.toString().toByteArray(Charsets.UTF_8)); storage.finishWrite(output) }
        catch (failure: Exception) { storage.failWrite(output); throw failure }
    }
}
