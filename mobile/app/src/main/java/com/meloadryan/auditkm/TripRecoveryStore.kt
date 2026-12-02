package com.meloadryan.auditkm

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.time.Instant

internal data class RecoveredTrips(val trips: List<MobileTrip>, val selectedId: Int?, val updatedAt: Instant?)
internal data class RecoveredPosition(val latitude: Double, val longitude: Double, val accuracy: Float?, val recordedAt: Instant)

/** Metadados da tela.*/
internal object TripRecoveryStore {
    private fun file(context: Context, username: String): AtomicFile {
        require(username.isNotBlank())
        val key = MessageDigest.getInstance("SHA-256").digest(username.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        return AtomicFile(File(context.noBackupFilesDir, "trip-recovery/$key.json"))
    }

    private fun read(context: Context, username: String): JSONObject {
        val storage = file(context, username)
        val result = try {
            JSONObject(storage.readFully().toString(Charsets.UTF_8))
        } catch (failure: FileNotFoundException) {
            if (storage.baseFile.exists()) throw failure
            JSONObject().put("version", 1).put("owner", username).put("trips", JSONArray()).put("positions", JSONObject())
        }
        check(result.getInt("version") == 1 && result.getString("owner") == username) {
            "Os dados locais da viagem nao puderam ser recuperados."
        }
        return result
    }

    private fun write(context: Context, username: String, value: JSONObject) {
        val storage = file(context, username)
        val directory = requireNotNull(storage.baseFile.parentFile)
        check(directory.isDirectory || directory.mkdirs())
        val stream = storage.startWrite()
        try {
            stream.write(value.toString().toByteArray(Charsets.UTF_8))
            storage.finishWrite(stream)
        } catch (failure: Exception) {
            storage.failWrite(stream)
            throw failure
        }
    }

    private fun MobileTrip.json() = JSONObject().put("id", id).put("origin", origin)
        .put("destination", destination).put("vehicle_plate", plate).put("status", status)
        .put("notes", notes).put("start_km", startKm ?: JSONObject.NULL).put("end_km", endKm ?: JSONObject.NULL)

    @Synchronized
    fun trips(context: Context, username: String): RecoveredTrips {
        val data = read(context, username)
        val rows = data.getJSONArray("trips")
        return RecoveredTrips(List(rows.length()) { rows.getJSONObject(it).toMobileTrip() },
            data.optInt("selected").takeIf { it > 0 },
            data.optString("updated_at").takeIf { it.isNotBlank() }?.let(Instant::parse))
    }

    @Synchronized
    fun saveTrips(context: Context, username: String, trips: List<MobileTrip>) {
        val data = read(context, username)
        val old = data.getJSONArray("trips")
        val merged = linkedMapOf<Int, MobileTrip>()
        for (i in 0 until old.length()) old.getJSONObject(i).toMobileTrip().let { merged[it.id] = it }
        trips.forEach { merged[it.id] = it }
        data.put("trips", JSONArray().also { array -> merged.values.forEach { array.put(it.json()) } })
        data.put("updated_at", Instant.now().toString())
        write(context, username, data)
    }

    @Synchronized
    fun select(context: Context, username: String, tripId: Int?) {
        val data = read(context, username)
        data.put("selected", tripId ?: JSONObject.NULL)
        write(context, username, data)
    }

    @Synchronized
    fun savePosition(context: Context, username: String, tripId: Int, point: JSONObject) {
        val latitude = point.getDouble("latitude")
        val longitude = point.getDouble("longitude")
        require(latitude.isFinite() && longitude.isFinite() && latitude in -90.0..90.0 && longitude in -180.0..180.0)
        Instant.parse(point.getString("recorded_at"))
        val data = read(context, username)
        val previous = data.getJSONObject("positions").optJSONObject(tripId.toString())
        if (previous != null && Instant.parse(previous.getString("recorded_at")) > Instant.parse(point.getString("recorded_at"))) return
        data.getJSONObject("positions").put(tripId.toString(), JSONObject()
            .put("latitude", latitude).put("longitude", longitude)
            .put("accuracy_m", if (point.isNull("accuracy_m")) JSONObject.NULL else point.getDouble("accuracy_m"))
            .put("recorded_at", point.getString("recorded_at")))
        write(context, username, data)
    }

    @Synchronized
    fun position(context: Context, username: String, tripId: Int): RecoveredPosition? {
        val value = read(context, username).getJSONObject("positions").optJSONObject(tripId.toString()) ?: return null
        val accuracy = if (value.isNull("accuracy_m")) null else value.getDouble("accuracy_m").toFloat().takeIf { it.isFinite() && it >= 0f }
        return RecoveredPosition(value.getDouble("latitude"), value.getDouble("longitude"), accuracy,
            Instant.parse(value.getString("recorded_at")))
    }
}
