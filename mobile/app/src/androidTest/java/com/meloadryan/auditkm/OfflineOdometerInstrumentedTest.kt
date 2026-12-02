package com.meloadryan.auditkm

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflineOdometerInstrumentedTest {
    private lateinit var base: Context
    private lateinit var folder: File
    private var previousSession: DriverSession? = null
    private fun context(): Context = object : ContextWrapper(base) {
        override fun getNoBackupFilesDir(): File = folder
    }
    private fun session() = DriverSession("offline_unit_driver", accessToken="test", refreshToken="test")
    private fun trip() = MobileTrip(7, "Origem", "Destino", "TST1A23", "IN_PROGRESS", "Teste", 100, null)
    private fun photo(): File {
        val file = File(folder, "camera-${UUID.randomUUID()}.jpg")
        val bitmap = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
        try { file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)) } }
        finally { bitmap.recycle() }
        return file
    }
    @Before fun prepare() {
        base = InstrumentationRegistry.getInstrumentation().targetContext
        folder = File(base.cacheDir, "offline-odo-test-${UUID.randomUUID()}").apply { check(mkdirs()) }
        previousSession = DriverSessionRegistry.current
    }
    @After fun cleanup() {
        DriverSessionRegistry.current = previousSession
        if (::folder.isInitialized) folder.deleteRecursively()
    }
    @Test fun restoresDraftFields() {
        OdometerDraftStore.update(context(), "alice", 7, false, "120", 4)
        val draft = requireNotNull(OdometerDraftStore.load(context(), "alice", 7, false))
        assertEquals("120", draft.kilometers); assertEquals(4, draft.vehicleId)
    }
    @Test fun durablePhotoSurvivesDeletionOfCameraTemporaryFile() {
        val source = photo()
        OdometerDraftStore.capture(context(), "alice", 7, false, source, "120", null)
        source.delete()
        assertTrue(requireNotNull(OdometerDraftStore.load(context(), "alice", 7, false)?.photo).length() > 0)
    }
    @Test fun invalidReplacementKeepsPreviousDraftPhoto() {
        val saved = OdometerDraftStore.capture(context(), "alice", 7, false, photo(), "120", null)
        val invalid = File(folder, "invalid.jpg").apply { writeText("not-an-image") }
        assertThrows(IllegalStateException::class.java) {
            OdometerDraftStore.capture(context(), "alice", 7, false, invalid, "120", null)
        }
        assertEquals(saved, OdometerDraftStore.load(context(), "alice", 7, false)?.photo)
    }
    @Test fun userAndStageAreIsolated() {
        OdometerDraftStore.update(context(), "alice", 7, false, "120", null)
        assertNull(OdometerDraftStore.load(context(), "bob", 7, false))
        assertNull(OdometerDraftStore.load(context(), "alice", 7, true))
    }
    @Test fun enqueuePersistsFinalizationBeforeAnyNetworkCall() {
        val s = session()
        val source = photo()
        val pending = TripFinishQueue.enqueue(context(), s, trip(), 120, source, schedule=false)
        source.delete()
        assertEquals("FINISH_PENDING", pending.status)
        assertEquals(120L, pending.endKm)
        assertEquals(1, TripFinishQueue.pendingTrips(context(), s.username).size)
        assertNull(TripFinishQueue.receipt(context(), s.username, 7)?.confirmedAt)
    }
    @Test fun storedServerConfirmationRemainsAfterPendingPhotoCleanup() {
        val s = session()
        TripFinishQueue.enqueue(context(), s, trip(), 120, photo(), schedule=false)
        TripFinishQueue.recordConfirmation(context(), s.username, 7, trip().copy(status="COMPLETED", endKm=120))
        assertNotNull(TripFinishQueue.receipt(context(), s.username, 7)?.confirmedAt)
        assertTrue(TripFinishQueue.pendingTrips(context(), s.username).isEmpty())
        assertEquals("COMPLETED", TripFinishQueue.confirmed(context(), s.username, 7)?.status)
    }
    @Test fun retryWithAnotherOdometerCannotOverwritePendingOperation() {
        val s = session()
        val source = photo()
        TripFinishQueue.enqueue(context(), s, trip(), 120, source, schedule=false)
        assertThrows(IllegalStateException::class.java) {
            TripFinishQueue.enqueue(context(), s, trip(), 121, source, schedule=false)
        }
        assertEquals(120L, TripFinishQueue.pendingTrips(context(), s.username).single().endKm)
    }
    @Test fun missingFileDoesNotProveServerConfirmation() {
        assertNull(TripFinishQueue.confirmed(context(), "alice", 7))
    }
    @Test fun unexpectedResponseDoesNotConfirmFinalization() {
        val s = session()
        TripFinishQueue.enqueue(context(), s, trip(), 120, photo(), schedule=false)
        assertThrows(IllegalStateException::class.java) {
            TripFinishQueue.recordConfirmation(context(), s.username, 7, trip().copy(status="COMPLETED", endKm=121))
        }
        assertNull(TripFinishQueue.confirmed(context(), s.username, 7))
        assertEquals(1, TripFinishQueue.pendingTrips(context(), s.username).size)
    }
    @Test fun alteredPendingPhotoIsRejectedBeforeNetworkAccess() {
        val s = session()
        TripFinishQueue.enqueue(context(), s, trip(), 120, photo(), schedule=false)
        val stored = folder.walkTopDown().first { it.name == "7.jpg" && it.parentFile?.parentFile?.name == "trip-finishes" }
        stored.writeText("altered")
        assertThrows(IllegalStateException::class.java) { TripFinishQueue.sendOne(context(), s, 7) }
        assertNull(TripFinishQueue.confirmed(context(), s.username, 7))
    }
}
