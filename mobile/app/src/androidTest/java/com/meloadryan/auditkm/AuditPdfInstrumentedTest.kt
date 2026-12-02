package com.meloadryan.auditkm

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class AuditPdfInstrumentedTest {
    private fun report(points: Int = 3, events: Int = 0): JSONObject {
        val track = JSONArray()
        repeat(points) { i -> track.put(JSONObject().put("latitude", -9.97 + i * .000001)
            .put("longitude", -67.81).put("recorded_at", java.time.Instant.parse("2026-11-30T12:00:00Z").plusSeconds(i * 10L).toString())) }
        val gaps = JSONArray()
        repeat(events) { gaps.put(JSONObject().put("started_at", "2026-11-30T12:00:00Z")
            .put("ended_at", "2026-11-30T12:02:00Z").put("duration_seconds", 120)) }
        return JSONObject().put("version", 1).put("received_points", points).put("generated_by", "Teste")
            .put("generated_at", "2026-11-30T13:00:00Z").put("justification", "Demonstração de exportação.")
            .put("snapshot", JSONObject().put("origin", "Origem").put("destination", "Destino")
                .put("driver", "Motorista teste").put("vehicle_plate", "TST1A23")
                .put("start_km", 100).put("end_km", 101).put("odometer_km", 1)
                .put("started_at", "2026-11-30T12:00:00Z").put("ended_at", "2026-11-30T13:00:00Z")
                .put("track", track).put("gps_gaps", gaps).put("stops", JSONArray()).put("pending_status", "UNKNOWN")
                .put("comparison", JSONObject().put("status", "NO_REFERENCE")))
    }
    private fun checkPdf(value: JSONObject, images: Map<String, Bitmap> = emptyMap()): Int {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File.createTempFile("audit-pdf-test-", ".pdf", context.cacheDir)
        try {
            val before = value.toString()
            val pages = AuditPdfWriter.write(value, 7, images, if (images.isEmpty()) mapOf("start" to "Foto indisponível", "end" to "Foto indisponível") else emptyMap(), file)
            assertEquals(before, value.toString())
            assertTrue(file.length() > 1000)
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    assertEquals(pages, renderer.pageCount)
                    for (i in 0 until renderer.pageCount) renderer.openPage(i).use { page ->
                        val bitmap = Bitmap.createBitmap(595, 842, Bitmap.Config.ARGB_8888)
                        try {
                            bitmap.eraseColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            assertNotEquals(Color.WHITE, bitmap.getPixel(20, 20))
                        } finally { bitmap.recycle() }
                    }
                }
            }
            return pages
        } finally { file.delete() }
    }
    @Test fun exportsMissingPhotosAndNoGpsWithExplicitDocument() { assertTrue(checkPdf(report(points=0)) >= 1) }
    @Test fun exportsPhotosAndMap() {
        val bitmap = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.DKGRAY) }
        try { assertTrue(checkPdf(report(), mapOf("start" to bitmap, "end" to bitmap)) >= 2) }
        finally { bitmap.recycle() }
    }
    @Test fun paginatesManyEvents() { assertTrue(checkPdf(report(events=80)) > 3) }
    @Test fun rendersRouteWithMoreThan1500Points() { assertTrue(checkPdf(report(points=1801)) >= 1) }
}
