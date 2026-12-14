package com.meloadryan.auditkm

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun DriverFinishReceiptScreen(session: DriverSession, trip: MobileTrip, onBusy: (Boolean) -> Unit,
    onTripChanged: (MobileTrip) -> Unit, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current.applicationContext
    val lifecycle = (LocalContext.current as? ComponentActivity)?.lifecycle
    val scope = rememberCoroutineScope()
    val changed by rememberUpdatedState(onTripChanged)
    var local by remember(session.username, trip.id) { mutableStateOf<FinishReceiptDetails?>(null) }
    var pending by remember(trip.id) { mutableStateOf<Int?>(null) }
    var lastSend by remember(trip.id) { mutableStateOf<Instant?>(null) }
    var loaded by remember(trip.id) { mutableStateOf(false) }
    var readError by remember(trip.id) { mutableStateOf("") }
    var sendError by remember(trip.id) { mutableStateOf("") }
    var notice by remember(trip.id) { mutableStateOf("") }
    var sending by remember(trip.id) { mutableStateOf(false) }
    var serverTrip by remember(trip.id) { mutableStateOf<MobileTrip?>(null) }
    var serverEnd by remember(trip.id) { mutableStateOf<String?>(null) }
    var serverError by remember(trip.id) { mutableStateOf("") }

    suspend fun readLocal() {
        try {
            val snapshot = withContext(Dispatchers.IO) {
                TripFinishQueue.details(context, session.username, trip.id) to TripPointQueue.status(context, trip.id)
            }
            local = snapshot.first; pending = snapshot.second.pendingCount; lastSend = snapshot.second.lastConfirmedAt
            loaded = true; readError = ""
            snapshot.first?.takeIf { it.confirmedAt != null }?.trip?.let { confirmed ->
                if (trip.status != confirmed.status || trip.endKm != confirmed.endKm) changed(confirmed)
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {
            readError = "Não foi possível conferir os dados locais. As informações anteriores podem estar desatualizadas."
        }
    }
    suspend fun readServer() {
        try {
            val value = withContext(Dispatchers.IO) { session.authenticatedRequest("/api/trips/${trip.id}/") }
            check(value.getInt("id") == trip.id)
            val fresh = value.toMobileTrip()
            serverTrip = fresh
            serverEnd = value.optString("ended_at").takeIf { it.isNotBlank() && it != "null" }
            serverError = ""
            if (fresh.status == "COMPLETED") changed(fresh)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { serverTrip = null; serverError = "Não foi possível atualizar a situação no servidor." }
    }
    LaunchedEffect(session.username, trip.id, lifecycle) {
        suspend fun observe() {
            readLocal()
            readServer()
            while (true) { delay(5_000L); readLocal() }
        }
        if (lifecycle != null) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { observe() } else observe()
    }

    val receipt = local
    val confirmed = receipt?.confirmedAt != null || serverTrip?.status == "COMPLETED"
    val displayed = receipt?.trip ?: serverTrip ?: trip
    val km = receipt?.kilometers ?: displayed.endKm
    val distance = displayed.startKm?.let { start -> km?.takeIf { it >= start }?.minus(start) }
    val needsFinish = receipt != null && receipt.confirmedAt == null
    val canSend = !session.closed && !sending && readError.isBlank() && loaded && (needsFinish || (pending ?: 0) > 0)

    Column(modifier.fillMaxWidth()) {
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
            item {
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = DriverNavy, contentColor = Color.White)) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(when { confirmed -> "Viagem finalizada"; receipt != null -> "Finalização salva no celular"; !loaded -> "Conferindo finalização…"; else -> "Resumo da viagem" }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text("${trip.origin} → ${trip.destination}")
                        Text("Veículo ${trip.plate}")
                        distance?.let { Text("Percorrido: ${StartTripData.kilometers(it)}", fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
            item { ReceiptCard {
                Text("Comprovante", fontWeight = FontWeight.SemiBold, color = DriverNavy)
                ReceiptLine("Foto final", when {
                    receipt?.confirmedAt != null -> "Enviada com a finalização confirmada"
                    receipt?.localPhotoAvailable == true -> "Cópia disponível neste celular"
                    receipt != null -> "Cópia local não encontrada. Preserve os dados e revise antes de reenviar."
                    else -> "Sem evidência local neste aparelho"
                })
                ReceiptLine("Quilometragem final", km?.let(StartTripData::kilometers) ?: "Não disponível")
                displayed.startKm?.let { ReceiptLine("Quilometragem inicial", StartTripData.kilometers(it)) }
                ReceiptLine("Horário registrado pelo aparelho", receipt?.capturedAt?.let(::receiptTime) ?: "Não disponível neste aparelho")
                ReceiptLine("Confirmação do servidor", when {
                    receipt?.confirmedAt != null -> "Recebida pelo aplicativo em ${receiptTime(receipt.confirmedAt)}"
                    serverTrip?.status == "COMPLETED" -> "Viagem concluída na última consulta ao servidor"
                    receipt != null -> "Aguardando confirmação"
                    else -> "Sem confirmação disponível"
                })
                serverEnd?.let { value -> runCatching { Instant.parse(value) }.getOrNull()?.let { ReceiptLine("Fim registrado no servidor", receiptTime(it)) } }
                Text("O horário do aparelho e o recebimento da confirmação são registros diferentes.", color = DriverMuted)
            } }
            item { ReceiptCard {
                Text("Envio dos registros", fontWeight = FontWeight.SemiBold, color = DriverNavy)
                if (sending) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(when {
                    readError.isNotBlank() -> "Situação local sem atualização"
                    pending == null -> "Conferindo a fila GPS…"
                    pending == 0 && confirmed -> "Finalização confirmada e nenhum ponto pendente na última consulta deste aparelho."
                    pending == 0 -> "Nenhum ponto GPS pendente na última consulta. A finalização é acompanhada separadamente."
                    else -> "$pending pontos GPS aguardando envio neste aparelho."
                }, color = DriverMuted)
                lastSend?.let { Text("Último envio GPS confirmado: ${receiptTime(it)}", color = DriverMuted) }
                if (needsFinish) Text("A viagem foi encerrada neste aparelho. A confirmação do servidor continua pendente.", color = DriverMuted)
                Text("Com conexão e sessão válida, o mecanismo de sincronização existente pode continuar tentando enviar. Você também pode usar Enviar agora.", color = DriverMuted)
                Text("Esta tela não confirma que o relatório de auditoria já está pronto.", color = DriverMuted)
            } }
            if (loaded && receipt == null) item { ReceiptCard {
                Text("Sem comprovante local", fontWeight = FontWeight.SemiBold, color = DriverNavy)
                Text("Esta viagem pode ter sido finalizada em outro aparelho ou antes desta atualização. Não foram criados horários ou evidências para preencher os campos ausentes.", color = DriverMuted)
            } }
            if (readError.isNotBlank()) item { Text(readError, color = MaterialTheme.colorScheme.error) }
            if (serverError.isNotBlank()) item { Text(serverError, color = DriverMuted) }
            if (receipt?.lastError?.isNotBlank() == true && needsFinish) item { Text("Última tentativa: ${receipt.lastError}", color = DriverMuted) }
            if (sendError.isNotBlank()) item { Text(sendError, color = MaterialTheme.colorScheme.error) }
            if (notice.isNotBlank()) item { Text(notice, color = DriverMuted) }
            item { TextButton(enabled = !sending, onClick = {
                scope.launch { readLocal(); readServer() }
            }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Atualizar situação") } }
        }
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (needsFinish || (pending ?: 0) > 0) Button(enabled = canSend, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                colors = ButtonDefaults.buttonColors(containerColor = DriverNavy), onClick = {
                    sending = true; onBusy(true); sendError = ""; notice = ""
                    scope.launch {
                        try {
                            val result = withContext(Dispatchers.IO) {
                                check(!session.closed) { "Entre novamente para enviar os registros." }
                                var pointFailure: String? = null
                                try { session.syncTripPoints(context, trip.id, maxBatches = 5) }
                                catch (failure: Exception) { pointFailure = failure.message ?: "O envio dos pontos não foi confirmado." }
                                val current = TripFinishQueue.details(context, session.username, trip.id)
                                val updated = if (current != null && current.confirmedAt == null) TripFinishQueue.sendOne(context, session, trip.id) else current?.trip
                                updated to pointFailure
                            }
                            result.first?.takeIf { it.status == "COMPLETED" }?.let { changed(it) }
                            notice = result.second?.let { "$it Os pontos sem confirmação continuam no celular." }
                                ?: "Tentativa de envio concluída. Confira a situação atualizada acima."
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (failure: Exception) { sendError = (failure.message ?: "Envio não confirmado.") + " Os registros sem confirmação foram preservados." }
                        finally {
                            try { readLocal() }
                            finally { sending = false; onBusy(false) }
                        }
                        readServer()
                    }
                }) { Text(if (sending) "Enviando…" else "Enviar agora") }
            OutlinedButton(enabled = !sending, onClick = onBack, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Voltar às minhas viagens") }
        }
    }
}

@Composable
private fun ReceiptCard(content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
    }
}

@Composable
private fun ReceiptLine(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = DriverMuted)
        Text(value, color = DriverNavy)
    }
}

private fun receiptTime(value: Instant): String = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss")
    .withZone(ZoneId.systemDefault()).format(value)
