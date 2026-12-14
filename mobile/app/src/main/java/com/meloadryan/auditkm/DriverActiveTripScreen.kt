package com.meloadryan.auditkm

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun DriverActiveTripScreen(session: DriverSession, trip: MobileTrip, busy: Boolean,
    onBusy: (Boolean) -> Unit, onFinish: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycle = (context as? ComponentActivity)?.lifecycle
    val tracking = TripLocationService.state.value
    val active = tracking.tripId == trip.id
    var details by rememberSaveable(trip.id) { mutableStateOf(false) }
    var summary by remember(session.username, trip.id) { mutableStateOf<JSONObject?>(null) }
    var stale by remember(trip.id) { mutableStateOf(true) }
    var notice by remember(trip.id) { mutableStateOf("") }
    var lastPosition by remember(trip.id) { mutableStateOf<RecoveredPosition?>(null) }
    var queue by remember(trip.id) { mutableStateOf<TripQueueStatus?>(null) }
    var queueError by remember(trip.id) { mutableStateOf(false) }
    var now by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(session.username, trip.id, lifecycle) {
        suspend fun refreshVisible() {
            if (summary == null) {
                summary = withContext(Dispatchers.IO) { runCatching { DriverHomeData.loadSummary(context, session.username, trip.id) }.getOrNull() }
            }
            var nextRemote = 0L
            while (true) {
                now = Instant.now()
                try {
                    val local = withContext(Dispatchers.IO) {
                        TripPointQueue.status(context, trip.id) to TripRecoveryStore.position(context, session.username, trip.id)
                    }
                    queue = local.first; lastPosition = local.second; queueError = false
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { queueError = true }
                val tick = android.os.SystemClock.elapsedRealtime()
                if (tick >= nextRemote) {
                    try {
                        val fresh = withContext(Dispatchers.IO) { session.authenticatedRequest("/api/trips/${trip.id}/live-summary/") }
                        check(fresh.getInt("trip_id") == trip.id)
                        summary = fresh; stale = false; notice = ""
                        withContext(Dispatchers.IO) { runCatching { DriverHomeData.saveSummary(context, session.username, trip.id, fresh) } }
                        if (fresh.optString("status") != "IN_PROGRESS") notice = "O estado da viagem mudou no servidor. Use Atualizar viagem antes de continuar."
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (failure: Exception) {
                        stale = true
                        if (failure is ApiFailure && failure.status in setOf(401, 403, 404)) {
                            summary = null; notice = "Acesso não confirmado. Atualize a viagem ou entre novamente."
                        } else notice = "Resumo sem atualização. Os registros pendentes continuam no celular."
                    }
                    nextRemote = android.os.SystemClock.elapsedRealtime() + 30_000L
                }
                delay(5_000L)
            }
        }
        if (lifecycle != null) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { refreshVisible() }
        else refreshVisible()
    }
    val gps = summary?.optJSONObject("gps")
    val progress = summary?.optJSONObject("progress")
    val distance = gps?.takeUnless { it.isNull("gps_km") }?.optDouble("gps_km")?.takeIf { it.isFinite() && it >= 0 }
    val elapsed = summary?.takeUnless { it.isNull("elapsed_seconds") }?.optLong("elapsed_seconds")?.takeIf { it >= 0 }
    val precision = tracking.accuracyMeters?.takeIf { active && it.isFinite() && it >= 0 }
    val oldPoint = active && tracking.lastRecordedAt?.let { java.time.Duration.between(it, now).seconds > 60 } == true
    val historical = lastPosition
    val mapState = if (active) tracking else historical?.let {
        TrackingState(latitude = it.latitude, longitude = it.longitude, accuracyMeters = it.accuracy, lastRecordedAt = it.recordedAt)
    }
    Column(modifier.fillMaxWidth()) {
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
            item { ActiveTripCard {
                Text("${trip.origin} → ${trip.destination}", fontWeight = FontWeight.SemiBold, color = DriverNavy)
                Text("Veículo ${trip.plate}", color = DriverMuted)
                Text(if (active) "Coleta ativa" else "Coleta pausada ou ainda não retomada", color = DriverTeal)
            } }
            item {
                if (mapState != null) Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))) {
                    LiveTripMap(mapState, isLive = active, expanded = true)
                } else ActiveTripCard { Text("O mapa será exibido quando houver uma posição salva. A coleta não depende do carregamento do mapa.", color = DriverMuted) }
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActiveMetric("Tempo no resumo", elapsed?.let { "${it / 3600}h ${(it % 3600) / 60}min" } ?: "—", Modifier.weight(1f))
                    ActiveMetric("GPS recebido", distance?.let { String.format(Locale.forLanguageTag("pt-BR"), "%.1f km", it) } ?: "—", Modifier.weight(1f))
                    ActiveMetric("Precisão atual", precision?.let { "${it.toInt()} m" } ?: "—", Modifier.weight(1f))
                }
            }
            item { ActiveTripCard {
                Text("Dados do percurso", fontWeight = FontWeight.SemiBold, color = DriverNavy)
                Text("Tempo e distância correspondem ao resumo do servidor, atualizado a cada 30 segundos enquanto esta tela estiver aberta.", color = DriverMuted)
                summary?.optString("snapshot_at")?.takeIf { it.isNotBlank() }?.let { Text("Resumo: ${activeTripTime(it)}", color = DriverMuted) }
                if (stale) Text("Exibindo o último resumo disponível.", color = DriverMuted)
                if (gps?.optString("coverage_status") == "PARTIAL") Text("Distância parcial: há trechos sem dados suficientes.", color = DriverMuted)
                if (oldPoint) Text("Sem posição nova há mais de 60 segundos.", color = MaterialTheme.colorScheme.error)
                if (precision != null && precision > 37f) Text("Precisão baixa. Procure uma área aberta quando for seguro.", color = MaterialTheme.colorScheme.error)
                if (active && tracking.lastRecordedAt == null) Text("Aguardando a primeira posição do Android.", color = DriverMuted)
                if (!active && historical != null) Text("O mapa mostra uma posição histórica, não uma localização ao vivo.", color = DriverMuted)
                if (notice.isNotBlank()) Text(notice, color = DriverMuted)
            } }
            item { ActiveTripCard {
                Text("Etapas da viagem", fontWeight = FontWeight.SemiBold, color = DriverNavy)
                ActiveStage("Saída da origem", progress, "departed_at")
                ActiveStage("Chegada ao destino", progress, "arrived_at")
                ActiveStage("Retorno à origem", progress, "returned_at")
                Text(when (progress?.optString("status")) {
                    "NO_PLACE_REFERENCE" -> "Origem e destino sem referência geográfica. As etapas não podem ser reconhecidas automaticamente."
                    "AWAITING_ARRIVAL_WITHOUT_DEPARTURE" -> "A saída não foi observada. A chegada ainda pode ser reconhecida."
                    "CONFIRMING_ARRIVAL" -> "Aguardando permanência no destino para confirmar a chegada."
                    else -> "As etapas dependem dos pontos recebidos. Chegar ao destino não encerra a viagem."
                }, color = DriverMuted)
            } }
            item { ActiveTripCard {
                Text("Sincronização", fontWeight = FontWeight.SemiBold, color = DriverNavy)
                Text(if (queueError) "Não foi possível conferir a fila local." else queue?.let { "${it.pendingCount} pontos aguardando envio" } ?: "Conferindo registros…", color = DriverMuted)
                queue?.lastConfirmedAt?.let { Text("Último envio confirmado: ${activeTripTime(it.toString())}", color = DriverMuted) }
                if (tracking.syncError.isNotBlank() && active) Text(tracking.syncError, color = DriverMuted)
                TripPointSync(session, trip.id, onBusy)
            } }
            item { ActiveTripCard {
                TextButton(onClick = { details = !details }, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (details) "Ocultar detalhes do GPS" else "Detalhes do GPS") }
                if (!busy) TrackingControls(session, trip.id, compact = true, details = details)
                else Text("Aguarde o envio dos registros…", color = DriverMuted)
                Text("Pausar a coleta interrompe novos pontos, mas mantém a viagem aberta. Retome a coleta para registrar o restante do percurso.", color = DriverMuted)
            } }
        }
        Button(enabled = !busy && (tracking.tripId == null || active) && (summary == null || summary?.optString("status") == "IN_PROGRESS"),
            onClick = onFinish, modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp).heightIn(min = 56.dp),
            colors = ButtonDefaults.buttonColors(containerColor = DriverNavy)) { Text("Finalizar viagem") }
    }
}

@Composable
private fun ActiveTripCard(content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun ActiveMetric(label: String, value: String, modifier: Modifier) {
    Card(modifier, shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(value, fontWeight = FontWeight.Bold, color = DriverNavy)
            Text(label, style = MaterialTheme.typography.labelMedium, color = DriverMuted)
        }
    }
}

@Composable
private fun ActiveStage(label: String, progress: JSONObject?, field: String) {
    val timestamp = progress?.takeUnless { it.isNull(field) }?.optString(field)?.takeIf { it.isNotBlank() }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("${if (timestamp != null) "✓" else "○"} $label", color = DriverNavy)
        Text(timestamp?.let(::activeTripTime) ?: if (progress == null) "Sem confirmação disponível" else "Não observada nos dados recebidos", color = DriverMuted)
    }
}

private fun activeTripTime(value: String): String = runCatching {
    DateTimeFormatter.ofPattern("dd/MM HH:mm:ss").withZone(ZoneId.systemDefault()).format(Instant.parse(value))
}.getOrDefault("Horário indisponível")
