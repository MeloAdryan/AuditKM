package com.meloadryan.auditkm

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.Instant
import java.util.UUID
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DriverHistoryInstrumentedTest {
    private lateinit var base: Context
    private lateinit var folder: File
    private var previous: DriverSession? = null
    private fun context(): Context = object : ContextWrapper(base) {
        override fun getNoBackupFilesDir(): File = folder
        override fun getDatabasePath(name: String): File = File(folder, "databases/$name").also { it.parentFile?.mkdirs() }
    }
    private fun trip() = MobileTrip(37, "Origem", "Destino", "TST1A23", "COMPLETED", "", 100, 120)
    @Before fun prepare() {
        base = InstrumentationRegistry.getInstrumentation().targetContext
        folder = File(base.cacheDir, "history-test-${UUID.randomUUID()}").apply { check(mkdirs()) }
        previous = DriverSessionRegistry.current
    }
    @After fun cleanup() {
        DriverSessionRegistry.current = previous
        if (::folder.isInitialized) folder.deleteRecursively()
    }
    @Test fun dateSurvivesOfflineReloadAndOtherAccountCannotReadIt() {
        val end = Instant.parse("2026-12-13T00:30:00Z")
        DriverHistoryData.save(context(), "alice", DriverHistoryPage(listOf(DriverHistoryRecord(trip(), end, end)), 2, end))
        val recovered = requireNotNull(DriverHistoryData.load(context(), "alice"))
        assertEquals(end, recovered.entries.single().endedAt)
        assertEquals(end, recovered.fetchedAt)
        assertNull(recovered.nextPage)
        assertNull(DriverHistoryData.load(context(), "bob"))
    }
    @Test fun missingDatesAreNotReplacedWithCurrentTime() {
        DriverHistoryData.save(context(), "alice", DriverHistoryPage(listOf(DriverHistoryRecord(trip(), null, null)), null, Instant.now()))
        val record = requireNotNull(DriverHistoryData.load(context(), "alice")).entries.single()
        assertNull(record.endedAt)
        assertNull(DriverHistoryRow(record, null, 0, false, false).timestamp)
    }
    @Test fun offlineFinishAppearsInHistoryWithoutNetworkPage() {
        val session = DriverSession("history_driver", accessToken = "test", refreshToken = "test")
        val image = File(folder, "camera.jpg")
        val bitmap = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
        try { image.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)) } }
        finally { bitmap.recycle() }
        TripFinishQueue.enqueue(context(), session, trip().copy(status = "IN_PROGRESS", endKm = null), 120, image, schedule = false)
        val row = DriverHistoryData.localRows(context(), session.username, emptyList()).single()
        assertTrue(row.hasPending)
        assertTrue(row.finishPending)
        assertEquals("FINISH_PENDING", row.record.trip.status)
        assertNotNull(row.deviceTime)
        assertNull(row.record.endedAt)
    }
}
