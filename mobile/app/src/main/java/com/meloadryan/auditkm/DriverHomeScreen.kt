package com.meloadryan.auditkm

import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val HomeAmber = Color(0xFF86551B)
private val HomeAmberBackground = Color(0xFFFBF4E7)

@Composable
internal fun DriverHomeScreen(session: DriverSession, trips: List<MobileTrip>, activeTrip: MobileTrip?,
    loading: Boolean, busy: Boolean, hasMore: Boolean, onRefresh: () -> Unit, onMore: () -> Unit,
    onOpenTrip: (MobileTrip) -> Unit, onHistory: () -> Unit, onRemoteTripChanged: (MobileTrip) -> Unit,
    screenNotice: String = "", screenError: String = "",
    modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycle = (context as? ComponentActivity)?.lifecycle
    val scope = rememberCoroutineScope()
    val latestTrips by rememberUpdatedState(trips)
    val remoteChanged by rememberUpdatedState(onRemoteTripChanged)
    var overview by remember(session.username) { mutableStateOf<HomeSyncOverview?>(null) }
    var syncError by remember(session.username) { mutableStateOf("") }
    var sendNotice by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var summary by remember(activeTrip?.id) { mutableStateOf<JSONObject?>(null) }
    var summaryError by remember(activeTrip?.id) { mutableStateOf("") }
    var sampledAt by remember(activeTrip?.id) { mutableStateOf<Long?>(null) }
    var fromDisk by remember(activeTrip?.id) { mutableStateOf(false) }
    var now by remember { mutableStateOf(Instant.now()) }
    var tick by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }

    LaunchedEffect(session.username, activeTrip?.id, revision, lifecycle) {
        suspend fun collectVisibleData() = coroutineScope {
            launch {
                while (true) {
                    try {
                        val fresh = withContext(Dispatchers.IO) { DriverHomeData.synchronization(context, session.username, latestTrips) }
                        val previous = overview
                        if (previous != null && (previous.pointCount != fresh.pointCount || previous.pendingFinishes.size != fresh.pendingFinishes.size)) sendNotice = ""
                        overview = fresh
                        syncError = ""
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { overview = null; sendNotice = ""; syncError = "Não foi possível conferir o envio. Os dados continuam no celular." }
                    delay(5_000L)
                }
            }
            launch {
                while (true) { now = Instant.now(); tick = SystemClock.elapsedRealtime(); delay(1_000L) }
            }
            if (activeTrip != null) launch {
                if (summary == null) {
                    summary = withContext(Dispatchers.IO) { runCatching { DriverHomeData.loadSummary(context, session.username, activeTrip.id) }.getOrNull() }
                    fromDisk = summary != null
                }
                while (true) {
                    try {
                        val fresh = withContext(Dispatchers.IO) { session.authenticatedRequest("/api/trips/${activeTrip.id}/live-summary/") }
                        check(fresh.getInt("trip_id") == activeTrip.id)
                        summary = fresh; sampledAt = SystemClock.elapsedRealtime(); fromDisk = false; summaryError = ""
                        withContext(Dispatchers.IO) { runCatching { DriverHomeData.saveSummary(context, session.username, activeTrip.id, fresh) } }
                        if (fresh.optString("status") in setOf("COMPLETED", "CANCELLED")) {
                            val changed = activeTrip.copy(status = fresh.getString("status"),
                                endKm = if (fresh.isNull("end_km")) activeTrip.endKm else fresh.getLong("end_km"))
                            withContext(Dispatchers.IO) { runCatching { TripRecoveryStore.saveTrips(context, session.username, listOf(changed)) } }
                            remoteChanged(changed)
                        }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (failure: Exception) {
                        if (failure is ApiFailure && failure.status in setOf(401, 403, 404)) {
                            summary = null; sampledAt = null; fromDisk = false
                            summaryError = "Não foi possível confirmar o acesso a esta viagem. Atualize ou entre novamente."
                        } else summaryError = "Resumo sem atualização. A distância pode não incluir os últimos pontos."
                    }
                    delay(30_000L)
                }
            }
        }
        if (lifecycle != null) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { collectVisibleData() }
        else collectVisibleData()
    }

    val sync = overview
    val pendingTrips = sync?.affectedTripCount ?: 0
    val blockedStart = activeTrip != null || sync == null || sync.pendingFinishes.isNotEmpty() || sending
    val completed = trips.filter { it.status == "COMPLETED" }.take(2)
    val planned = trips.filter { it.status == "PLANNED" }
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
        item {
            HomeHeader(session.username, when {
                syncError.isNotBlank() || sync?.unassignedRecords == true -> "Conferir envio"
                sync == null -> "Verificando"
                pendingTrips > 0 -> "$pendingTrips ${if (pendingTrips == 1) "pendência" else "pendências"}"
                else -> "Sincronizado"
            }, sync != null && pendingTrips == 0 && !sync.unassignedRecords, pendingTrips > 0)
        }
        if (screenNotice.isNotBlank()) item { Text(screenNotice, Modifier.padding(horizontal = 20.dp), color = DriverMuted) }
        if (screenError.isNotBlank()) item { Text(screenError, Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.error) }
        if (sync != null && pendingTrips > 0) item {
            Card(Modifier.fillMaxWidth().padding(horizontal = 20.dp), shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, Color(0xFFE4C998)), colors = CardDefaults.cardColors(containerColor = HomeAmberBackground)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Dados aguardando envio", color = HomeAmber, fontWeight = FontWeight.SemiBold)
                    Text("${sync.pointCount} pontos GPS · ${sync.pendingFinishes.size} finalizações", color = HomeAmber)
                    OutlinedButton(enabled = !busy && !sending, modifier = Modifier.heightIn(min = 48.dp), onClick = {
                        sending = true; sendNotice = ""
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { DriverHomeData.sendPending(context, session, latestTrips) }
                                val fresh = withContext(Dispatchers.IO) { DriverHomeData.synchronization(context, session.username, latestTrips) }
                                overview = fresh
                                sendNotice = if (fresh.affectedTripCount == 0) "Última tentativa de envio confirmada." else "Ainda há dados pendentes. O aplicativo continuará tentando enviar."
                                revision += 1
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) { sendNotice = "Envio não confirmado. Os dados foram preservados no celular." }
                            finally { sending = false }
                        }
                    }) { Text(if (sending) "Enviando…" else "Enviar") }
                }
            }
        }
        if (syncError.isNotBlank() || sync?.unassignedRecords == true) item {
            Text(syncError.ifBlank { "Existem registros neste aparelho que precisam ser conferidos. Não apague os dados do aplicativo." },
                modifier = Modifier.padding(horizontal = 20.dp), color = DriverMuted)
        }
        if (sendNotice.isNotBlank()) item { Text(sendNotice, Modifier.padding(horizontal = 20.dp), color = DriverMuted) }
        if (activeTrip != null) item {
            ActiveHomeTrip(activeTrip, summary, sampledAt, tick, now, fromDisk, summaryError,
                busy || sending, { onOpenTrip(activeTrip) })
        }
        sync?.pendingFinishes?.take(2)?.forEach { pending -> item(key = "pending-${pending.id}") {
            HomeWhiteCard {
                Text("Finalização salva no celular", color = HomeAmber, fontWeight = FontWeight.SemiBold)
                Text("${pending.origin} → ${pending.destination}", color = DriverNavy)
                TextButton(enabled = !busy && !sending, onClick = { onOpenTrip(pending) }) { Text("Conferir comprovante") }
            }
        } }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text("Próximas", fontWeight = FontWeight.SemiBold, color = DriverNavy)
                TextButton(enabled = !loading && !busy && !sending, onClick = { revision += 1; onRefresh() }) { Text("Atualizar") }
            }
        }
        if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) }
        if (!loading && planned.isEmpty()) item { Text("Nenhuma viagem planejada nos registros carregados.", Modifier.padding(horizontal = 20.dp), color = DriverMuted) }
        planned.forEach { trip -> item(key = "planned-${trip.id}") {
            HomeWhiteCard {
                Text("${trip.origin} → ${trip.destination}", fontWeight = FontWeight.SemiBold, color = DriverNavy)
                Text("Planejada · confirme o veículo ao iniciar", color = DriverMuted)
                OutlinedButton(enabled = !busy && !blockedStart, modifier = Modifier.heightIn(min = 48.dp), onClick = { onOpenTrip(trip) }) { Text("Iniciar viagem") }
                if (blockedStart) Text(when {
                    sync == null -> "Aguarde a conferência da sincronização antes de iniciar."
                    sending -> "Aguarde o envio em andamento."
                    else -> "Finalize a viagem ativa e confirme o envio da finalização para iniciar outra."
                }, color = DriverMuted)
            }
        } }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text("Concluídas", fontWeight = FontWeight.SemiBold, color = DriverNavy)
                TextButton(enabled = !busy && !sending, onClick = onHistory) { Text("Ver todas") }
            }
        }
        completed.forEach { trip -> item(key = "completed-${trip.id}") {
            HomeWhiteCard {
                Text("${trip.origin} → ${trip.destination}", fontWeight = FontWeight.SemiBold, color = DriverNavy)
                val distance = if (trip.startKm != null && trip.endKm != null && trip.endKm >= trip.startKm) trip.endKm - trip.startKm else null
                Text("Veículo ${trip.plate}" + (distance?.let { " · $it km pelo hodômetro" } ?: ""), color = DriverMuted)
                val state = sync?.byTrip?.get(trip.id)
                Text(when { state == null -> "Consultando envio…"; state.pendingCount > 0 -> "${state.pendingCount} pontos aguardando envio"; else -> "Sem pontos pendentes neste aparelho" }, color = DriverMuted)
                TextButton(enabled = !busy && !sending, onClick = { onOpenTrip(trip) }) { Text("Ver viagem") }
            }
        } }
        if (hasMore) item {
            OutlinedButton(enabled = !loading && !busy && !sending, onClick = onMore,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).heightIn(min = 48.dp)) { Text("Carregar mais viagens") }
        }
    }
}

@Composable
private fun HomeHeader(username: String, status: String, synchronized: Boolean, pending: Boolean) {
    Column(Modifier.fillMaxWidth().background(DriverNavy, RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp))
        .padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Olá, $username", color = Color(0xFFD2DBE3), fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            val background = when { pending -> Color(0xFFF4E6CB); synchronized -> Color(0xFFDCEFE9); else -> Color(0xFFE3E7EC) }
            Text(status, color = if (pending) HomeAmber else if (synchronized) DriverTeal else DriverMuted,
                fontSize = 12.sp, modifier = Modifier.widthIn(max = 142.dp).background(background, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 6.dp))
        }
        Text("Início", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ActiveHomeTrip(trip: MobileTrip, summary: JSONObject?, sampledAt: Long?, tick: Long, now: Instant,
    fromDisk: Boolean, error: String, busy: Boolean, onContinue: () -> Unit) {
    val tracking = TripLocationService.state.value.takeIf { it.tripId == trip.id }
    val latest = summary?.optJSONObject("last_point")
    val recordedAt = tracking?.lastRecordedAt ?: latest?.optString("recorded_at")?.let { runCatching { Instant.parse(it) }.getOrNull() }
    val recent = recordedAt != null && Duration.between(recordedAt, now).seconds in -30L..60L
    val accuracy = (tracking?.accuracyMeters?.toDouble() ?: latest?.takeUnless { it.isNull("accuracy_m") }?.optDouble("accuracy_m"))
        ?.takeIf { it.isFinite() && it >= 0 && recent }
    val gps = summary?.optJSONObject("gps")
    val distance = gps?.takeUnless { it.isNull("gps_km") }?.optDouble("gps_km")?.takeIf { it.isFinite() && it >= 0 }
    val baseSeconds = summary?.opt("elapsed_seconds")?.toString()?.toLongOrNull()?.takeIf { it >= 0 }
    val elapsed = baseSeconds?.let { it + if (!fromDisk && sampledAt != null && summary?.optString("status") == "IN_PROGRESS") ((tick - sampledAt).coerceAtLeast(0) / 1000) else 0 }
    Card(Modifier.fillMaxWidth().padding(horizontal = 20.dp), shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = DriverNavy, contentColor = Color.White)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text("Em andamento", color = Color(0xFFD2DBE3), fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Canvas(Modifier.width(14.dp).height(58.dp)) {
                    val radius = size.width * .28f
                    drawCircle(Color.White, radius, Offset(size.width / 2, radius), style = Stroke(2.dp.toPx()))
                    drawLine(Color(0xFF8C9BAB), Offset(size.width / 2, radius * 3), Offset(size.width / 2, size.height - radius * 3), strokeWidth = 1.dp.toPx())
                    drawCircle(Color.White, radius, Offset(size.width / 2, size.height - radius))
                }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(trip.origin, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                    Text(trip.destination, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Text("Veículo ${trip.plate}", color = Color(0xFFD2DBE3))
            val timeLabel = if (fromDisk) "Último tempo" else "Tempo"
            val timeValue = elapsed?.let { String.format(Locale.ROOT, "%02d:%02d:%02d", it / 3600, (it % 3600) / 60, it % 60) } ?: "—"
            val distanceValue = distance?.let { String.format(Locale.forLanguageTag("pt-BR"), "%.1f km", it) } ?: "—"
            val accuracyValue = accuracy?.let { String.format(Locale.forLanguageTag("pt-BR"), "%.0f m", it) } ?: "—"
            val largeText = LocalDensity.current.fontScale > 1.3f
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth < 300.dp || largeText) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HomeMetric(timeLabel, timeValue, Modifier.fillMaxWidth())
                    HomeMetric("GPS recebido", distanceValue, Modifier.fillMaxWidth())
                    HomeMetric("Precisão GPS", accuracyValue, Modifier.fillMaxWidth())
                } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HomeMetric(timeLabel, timeValue, Modifier.weight(1f))
                    HomeMetric("GPS recebido", distanceValue, Modifier.weight(1f))
                    HomeMetric("Precisão GPS", accuracyValue, Modifier.weight(1f))
                }
            }
            when {
                accuracy != null && accuracy > 37 -> Text("Precisão abaixo da meta. A posição pode variar.", color = Color(0xFFF0D3A2))
                !recent -> Text("Sem posição GPS recente.", color = Color(0xFFD2DBE3))
            }
            if (tracking == null) Text("Coleta pausada. Abra a viagem para conferir e retomar.", color = Color(0xFFD2DBE3))
            if (error.isNotBlank()) Text(error, color = Color(0xFFF0D3A2))
            val snapshotAt = summary?.optString("snapshot_at")?.let { runCatching { Instant.parse(it) }.getOrNull() }
            if (snapshotAt != null) {
                val at = DateTimeFormatter.ofPattern("dd/MM HH:mm").withZone(ZoneId.systemDefault()).format(snapshotAt)
                Text("${if (fromDisk) "Último resumo salvo" else "Resumo recebido"} · $at", color = Color(0xFFD2DBE3), fontSize = 12.sp)
            }
            Text("Distância estimada dos pontos recebidos pelo servidor; pode ser parcial.", color = Color(0xFFD2DBE3), fontSize = 12.sp)
            Button(enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), onClick = onContinue,
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = DriverNavy)) { Text("Continuar viagem") }
        }
    }
}

@Composable
private fun HomeMetric(label: String, value: String, modifier: Modifier) {
    Column(modifier.background(Color(0xFF233D57), RoundedCornerShape(12.dp)).padding(horizontal = 8.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(value, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(label, color = Color(0xFFD2DBE3), fontSize = 11.sp)
    }
}

@Composable
private fun HomeWhiteCard(content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 20.dp), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}
