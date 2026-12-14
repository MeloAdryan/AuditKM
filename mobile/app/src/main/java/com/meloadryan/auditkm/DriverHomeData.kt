package com.meloadryan.auditkm

import android.content.Context
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.time.Instant

internal data class HomeSyncOverview(
    val pointCount: Int,
    val pendingFinishes: List<MobileTrip>,
    val affectedTripCount: Int,
    val lastConfirmedAt: Instant?,
    val unassignedRecords: Boolean,
    val byTrip: Map<Int, TripQueueStatus>
)

internal object DriverHomeData {
    fun synchronization(context: Context, username: String, shown: List<MobileTrip>): HomeSyncOverview {
        val cached = TripRecoveryStore.trips(context, username).trips
        val finishing = TripFinishQueue.pendingTrips(context, username)
        val ids = (cached + shown + finishing).map { it.id }.distinct()
        val states = ids.associateWith { TripPointQueue.status(context, it) }
        val affected = states.filterValues { it.pendingCount > 0 }.keys + finishing.map { it.id }
        return HomeSyncOverview(states.values.sumOf { it.pendingCount }, finishing, affected.distinct().size,
            states.values.mapNotNull { it.lastConfirmedAt }.maxOrNull(),
            TripPointQueue.pendingTripIds(context).any { it !in ids }, states)
    }

    fun sendPending(context: Context, session: DriverSession, shown: List<MobileTrip>) {
        val cached = TripRecoveryStore.trips(context, session.username).trips
        val finishing = TripFinishQueue.pendingTrips(context, session.username)
        val known = (cached + shown + finishing).map { it.id }.toSet()
        for (id in TripPointQueue.pendingTripIds(context).filter { it in known }) {
            session.syncTripPoints(context, id, maxBatches = 5)
        }
        TripFinishQueue.synchronize(context, session)
    }

    private fun file(context: Context, username: String, tripId: Int): AtomicFile {
        val owner = java.security.MessageDigest.getInstance("SHA-256").digest(username.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        return AtomicFile(File(context.noBackupFilesDir, "home-summaries/$owner/$tripId.json"))
    }

    @Synchronized
    fun loadSummary(context: Context, username: String, tripId: Int): JSONObject? {
        val storage = file(context, username, tripId)
        val value = try { JSONObject(storage.readFully().decodeToString()) }
        catch (failure: FileNotFoundException) {
            if (storage.baseFile.exists() || File(storage.baseFile.path + ".bak").exists()) throw failure
            return null
        }
        check(value.getInt("trip_id") == tripId)
        return value
    }

    @Synchronized
    fun saveSummary(context: Context, username: String, tripId: Int, value: JSONObject) {
        check(value.getInt("trip_id") == tripId)
        val storage = file(context, username, tripId)
        val directory = requireNotNull(storage.baseFile.parentFile)
        check(directory.isDirectory || directory.mkdirs())
        val stream = storage.startWrite()
        try { stream.write(value.toString().toByteArray(Charsets.UTF_8)); storage.finishWrite(stream) }
        catch (failure: Exception) { storage.failWrite(stream); throw failure }
    }
}
