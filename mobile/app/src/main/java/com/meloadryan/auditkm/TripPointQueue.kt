package com.meloadryan.auditkm

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.math.BigDecimal
import java.math.RoundingMode
import org.json.JSONObject

internal object TripPointQueue {
    private fun file(context: Context, tripId: Int): AtomicFile =
        AtomicFile(File(context.noBackupFilesDir, "gps/trip-$tripId.jsonl"))

    private fun readLines(storage: AtomicFile): List<String> =
        try {
            storage.openRead().bufferedReader().use { it.readLines() }
                .filter { it.isNotBlank() }
        } catch (failure: FileNotFoundException) {
            if (storage.baseFile.exists()) throw failure
            emptyList()
        }

    @Synchronized
    fun append(context: Context, tripId: Int, point: JSONObject) {
        val storage = file(context, tripId)
        val directory = requireNotNull(storage.baseFile.parentFile)
        check(directory.isDirectory || directory.mkdirs()) {
            "Não foi possível preparar a fila GPS."
        }
        val lines = readLines(storage)
        val output = storage.startWrite()
        try {
            for (line in lines) output.write((line + "\n").toByteArray(Charsets.UTF_8))
            output.write((point.toString() + "\n").toByteArray(Charsets.UTF_8))
            storage.finishWrite(output)
        } catch (failure: Exception) {
            storage.failWrite(output)
            throw failure
        }
    }

    @Synchronized
    fun batch(context: Context, tripId: Int): List<JSONObject> =
        readLines(file(context, tripId)).take(50).map { line ->
            JSONObject(line).apply {
                put("latitude", decimal(getString("latitude"), 7))
                put("longitude", decimal(getString("longitude"), 7))
                if (!isNull("accuracy_m")) {
                    put("accuracy_m", decimal(getString("accuracy_m"), 2))
                }
            }
        }

    @Synchronized
    fun acknowledge(context: Context, tripId: Int, ids: Set<String>) {
        val storage = file(context, tripId)
        val remaining = readLines(storage).filter { line ->
            JSONObject(line).getString("point_id") !in ids
        }
        val stream = storage.startWrite()
        try {
            for (line in remaining) {
                stream.write((line + "\n").toByteArray(Charsets.UTF_8))
            }
            storage.finishWrite(stream)
        } catch (failure: Exception) {
            storage.failWrite(stream)
            throw failure
        }
    }

    @Synchronized
    fun pendingTripIds(context: Context): List<Int> =
        File(context.noBackupFilesDir, "gps").listFiles().orEmpty()
            .filter { it.isFile && it.length() > 0 && it.name.startsWith("trip-") && it.name.endsWith(".jsonl") }
            .mapNotNull { it.name.removePrefix("trip-").removeSuffix(".jsonl").toIntOrNull() }
            .sorted()

    private fun decimal(value: String, scale: Int): String =
        BigDecimal(value).setScale(scale, RoundingMode.HALF_UP).toPlainString()
}
