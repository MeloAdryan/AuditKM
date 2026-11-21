package com.meloadryan.auditkm

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.time.Duration
import java.time.Instant

@Composable
internal fun AdminPhoto(session: DriverSession, tripId: Int, version: Int, stage: String, label: String) {
    var image by remember(tripId, version, stage) { mutableStateOf<Bitmap?>(null) }
    var message by remember { mutableStateOf("Carregando foto…") }
    var revision by remember { mutableIntStateOf(0) }
    LaunchedEffect(session, tripId, version, stage, revision) {
        image = null
        message = "Carregando foto…"
        try {
            image = withContext(Dispatchers.IO) {
                synchronized(session) {
                    session.adminPhoto("/api/trips/$tripId/audit-reports/$version/photos/$stage/")
                }
            }
            if (image == null) message = "A foto não pôde ser aberta."
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            message = failure.message ?: "Foto indisponível."
        }
    }
    Text(label, fontWeight = FontWeight.Bold)
    val bitmap = image
    if (bitmap != null) {
        Image(bitmap.asImageBitmap(), contentDescription = label,
            contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().height(190.dp))
    } else {
        Text(message)
        TextButton(onClick = { revision += 1 }) { Text("Tentar carregar foto") }
    }
}

private fun DriverSession.adminPhoto(path: String): Bitmap? {
    fun read(): ByteArray {
        val connection = URI("http://127.0.0.1:8000$path").toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Authorization", "Bearer $accessToken")
            val status = connection.responseCode
            if (status !in 200..299) throw ApiFailure(status, "Foto indisponível (HTTP $status).")
            return connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var count = input.read(buffer)
                while (count != -1) {
                    require(output.size() + count <= 12 * 1024 * 1024) { "A foto excede o limite de visualização." }
                    output.write(buffer, 0, count)
                    count = input.read(buffer)
                }
                output.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }
    val bytes = try {
        read()
    } catch (failure: ApiFailure) {
        if (failure.status != 401) throw failure
        authenticatedRequest("/api/auth/me/")
        read()
    }
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    var sample = 1
    while (options.outWidth / sample > 1600 || options.outHeight / sample > 1600) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
}

@Composable
internal fun AdminCsvExport(rows: List<List<String>>, enabled: Boolean) {
    val context = LocalContext.current
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val lines = listOf(listOf("Viagem", "Origem", "Destino", "Motorista", "Veículo", "Classificação")) + rows
                    val csv = lines.joinToString("\r\n") { row -> row.joinToString(",") { csvCell(it) } }
                    requireNotNull(context.contentResolver.openOutputStream(uri)).bufferedWriter(Charsets.UTF_8).use { it.write("\uFEFF$csv") }
                }
                message = "CSV desta página salvo."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                message = failure.message ?: "Não foi possível salvar o CSV."
            }
        }
    }
    OutlinedButton(enabled = enabled && rows.isNotEmpty(), onClick = { launcher.launch("AuditKM-relatorios.csv") }) { Text("Exportar CSV desta página") }
    if (message.isNotBlank()) Text(message)
}

private fun csvCell(value: String): String {
    val safe = if (value.firstOrNull() in listOf('=', '+', '-', '@', '\t', '\r', '\n')) "'$value" else value
    return "\"${safe.replace("\"", "\"\"")}\""
}

@Composable
internal fun AdminPdfExport(report: JSONObject, tripId: Int) {
    val context = LocalContext.current
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val snapshot = report.getJSONObject("snapshot")
                    val comparison = snapshot.optJSONObject("comparison") ?: JSONObject()
                    val document = PdfDocument()
                    try {
                        val lines = listOf(
                            "AuditKM - Relatório de auditoria",
                            "Viagem #$tripId - Versão ${report.getInt("version")}",
                            "Origem: ${snapshot.auditText("origin")}",
                            "Destino: ${snapshot.auditText("destination")}",
                            "Motorista: ${snapshot.auditText("driver")}",
                            "Veículo: ${snapshot.auditText("vehicle_plate")}",
                            "Início: ${auditTime(snapshot.optString("started_at"))}",
                            "Final: ${auditTime(snapshot.optString("ended_at"))}",
                            "Distância pelo hodômetro: ${auditKm(snapshot.auditNumber("odometer_km"))}",
                            "Distância GPS: ${auditKm(comparison.auditNumber("gps_km"))}",
                            "Situação da comparação: ${comparison.auditText("status")}",
                            "Pontos recebidos: ${report.optInt("received_points")}",
                            "Gerado em: ${auditTime(report.optString("generated_at"))}",
                            "Justificativa: ${report.auditText("justification")}",
                            "Relatório resumido. Mapa, fotos e histórico completos no aplicativo."
                        )
                        val paint = Paint().apply { textSize = 12f; color = android.graphics.Color.rgb(16, 43, 73) }
                        var number = 1
                        var page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, number).create())
                        var y = 44f
                        lines.forEach { line ->
                            var remaining = line.replace('\n', ' ').replace('\r', ' ')
                            while (remaining.isNotEmpty()) {
                                if (y > 792f) {
                                    document.finishPage(page)
                                    number += 1
                                    page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, number).create())
                                    y = 44f
                                }
                                val count = paint.breakText(remaining, true, 515f, null).coerceAtLeast(1)
                                page.canvas.drawText(remaining.take(count), 40f, y, paint)
                                remaining = remaining.drop(count)
                                y += 18f
                            }
                            y += 6f
                        }
                        document.finishPage(page)
                        requireNotNull(context.contentResolver.openOutputStream(uri)).use(document::writeTo)
                    } finally {
                        document.close()
                    }
                }
                message = "PDF resumido salvo."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                message = failure.message ?: "Não foi possível salvar o PDF."
            }
        }
    }
    OutlinedButton(onClick = { launcher.launch("AuditKM-viagem-$tripId-v${report.optInt("version")}.pdf") }) { Text("Exportar PDF resumido") }
    if (message.isNotBlank()) Text(message)
}
