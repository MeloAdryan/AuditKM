package com.meloadryan.auditkm

import android.content.Context
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.util.UUID

internal object TripFinishQueue {
    private fun directory(context: Context, username: String): File {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(username.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(context.noBackupFilesDir, "trip-finishes/$digest")
    }

    private fun entry(context: Context, username: String, tripId: Int) =
        AtomicFile(File(directory(context, username), "$tripId.json"))

    @Synchronized
    private fun read(context: Context, username: String, tripId: Int): JSONObject? {
        val file = entry(context, username, tripId)
        return try {
            JSONObject(file.readFully().decodeToString())
        } catch (failure: java.io.FileNotFoundException) {
            if (file.baseFile.exists()) throw failure
            null
        }
    }

    @Synchronized
    private fun save(context: Context, username: String, tripId: Int, data: JSONObject) {
        val file = entry(context, username, tripId)
        val parent = requireNotNull(file.baseFile.parentFile)
        check(parent.isDirectory || parent.mkdirs()) { "Não foi possível preparar a finalização offline." }
        val output = file.startWrite()
        try {
            output.write(data.toString().toByteArray())
            file.finishWrite(output)
        } catch (failure: Exception) {
            file.failWrite(output)
            throw failure
        }
    }

    @Synchronized
    private fun prepare(context: Context, session: DriverSession, trip: MobileTrip, km: Long, photo: File) {
        if (read(context, session.username, trip.id) != null) return
        val folder = directory(context, session.username)
        check(folder.isDirectory || folder.mkdirs())
        val storedPhoto = AtomicFile(File(folder, "${trip.id}.jpg"))
        val output = storedPhoto.startWrite()
        try {
            photo.inputStream().use { it.copyTo(output) }
            storedPhoto.finishWrite(output)
        } catch (failure: Exception) {
            storedPhoto.failWrite(output)
            throw failure
        }
        val data = JSONObject()
            .put("operation_id", UUID.randomUUID().toString())
            .put("captured_at", Instant.now().toString())
            .put("km", km)
            .put("trip", JSONObject()
                .put("id", trip.id).put("origin", trip.origin).put("destination", trip.destination)
                .put("vehicle_plate", trip.plate).put("status", "FINISH_PENDING")
                .put("notes", trip.notes).put("start_km", trip.startKm ?: JSONObject.NULL).put("end_km", km))
        save(context, session.username, trip.id, data)
        FinishSyncJobService.schedule(context)
    }

    fun submit(context: Context, session: DriverSession, trip: MobileTrip, km: Long, photo: File): MobileTrip {
        prepare(context, session, trip, km, photo)
        return try {
            sendOne(context, session, trip.id)
        } catch (failure: Exception) {
            val pending = requireNotNull(read(context, session.username, trip.id))
            pending.put("last_error", failure.message ?: "Aguardando conexão.")
            save(context, session.username, trip.id, pending)
            pending.getJSONObject("trip").toMobileTrip()
        }
    }

    fun sendOne(context: Context, session: DriverSession, tripId: Int): MobileTrip = synchronized(session) {
        check(!session.closed && !Thread.currentThread().isInterrupted) { "Entre novamente para sincronizar a finalização." }
        val pending = read(context, session.username, tripId)
            ?: return@synchronized session.authenticatedRequest("/api/trips/$tripId/").toMobileTrip()
        val photo = File(directory(context, session.username), "$tripId.jpg")
        check(photo.isFile && photo.length() > 0) { "A foto da finalização não foi encontrada." }
        val result = session.submitOdometer(
            tripId, false, pending.getLong("km"), photo, null,
            operationId = pending.getString("operation_id"),
            capturedAt = pending.getString("captured_at")
        )
        entry(context, session.username, tripId).delete()
        photo.delete()
        result
    }

    fun synchronize(context: Context, session: DriverSession) {
        pendingTrips(context, session.username).forEach { trip ->
            if (session.closed || Thread.currentThread().isInterrupted) return
            try {
                sendOne(context, session, trip.id)
            } catch (failure: Exception) {
                read(context, session.username, trip.id)?.let {
                    it.put("last_error", failure.message ?: "Aguardando conexão.")
                    save(context, session.username, trip.id, it)
                }
            }
        }
    }

    @Synchronized
    fun pendingTrips(context: Context, username: String): List<MobileTrip> =
        directory(context, username).listFiles().orEmpty()
            .mapNotNull { Regex("(\\d+)\\.json(?:\\.bak)?").matchEntire(it.name)?.groupValues?.get(1)?.toIntOrNull() }
            .distinct()
            .mapNotNull { read(context, username, it)?.getJSONObject("trip")?.toMobileTrip() }

    fun overlay(context: Context, username: String, trip: MobileTrip): MobileTrip =
        read(context, username, trip.id)?.getJSONObject("trip")?.toMobileTrip() ?: trip
}
