package com.meloadryan.auditkm

import android.content.Context
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.util.UUID

internal data class FinishReceipt(val confirmedAt: Instant?, val lastError: String)

internal data class FinishReceiptDetails(
    val trip: MobileTrip, val kilometers: Long, val capturedAt: Instant?,
    val confirmedAt: Instant?, val localPhotoAvailable: Boolean, val lastError: String
)

internal object TripFinishQueue {
    @Synchronized
    fun details(context: Context, username: String, tripId: Int): FinishReceiptDetails? {
        val value = read(context, username, tripId) ?: return null
        val trip = value.getJSONObject("trip").toMobileTrip()
        check(trip.id == tripId)
        val confirmed = value.optString("state") == "CONFIRMED"
        val photo = AtomicFile(File(directory(context, username), "$tripId.jpg"))
        val available = if (confirmed) false else try { photo.openRead().use { it.channel.size() > 0 } }
            catch (_: java.io.FileNotFoundException) { false }
        fun time(field: String): Instant? = value.optString(field).takeIf { it.isNotBlank() }?.let { runCatching { Instant.parse(it) }.getOrNull() }
        val confirmedAt = time("confirmed_at")
        check(!confirmed || confirmedAt != null) { "Comprovante local incompleto. Atualize a situação antes de reenviar." }
        return FinishReceiptDetails(trip, value.getLong("km"), time("captured_at"),
            confirmedAt.takeIf { confirmed }, available, value.optString("last_error"))
    }

    private fun hash(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buffer = ByteArray(8192)
            var count = stream.read(buffer)
            while (count != -1) { digest.update(buffer, 0, count); count = stream.read(buffer) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
    @Synchronized
    fun receipt(context: Context, username: String, tripId: Int): FinishReceipt? {
        val value = read(context, username, tripId) ?: return null
        return FinishReceipt(value.optString("confirmed_at").takeIf { it.isNotBlank() }?.let(Instant::parse), value.optString("last_error"))
    }
    @Synchronized
    fun confirmed(context: Context, username: String, tripId: Int): MobileTrip? =
        read(context, username, tripId)?.takeIf { it.optString("state") == "CONFIRMED" }?.getJSONObject("trip")?.toMobileTrip()

    @Synchronized
    internal fun recordConfirmation(context: Context, username: String, tripId: Int, result: MobileTrip) {
        val value = requireNotNull(read(context, username, tripId))
        check(result.id == tripId && result.status == "COMPLETED" && result.endKm == value.getLong("km")) {
            "A API nao confirmou os dados esperados. A finalizacao permanece no celular."
        }
        if (value.optString("state") == "CONFIRMED") return
        val stored = value.getJSONObject("trip")
        stored.put("status", result.status).put("end_km", result.endKm ?: JSONObject.NULL)
        value.put("state", "CONFIRMED").put("confirmed_at", Instant.now().toString()).put("last_error", "")
        save(context, username, tripId, value)
        // O comprovante ja esta persistido antes de liberar a copia de envio.
        File(directory(context, username), "$tripId.jpg").delete()
        runCatching { TripRecoveryStore.saveTrips(context, username, listOf(result)) }
    }
    fun enqueue(context: Context, session: DriverSession, trip: MobileTrip, km: Long, photo: File, schedule: Boolean = true): MobileTrip {
        prepare(context, session, trip, km, photo, schedule)
        runCatching { OdometerDraftStore.clear(context, session.username, trip.id, false) }
        return requireNotNull(read(context, session.username, trip.id)).getJSONObject("trip").toMobileTrip()
    }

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
    private fun prepare(context: Context, session: DriverSession, trip: MobileTrip, km: Long, photo: File, schedule: Boolean) {
        read(context, session.username, trip.id)?.let {
            check(it.getLong("km") == km) { "Ja existe uma finalizacao salva com outra quilometragem. Preserve os dados e revise antes de reenviar." }
            return
        }
        check(km >= 0 && (trip.startKm == null || km >= trip.startKm))
        check(photo.isFile && photo.length() in 1..(10L * 1024 * 1024)) { "A foto da finalizacao nao esta disponivel." }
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
            .put("state", "PENDING")
            .put("photo_sha256", hash(storedPhoto.baseFile))
            .put("operation_id", UUID.randomUUID().toString())
            .put("captured_at", Instant.now().toString())
            .put("km", km)
            .put("trip", JSONObject()
                .put("id", trip.id).put("origin", trip.origin).put("destination", trip.destination)
                .put("vehicle_plate", trip.plate).put("status", "FINISH_PENDING")
                .put("notes", trip.notes).put("start_km", trip.startKm ?: JSONObject.NULL).put("end_km", km))
        save(context, session.username, trip.id, data)
        if (schedule) runCatching { FinishSyncJobService.schedule(context) }
    }

    fun submit(context: Context, session: DriverSession, trip: MobileTrip, km: Long, photo: File): MobileTrip {
        enqueue(context, session, trip, km, photo)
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
        if (pending.optString("state") == "CONFIRMED") return@synchronized pending.getJSONObject("trip").toMobileTrip()
        val photo = File(directory(context, session.username), "$tripId.jpg")
        try { AtomicFile(photo).openRead().use { } } // Recupera .bak antes da verificacao.
        catch (_: java.io.FileNotFoundException) { error("A foto da finalizacao nao foi encontrada. Os demais dados foram preservados.") }
        val expectedHash = pending.optString("photo_sha256")
        check(expectedHash.isBlank() || expectedHash == hash(photo)) { "A copia local da foto foi alterada. Os dados foram preservados para revisao." }
        check(photo.isFile && photo.length() > 0) { "A foto da finalização não foi encontrada." }
        val result = session.submitOdometer(
            tripId, false, pending.getLong("km"), photo, null,
            operationId = pending.getString("operation_id"),
            capturedAt = pending.getString("captured_at")
        )
        recordConfirmation(context, session.username, tripId, result)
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
            .mapNotNull { read(context, username, it)?.takeUnless { value -> value.optString("state") == "CONFIRMED" }?.getJSONObject("trip")?.toMobileTrip() }

    fun overlay(context: Context, username: String, trip: MobileTrip): MobileTrip =
        read(context, username, trip.id)?.getJSONObject("trip")?.toMobileTrip() ?: trip
}
