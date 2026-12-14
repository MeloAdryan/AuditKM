package com.meloadryan.auditkm

import android.content.Context
import android.graphics.BitmapFactory
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID

internal data class OdometerDraft(val kilometers: String, val vehicleId: Int?, val photo: File?, val savedAt: Instant, val photoVehicleId: Int? = null)

internal object OdometerDraftStore {
    private fun folder(context: Context, username: String): File {
        require(username.isNotBlank())
        val key = MessageDigest.getInstance("SHA-256").digest(username.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(context.noBackupFilesDir, "odometer-drafts/$key")
    }
    private fun stage(starting: Boolean) = if (starting) "start" else "end"
    private fun entry(context: Context, username: String, tripId: Int, starting: Boolean) =
        AtomicFile(File(folder(context, username), "$tripId-${stage(starting)}.json"))

    private fun read(context: Context, username: String, tripId: Int, starting: Boolean): JSONObject? {
        require(tripId > 0)
        val storage = entry(context, username, tripId, starting)
        return try {
            JSONObject(storage.readFully().toString(Charsets.UTF_8)).also {
                check(it.getString("owner") == username && it.getInt("trip_id") == tripId && it.getBoolean("starting") == starting)
            }
        } catch (failure: FileNotFoundException) {
            if (storage.baseFile.exists()) throw failure
            null
        }
    }
    private fun photo(context: Context, username: String, tripId: Int, starting: Boolean, data: JSONObject?): File? {
        val name = data?.optString("photo_name")?.takeIf { it.isNotBlank() } ?: return null
        check(name == File(name).name && name.startsWith("$tripId-${stage(starting)}-") && name.endsWith(".jpg"))
        return File(folder(context, username), name).takeIf { it.isFile && it.length() > 0 }
    }
    private fun save(context: Context, username: String, tripId: Int, starting: Boolean, data: JSONObject) {
        val storage = entry(context, username, tripId, starting)
        val parent = requireNotNull(storage.baseFile.parentFile)
        check(parent.isDirectory || parent.mkdirs())
        val output = storage.startWrite()
        try {
            output.write(data.toString().toByteArray(Charsets.UTF_8))
            storage.finishWrite(output)
        } catch (failure: Exception) { storage.failWrite(output); throw failure }
    }
    private fun data(username: String, tripId: Int, starting: Boolean, km: String, vehicle: Int?, old: JSONObject?): JSONObject {
        require(km.length <= 20 && km.all { it in '0'..'9' })
        return (old ?: JSONObject()).put("owner", username).put("trip_id", tripId).put("starting", starting)
            .put("kilometers", km).put("vehicle_id", vehicle ?: JSONObject.NULL).put("saved_at", Instant.now().toString())
    }

    @Synchronized
    fun load(context: Context, username: String, tripId: Int, starting: Boolean): OdometerDraft? {
        val value = read(context, username, tripId, starting) ?: return null
        return OdometerDraft(value.optString("kilometers"), value.optInt("vehicle_id").takeIf { it > 0 },
            photo(context, username, tripId, starting, value), Instant.parse(value.getString("saved_at")),
            value.optInt("photo_vehicle_id").takeIf { it > 0 })
    }
    @Synchronized
    fun update(context: Context, username: String, tripId: Int, starting: Boolean, km: String, vehicle: Int?) {
        val value = data(username, tripId, starting, km, vehicle, read(context, username, tripId, starting))
        save(context, username, tripId, starting, value)
    }
    @Synchronized
    fun capture(context: Context, username: String, tripId: Int, starting: Boolean, source: File, km: String, vehicle: Int?): File {
        check(source.isFile && source.length() in 1..(10L * 1024 * 1024)) { "A foto precisa ter até 10 MB." }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.absolutePath, bounds)
        check(bounds.outWidth > 0 && bounds.outHeight > 0) { "A foto não pôde ser lida." }
        val old = read(context, username, tripId, starting)
        val directory = folder(context, username)
        check(directory.isDirectory || directory.mkdirs())
        val target = File(directory, "$tripId-${stage(starting)}-${UUID.randomUUID()}.jpg")
        val storage = AtomicFile(target)
        val output = storage.startWrite()
        try {
            source.inputStream().use { it.copyTo(output) }
            storage.finishWrite(output)
        } catch (failure: Exception) { storage.failWrite(output); throw failure }
        // Nome imutavel: uma interrupcao nao troca a imagem de um rascunho anterior.
        val value = data(username, tripId, starting, km, vehicle, old?.let { JSONObject(it.toString()) })
            .put("photo_name", target.name)
            .put("photo_vehicle_id", vehicle ?: JSONObject.NULL)
        save(context, username, tripId, starting, value)
        photo(context, username, tripId, starting, old)?.takeIf { it != target }?.delete()
        return target
    }
    @Synchronized
    fun clear(context: Context, username: String, tripId: Int, starting: Boolean) {
        val value = read(context, username, tripId, starting)
        val image = photo(context, username, tripId, starting, value)
        entry(context, username, tripId, starting).delete()
        image?.delete()
    }
}
