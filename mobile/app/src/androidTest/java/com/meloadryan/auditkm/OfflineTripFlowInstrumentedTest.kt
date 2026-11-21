package com.meloadryan.auditkm

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class OfflineTripFlowInstrumentedTest {
    private val arguments = InstrumentationRegistry.getArguments()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val tripId get() = arguments.getString("tripId")!!.toInt()

    private fun session() = DriverSession(
        username = arguments.getString("username")!!,
        role = "DRIVER",
        accessToken = arguments.getString("access")!!,
        refreshToken = arguments.getString("refresh")!!
    )

    @Test
    fun photoAndOdometerSurviveOfflineSubmission() {
        assumeTrue(arguments.getString("stage") == "offline")
        val session = session()
        val store = DriverSessionStore(context)
        store.save(session)
        session.sessionStore = store
        val photo = File(context.cacheDir, "offline-flow-test.jpg")
        val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        try {
            photo.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
            val trip = MobileTrip(tripId, "Origem de validação", "Destino de validação", "TST1A23", "IN_PROGRESS", "Validação automatizada", 100L, null)
            val pending = TripFinishQueue.submit(context, session, trip, 120, photo)
            assertEquals("FINISH_PENDING", pending.status)
            assertEquals(120L, pending.endKm)
            assertEquals(tripId, TripFinishQueue.pendingTrips(context, session.username).single().id)
            FinishSyncJobService.cancel(context)
        } finally {
            bitmap.recycle()
            photo.delete()
        }
    }

    @Test
    fun savedFinalizationSynchronizesAfterAnotherProcessStarts() {
        assumeTrue(arguments.getString("stage") == "online")
        DriverSessionRegistry.current = null
        val session = requireNotNull(DriverSessionStore(context).restore())
        assertEquals(arguments.getString("username"), session.username)
        assertEquals(tripId, TripFinishQueue.pendingTrips(context, session.username).single().id)
        FinishSyncJobService.schedule(context)
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(
            "cmd jobscheduler run -f com.meloadryan.auditkm 84110"
        ).close()
        val limit = System.currentTimeMillis() + 60_000L
        while (TripFinishQueue.pendingTrips(context, session.username).isNotEmpty() && System.currentTimeMillis() < limit) {
            Thread.sleep(1000)
        }
        val confirmed = session.authenticatedRequest("/api/trips/$tripId/").toMobileTrip()
        assertEquals("COMPLETED", confirmed.status)
        assertEquals(120L, confirmed.endKm)
        assertTrue(TripFinishQueue.pendingTrips(context, session.username).isEmpty())
        val retry = TripFinishQueue.sendOne(context, session, tripId)
        assertEquals("COMPLETED", retry.status)
        FinishSyncJobService.cancel(context)
    }
}
