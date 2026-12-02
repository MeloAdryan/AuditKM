package com.meloadryan.auditkm

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith

/** Usa um diretorio temporario exclusivo, sem tocar na fila real do motorista. */
@RunWith(AndroidJUnit4::class)
class QueueRecoveryInstrumentedTest {
    private lateinit var base: Context
    private lateinit var directory: File
    private lateinit var preferencePrefix: String
    private val tripId = 123

    @Before fun prepare() {
        base = InstrumentationRegistry.getInstrumentation().targetContext
        preferencePrefix = "queue-test-${UUID.randomUUID()}-"
        directory = File(base.cacheDir, preferencePrefix).apply { check(mkdirs()) }
    }

    private fun isolatedContext(): Context = object : ContextWrapper(base) {
        override fun getNoBackupFilesDir(): File = directory
        override fun getSharedPreferences(name: String, mode: Int) =
            base.getSharedPreferences(preferencePrefix + name, mode)
    }

    private fun point(id: String) = JSONObject()
        .put("point_id", id).put("latitude", -9.97).put("longitude", -67.81)
        .put("accuracy_m", 8).put("recorded_at", "2026-11-21T12:00:00Z")

    @After fun cleanup() {
        directory.deleteRecursively()
        base.deleteSharedPreferences(preferencePrefix + "gps_sync_status")
    }

    @Test fun anotherReaderRecoversPersistedIdentifiers() {
        val ids = List(3) { UUID.randomUUID().toString() }
        ids.forEach { TripPointQueue.append(isolatedContext(), tripId, point(it)) }
        val restored = TripPointQueue.batch(isolatedContext(), tripId)
        assertEquals(ids, restored.map { it.getString("point_id") })
        assertEquals(3, TripPointQueue.status(isolatedContext(), tripId).pendingCount)
        assertNull(TripPointQueue.status(isolatedContext(), tripId).lastConfirmedAt)
    }

    @Test fun acknowledgmentKeepsPointsAppendedAfterTheBatchWasRead() {
        val first = UUID.randomUUID().toString()
        val newer = UUID.randomUUID().toString()
        TripPointQueue.append(isolatedContext(), tripId, point(first))
        val sentIds = TripPointQueue.batch(isolatedContext(), tripId).map { it.getString("point_id") }.toSet()
        TripPointQueue.append(isolatedContext(), tripId, point(newer))
        TripPointQueue.acknowledge(isolatedContext(), tripId, sentIds)
        assertEquals(listOf(newer), TripPointQueue.batch(isolatedContext(), tripId).map { it.getString("point_id") })
        assertNotNull(TripPointQueue.status(isolatedContext(), tripId).lastConfirmedAt)
        TripPointQueue.acknowledge(isolatedContext(), tripId, sentIds)
        assertEquals(1, TripPointQueue.status(isolatedContext(), tripId).pendingCount)
    }

    @Test fun pendingCountIncludesMoreThanOneUploadBatch() {
        repeat(55) { TripPointQueue.append(isolatedContext(), tripId, point(UUID.randomUUID().toString())) }
        assertEquals(50, TripPointQueue.batch(isolatedContext(), tripId).size)
        assertEquals(55, TripPointQueue.status(isolatedContext(), tripId).pendingCount)
    }
}
