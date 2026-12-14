package com.meloadryan.auditkm

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class StartDraftVehicleInstrumentedTest {
    private lateinit var folder: File
    private lateinit var context: Context

    @Before fun prepare() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        folder = File(base.cacheDir, "start-vehicle-test-${UUID.randomUUID()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) { override fun getNoBackupFilesDir(): File = folder }
    }
    @After fun cleanup() { if (::folder.isInitialized) folder.deleteRecursively() }

    private fun cameraPhoto(): File {
        val file = File(folder, "camera-${UUID.randomUUID()}.jpg")
        val image = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
        try { file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.JPEG, 90, it)) } }
        finally { image.recycle() }
        return file
    }

    @Test fun photoKeepsItsVehicleWhenSelectionChanges() {
        OdometerDraftStore.capture(context, "driver", 7, true, cameraPhoto(), "1000", 11)
        OdometerDraftStore.update(context, "driver", 7, true, "2000", 22)
        val restored = requireNotNull(OdometerDraftStore.load(context, "driver", 7, true))
        assertEquals(22, restored.vehicleId)
        assertEquals(11, restored.photoVehicleId)
        assertTrue(requireNotNull(restored.photo).isFile)
    }

    @Test fun replacementBindsNewPhotoAndRemovesOldCopyAfterSaving() {
        val previous = OdometerDraftStore.capture(context, "driver", 7, true, cameraPhoto(), "1000", 11)
        val replacement = OdometerDraftStore.capture(context, "driver", 7, true, cameraPhoto(), "2000", 22)
        val restored = requireNotNull(OdometerDraftStore.load(context, "driver", 7, true))
        assertEquals(22, restored.photoVehicleId)
        assertEquals(replacement.absolutePath, restored.photo?.absolutePath)
        assertFalse(previous.exists())
    }

    @Test fun invalidPhotoDoesNotReplacePreviousAssociation() {
        val previous = OdometerDraftStore.capture(context, "driver", 7, true, cameraPhoto(), "1000", 11)
        val invalid = File(folder, "empty.jpg").apply { writeBytes(byteArrayOf()) }
        assertThrows(IllegalStateException::class.java) { OdometerDraftStore.capture(context, "driver", 7, true, invalid, "2000", 22) }
        val restored = requireNotNull(OdometerDraftStore.load(context, "driver", 7, true))
        assertEquals(11, restored.vehicleId)
        assertEquals(11, restored.photoVehicleId)
        assertEquals(previous.absolutePath, restored.photo?.absolutePath)
    }

    @Test fun legacyPhotoIsKeptWithoutInventingVehicleAssociation() {
        OdometerDraftStore.capture(context, "driver", 7, true, cameraPhoto(), "1000", 11)
        val metadata = folder.walkTopDown().first { it.name == "7-start.json" }
        val value = JSONObject(metadata.readText()).apply { remove("photo_vehicle_id") }
        metadata.writeText(value.toString())
        val restored = requireNotNull(OdometerDraftStore.load(context, "driver", 7, true))
        assertNull(restored.photoVehicleId)
        assertNotNull(restored.photo)
    }

    @Test fun endDraftRemainsCompatibleWithoutSelectedVehicle() {
        OdometerDraftStore.capture(context, "driver", 7, false, cameraPhoto(), "1200", null)
        val restored = requireNotNull(OdometerDraftStore.load(context, "driver", 7, false))
        assertEquals("1200", restored.kilometers)
        assertNull(restored.photoVehicleId)
        assertNotNull(restored.photo)
    }
}
