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
class FinishReceiptDetailsInstrumentedTest {
    private lateinit var base: Context
    private lateinit var folder: File
    private var previous: DriverSession? = null
    private fun context(): Context = object : ContextWrapper(base) {
        override fun getNoBackupFilesDir(): File = folder
    }
    private fun session() = DriverSession("receipt_test", accessToken = "test", refreshToken = "test")
    private fun trip() = MobileTrip(27, "Origem", "Destino", "TST1A23", "IN_PROGRESS", "", 100, null)
    private fun photo(): File {
        val file = File(folder, "camera-${UUID.randomUUID()}.jpg")
        val bitmap = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
        try { file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)) } }
        finally { bitmap.recycle() }
        return file
    }
    @Before fun prepare() {
        base = InstrumentationRegistry.getInstrumentation().targetContext
        folder = File(base.cacheDir, "receipt-details-${UUID.randomUUID()}").apply { check(mkdirs()) }
        previous = DriverSessionRegistry.current
    }
    @After fun cleanup() {
        DriverSessionRegistry.current = previous
        if (::folder.isInitialized) folder.deleteRecursively()
    }
    @Test fun pendingReceiptSurvivesTemporaryPhotoDeletion() {
        val session = session()
        val temporary = photo()
        TripFinishQueue.enqueue(context(), session, trip(), 120, temporary, schedule = false)
        temporary.delete()
        val receipt = requireNotNull(TripFinishQueue.details(context(), session.username, 27))
        assertEquals(120L, receipt.kilometers)
        assertNotNull(receipt.capturedAt)
        assertTrue(receipt.localPhotoAvailable)
        assertNull(receipt.confirmedAt)
    }
    @Test fun confirmedReceiptPreservesDeviceTimeAfterPhotoCleanup() {
        val session = session()
        TripFinishQueue.enqueue(context(), session, trip(), 120, photo(), schedule = false)
        val deviceTime = TripFinishQueue.details(context(), session.username, 27)?.capturedAt
        TripFinishQueue.recordConfirmation(context(), session.username, 27, trip().copy(status = "COMPLETED", endKm = 120))
        val receipt = requireNotNull(TripFinishQueue.details(context(), session.username, 27))
        assertEquals(deviceTime, receipt.capturedAt)
        assertNotNull(receipt.confirmedAt)
        assertFalse(receipt.localPhotoAvailable)
        assertEquals("COMPLETED", receipt.trip.status)
    }
    @Test fun missingPendingPhotoDoesNotBecomeConfirmation() {
        val session = session()
        TripFinishQueue.enqueue(context(), session, trip(), 120, photo(), schedule = false)
        folder.walkTopDown().first { it.name == "27.jpg" && it.parentFile?.parentFile?.name == "trip-finishes" }.delete()
        val receipt = requireNotNull(TripFinishQueue.details(context(), session.username, 27))
        assertFalse(receipt.localPhotoAvailable)
        assertNull(receipt.confirmedAt)
    }
    @Test fun receiptsAreIsolatedByAccountAndMissingReceiptStaysAbsent() {
        val session = session()
        TripFinishQueue.enqueue(context(), session, trip(), 120, photo(), schedule = false)
        assertNull(TripFinishQueue.details(context(), "another_driver", 27))
        assertNull(TripFinishQueue.details(context(), session.username, 28))
    }
}
