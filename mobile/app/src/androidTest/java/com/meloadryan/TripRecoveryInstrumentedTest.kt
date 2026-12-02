package com.meloadryan.auditkm

import android.content.Context
import android.content.ContextWrapper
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
class TripRecoveryInstrumentedTest {
    private lateinit var base: Context
    private lateinit var folder: File
    private lateinit var prefix: String
    private fun context(): Context = object : ContextWrapper(base) {
        override fun getNoBackupFilesDir(): File = folder
        override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences(prefix + name, mode)
    }
    private fun trip(status: String = "IN_PROGRESS") = MobileTrip(7, "Origem", "Destino", "TST1A23", status, "Teste", 100, null)
    private fun point(time: String = "2026-11-29T12:00:00Z") = JSONObject()
        .put("point_id", UUID.randomUUID().toString()).put("latitude", -9.97)
        .put("longitude", -67.81).put("accuracy_m", 8).put("recorded_at", time)

    @Before fun prepare() {
        base = InstrumentationRegistry.getInstrumentation().targetContext
        prefix = "recovery-test-${UUID.randomUUID()}-"
        folder = File(base.cacheDir, prefix).apply { check(mkdirs()) }
    }
    @After fun cleanup() {
        if (::folder.isInitialized) folder.deleteRecursively()
        if (::prefix.isInitialized) base.deleteSharedPreferences(prefix + "gps_sync_status")
    }
    @Test fun anotherReaderRecoversTripAndSelection() {
        TripRecoveryStore.saveTrips(context(), "alice", listOf(trip()))
        TripRecoveryStore.select(context(), "alice", 7)
        val recovered = TripRecoveryStore.trips(context(), "alice")
        assertEquals(listOf(trip()), recovered.trips)
        assertEquals(7, recovered.selectedId)
    }
    @Test fun anotherUsernameDoesNotReceiveSavedTripsOrPosition() {
        TripRecoveryStore.saveTrips(context(), "alice", listOf(trip()))
        TripRecoveryStore.savePosition(context(), "alice", 7, point())
        assertTrue(TripRecoveryStore.trips(context(), "bob").trips.isEmpty())
        assertNull(TripRecoveryStore.position(context(), "bob", 7))
    }
    @Test fun positionSurvivesAcknowledgmentOfGpsQueue() {
        val saved = point()
        TripPointQueue.append(context(), 7, saved)
        TripRecoveryStore.savePosition(context(), "alice", 7, saved)
        TripPointQueue.acknowledge(context(), 7, setOf(saved.getString("point_id")))
        assertEquals(0, TripPointQueue.status(context(), 7).pendingCount)
        assertEquals(Instant.parse(saved.getString("recorded_at")), TripRecoveryStore.position(context(), "alice", 7)?.recordedAt)
    }
    @Test fun remoteStateUpdatesExistingTripWithoutDuplicatingIt() {
        TripRecoveryStore.saveTrips(context(), "alice", listOf(trip()))
        TripRecoveryStore.saveTrips(context(), "alice", listOf(trip("COMPLETED")))
        assertEquals(listOf(trip("COMPLETED")), TripRecoveryStore.trips(context(), "alice").trips)
    }
    @Test fun invalidCoordinateIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            TripRecoveryStore.savePosition(context(), "alice", 7, point().put("latitude", 91))
        }
    }
    @Test fun olderPositionDoesNotReplaceLatestSavedPosition() {
        TripRecoveryStore.savePosition(context(), "alice", 7, point("2026-11-29T12:00:10Z"))
        TripRecoveryStore.savePosition(context(), "alice", 7, point())
        assertEquals(Instant.parse("2026-11-29T12:00:10Z"), TripRecoveryStore.position(context(), "alice", 7)?.recordedAt)
    }
    @Test fun clearingSelectionKeepsTripData() {
        TripRecoveryStore.saveTrips(context(), "alice", listOf(trip()))
        TripRecoveryStore.select(context(), "alice", 7)
        TripRecoveryStore.select(context(), "alice", null)
        assertNull(TripRecoveryStore.trips(context(), "alice").selectedId)
        assertEquals(1, TripRecoveryStore.trips(context(), "alice").trips.size)
    }
}
