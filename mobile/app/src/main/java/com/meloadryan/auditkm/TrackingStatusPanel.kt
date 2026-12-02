package com.meloadryan.auditkm

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun TrackingStatusPanel(tripId: Int, tracking: TrackingState) {
    val context = LocalContext.current.applicationContext
    var queue by remember(tripId) { mutableStateOf<TripQueueStatus?>(null) }
    var readError by remember(tripId) { mutableStateOf(false) }
    var now by remember(tripId) { mutableStateOf(Instant.now()) }
    LaunchedEffect(tripId) {
        while (true) {
            try {
                queue = withContext(Dispatchers.IO) { TripPointQueue.status(context, tripId) }
                readError = false
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                readError = true
            }
            now = Instant.now()
            delay(5_000L)
        }
    }
    val formatter = remember { DateTimeFormatter.ofPattern("dd/MM HH:mm:ss").withZone(ZoneId.systemDefault()) }
    val active = tracking.tripId == tripId
    val recorded = tracking.lastRecordedAt.takeIf { active }
    val accuracy = tracking.accuracyMeters?.takeIf { active && it.isFinite() && it >= 0f }
    val stale = recorded != null && java.time.Duration.between(recorded, now).seconds > 60
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Aguardando envio: " + if (readError) "não foi possível consultar a fila" else queue?.pendingCount?.toString().orEmpty().ifEmpty { "consultando…" })
        Text("Último envio confirmado: " + (queue?.lastConfirmedAt?.let(formatter::format) ?: "nenhum registrado"))
        if (readError) Text("A contagem pode estar desatualizada. Não apague os dados do aplicativo.", color = Color(0xFF9B4D00))
        Text("Última posição da coleta atual: " + (recorded?.let(formatter::format) ?: "aguardando coleta nesta sessão"))
        if (active && tracking.latitude != null && tracking.longitude != null) {
            Text(String.format(Locale.US, "Latitude %.6f · Longitude %.6f", tracking.latitude, tracking.longitude))
        }
        val message = when {
            !active -> "Coleta inativa nesta viagem."
            recorded == null -> "Aguardando a primeira posição do Android."
            stale -> "Posição desatualizada: sem novo ponto há mais de 60 segundos."
            accuracy == null -> "Precisão não informada pelo Android."
            accuracy > 37f -> "Precisão baixa (${accuracy.toInt()} m). Procure um local aberto quando for seguro."
            else -> "Precisão dentro da meta de 37 m (${accuracy.toInt()} m)."
        }
        Text(message, color = if (stale || (accuracy != null && accuracy > 37f)) Color(0xFF9B4D00) else Color(0xFF126C65))
        Text("A precisão é uma estimativa do Android. A meta de 37 m é separada da tolerância de desvio de rota.")
    }
}
