package com.meloadryan.auditkm

import android.content.Context
import android.content.ContextWrapper
import android.util.AtomicFile
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.Instant
import java.util.UUID
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SqliteQueueInstrumentedTest {
    private lateinit var base: Context
    private lateinit var folder: File
    private lateinit var prefix: String
    private val trip = 7
    private fun context(): Context = object : ContextWrapper(base) {
        override fun getNoBackupFilesDir(): File = folder
        override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences(prefix + name, mode)
    }
    private fun point(id: String = UUID.randomUUID().toString()) = JSONObject()
        .put("point_id", id).put("latitude", -9.97).put("longitude", -67.81)
        .put("accuracy_m", 8).put("recorded_at", "2026-11-29T12:00:00Z")
    private fun legacy(points: List<JSONObject>, suffix: String = ""): File {
        val file = File(folder, "gps/trip-$trip.jsonl$suffix")
        check(file.parentFile!!.isDirectory || file.parentFile!!.mkdirs())
        file.writeText(points.joinToString("\n") + "\n")
        return file
    }
    @Before fun prepare() {
        base = InstrumentationRegistry.getInstrumentation().targetContext
        prefix = "sqlite-queue-test-${UUID.randomUUID()}-"
        folder = File(base.cacheDir, prefix).apply { check(mkdirs()) }
    }
    @After fun cleanup() {
        if (::folder.isInitialized) folder.deleteRecursively()
        if (::prefix.isInitialized) base.deleteSharedPreferences(prefix + "gps_sync_status")
    }
    @Test fun imports1801LegacyPointsAndReadsOnly50InTheFirstBatch() {
        val rows = List(1801) { point() }
        val original = legacy(rows)
        assertEquals(listOf(trip), TripPointQueue.pendingTripIds(context()))
        assertEquals(1801, TripPointQueue.status(context(), trip).pendingCount)
        assertEquals(rows.take(50).map { it.getString("point_id") }, TripPointQueue.batch(context(), trip).map { it.getString("point_id") })
        assertTrue(original.isFile)
    }
    @Test fun appendingTheSameIdentifierAndPayloadIsIdempotent() {
        val p = point()
        TripPointQueue.append(context(), trip, p)
        TripPointQueue.append(context(), trip, JSONObject(p.toString()))
        assertEquals(1, TripPointQueue.status(context(), trip).pendingCount)
    }
    @Test fun differentPayloadWithSameIdentifierDoesNotOverwriteOriginal() {
        val p = point()
        TripPointQueue.append(context(), trip, p)
        assertThrows(IllegalStateException::class.java) {
            TripPointQueue.append(context(), trip, JSONObject(p.toString()).put("latitude", -9.90))
        }
        assertEquals("-9.9700000", TripPointQueue.batch(context(), trip).single().getString("latitude"))
    }
    @Test fun corruptedLegacyFileRollsBackTheEntireImport() {
        val p = point()
        val file = legacy(listOf(p))
        file.appendText("nao-e-json\n")
        assertThrows(Exception::class.java) { TripPointQueue.status(context(), trip) }
        GpsQueueDatabase(context()).use { helper ->
            helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM queue_points", null).use {
                assertTrue(it.moveToFirst()); assertEquals(0, it.getInt(0))
            }
        }
        assertTrue(file.readText().contains("nao-e-json"))
        legacy(listOf(p))
        assertEquals(1, TripPointQueue.status(context(), trip).pendingCount)
    }
    @Test fun acknowledgmentKeepsNewerPointsAndUpdatesReceiptTime() {
        val first = point()
        TripPointQueue.append(context(), trip, first)
        val sent = TripPointQueue.batch(context(), trip).map { it.getString("point_id") }.toSet()
        val newer = point()
        TripPointQueue.append(context(), trip, newer)
        TripPointQueue.acknowledge(context(), trip, sent)
        assertEquals(newer.getString("point_id"), TripPointQueue.batch(context(), trip).single().getString("point_id"))
        assertNotNull(TripPointQueue.status(context(), trip).lastConfirmedAt)
    }
    @Test fun unknownAcknowledgmentDoesNotCreateSuccessfulSyncTime() {
        TripPointQueue.append(context(), trip, point())
        TripPointQueue.acknowledge(context(), trip, setOf(UUID.randomUUID().toString()))
        assertNull(TripPointQueue.status(context(), trip).lastConfirmedAt)
        assertEquals(1, TripPointQueue.status(context(), trip).pendingCount)
    }
    @Test fun oldFileDoesNotResurrectAcknowledgedPoints() {
        val p = point()
        val old = legacy(listOf(p))
        val ids = TripPointQueue.batch(context(), trip).map { it.getString("point_id") }.toSet()
        TripPointQueue.acknowledge(context(), trip, ids)
        assertEquals(0, TripPointQueue.status(context(), trip).pendingCount)
        assertTrue(TripPointQueue.pendingTripIds(context()).isEmpty())
        assertTrue(old.readText().contains(p.getString("point_id")))
    }
    @Test fun sameIdentifierInDifferentTripsIsIsolated() {
        val p = point()
        TripPointQueue.append(context(), trip, p)
        TripPointQueue.append(context(), trip + 1, p)
        TripPointQueue.acknowledge(context(), trip, setOf(p.getString("point_id")))
        assertEquals(listOf(trip + 1), TripPointQueue.pendingTripIds(context()))
    }
    @Test fun recoversLegacyAtomicFileBackup() {
        val p = point()
        legacy(listOf(p), ".bak")
        assertEquals(listOf(trip), TripPointQueue.pendingTripIds(context()))
        assertEquals(p.getString("point_id"), TripPointQueue.batch(context(), trip).single().getString("point_id"))
    }
    @Test fun preservesApiDecimalFormatting() {
        TripPointQueue.append(context(), trip, point().put("latitude", "-9.97000004").put("accuracy_m", "8.126"))
        val p = TripPointQueue.batch(context(), trip).single()
        assertEquals("-9.9700000", p.getString("latitude"))
        assertEquals("-67.8100000", p.getString("longitude"))
        assertEquals("8.13", p.getString("accuracy_m"))
    }
    @Test fun reopeningDatabaseRecoversPendingData() {
        val p = point()
        TripPointQueue.append(context(), trip, p)
        // Cada chamada da API fecha o helper. A chamada seguinte reabre o arquivo.
        assertEquals(p.getString("point_id"), TripPointQueue.batch(context(), trip).single().getString("point_id"))
    }
    @Test fun importsPreviousSuccessfulSyncTimestamp() {
        context().getSharedPreferences("gps_sync_status", Context.MODE_PRIVATE)
            .edit().putLong("confirmed_$trip", 12345L).commit()
        legacy(listOf(point()))
        assertEquals(Instant.ofEpochMilli(12345), TripPointQueue.status(context(), trip).lastConfirmedAt)
    }
}
