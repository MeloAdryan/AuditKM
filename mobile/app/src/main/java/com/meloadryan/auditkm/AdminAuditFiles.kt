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
internal fun AdminPdfExport(session: DriverSession, report: JSONObject, tripId: Int) {
    val context = LocalContext.current
    var message by remember { mutableStateOf("") }
    var exporting by remember { mutableStateOf(false) }
    var requested by remember { mutableStateOf<JSONObject?>(null) }
    var requestedTrip by remember { mutableIntStateOf(tripId) }
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val selected = requested
        val selectedTrip = requestedTrip
        if (uri != null && selected != null) scope.launch {
            exporting = true
            message = "Obtendo fotos protegidas e montando o documento…"
            try {
                val result = withContext(Dispatchers.IO) {
                    val images = linkedMapOf<String, Bitmap>()
                    val errors = linkedMapOf<String, String>()
                    val temporary = java.io.File.createTempFile("auditkm-report-", ".pdf", context.cacheDir)
                    try {
                        synchronized(session) {
                            check(!session.closed) { "Entre novamente para exportar as evidências." }
                            for (stage in listOf("start", "end")) {
                                try {
                                    val image = session.adminPhoto("/api/trips/$selectedTrip/audit-reports/${selected.getInt("version")}/photos/$stage/")
                                    if (image != null) images[stage] = image
                                    else errors[stage] = "A foto não pôde ser decodificada nesta exportação."
                                } catch (cancelled: CancellationException) { throw cancelled }
                                catch (failure: ApiFailure) {
                                    if (failure.status == 401 || failure.status == 403) throw failure
                                    errors[stage] = "Foto indisponível nesta exportação (HTTP ${failure.status})."
                                } catch (_: Exception) { errors[stage] = "Não foi possível obter esta foto. Confira a conexão e tente exportar novamente." }
                            }
                        }
                        val pages = AuditPdfWriter.write(selected, selectedTrip, images, errors, temporary)
                        check(temporary.length() > 0)
                        requireNotNull(context.contentResolver.openOutputStream(uri)).use { output ->
                            temporary.inputStream().use { input -> input.copyTo(output) }
                        }
                        pages to errors.size
                    } finally {
                        images.values.forEach { it.recycle() }
                        temporary.delete()
                    }
                }
                message = if (result.second == 0) "PDF salvo com ${result.first} páginas, fotos e croqui do percurso."
                    else "PDF salvo com ${result.first} páginas e ${result.second} aviso(s) de fotos indisponíveis. Confira o documento."
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { message = failure.message ?: "Não foi possível salvar o PDF." }
            finally { exporting = false; requested = null }
        } else {
            if (uri != null) message = "A seleção foi interrompida. Abra a versão desejada e exporte novamente."
            requested = null
        }
    }
    OutlinedButton(enabled = !exporting, onClick = {
        requested = JSONObject(report.toString())
        requestedTrip = tripId
        launcher.launch("AuditKM-viagem-$tripId-v${report.optInt("version")}.pdf")
    }) { Text(if (exporting) "Preparando PDF…" else "Exportar relatório PDF") }
    if (message.isNotBlank()) Text(message)
}
