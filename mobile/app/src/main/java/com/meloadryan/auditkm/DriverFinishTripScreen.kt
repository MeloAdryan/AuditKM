package com.meloadryan.auditkm

import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun DriverFinishTripScreen(session: DriverSession, trip: MobileTrip,
    onBusy: (Boolean) -> Unit, onSaved: (MobileTrip) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    var kilometers by rememberSaveable(trip.id) { mutableStateOf("") }
    var photoPath by rememberSaveable(trip.id) { mutableStateOf<String?>(null) }
    var cameraPath by rememberSaveable(trip.id) { mutableStateOf<String?>(null) }
    var busy by remember(trip.id) { mutableStateOf(false) }
    var loaded by remember(trip.id) { mutableStateOf(false) }
    var savedFields by remember(trip.id) { mutableStateOf<String?>(null) }
    var draftError by remember(trip.id) { mutableStateOf("") }
    var error by remember(trip.id) { mutableStateOf("") }
    var revision by remember(trip.id) { mutableIntStateOf(0) }
    var photoRevision by remember(trip.id) { mutableIntStateOf(0) }
    var bitmap by remember(trip.id) { mutableStateOf<Bitmap?>(null) }
    var validatedPath by remember(trip.id) { mutableStateOf<String?>(null) }
    var photoError by remember(trip.id) { mutableStateOf("") }
    var pending by remember(trip.id) { mutableStateOf<Int?>(null) }
    var queueError by remember(trip.id) { mutableStateOf(false) }
    var summary by remember(trip.id) { mutableStateOf<org.json.JSONObject?>(null) }
    var summaryCached by remember(trip.id) { mutableStateOf(true) }
    val tracking = TripLocationService.state.value

    LaunchedEffect(session.username, trip.id, revision) {
        loaded = false; draftError = ""
        val before = photoRevision
        try {
            val draft = withContext(Dispatchers.IO) { OdometerDraftStore.load(context, session.username, trip.id, false) }
            kilometers = draft?.kilometers.orEmpty()
            if (before == photoRevision) photoPath = draft?.photo?.absolutePath
            savedFields = draft?.kilometers
            loaded = true
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { draftError = "Não foi possível recuperar o rascunho. Os dados existentes foram preservados." }
    }
    LaunchedEffect(session.username, trip.id, loaded) {
        if (!loaded) return@LaunchedEffect
        snapshotFlow { kilometers }.collect { value ->
            try {
                withContext(Dispatchers.IO) { OdometerDraftStore.update(context, session.username, trip.id, false, value, null) }
                if (kilometers == value) { savedFields = value; draftError = "" }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { savedFields = null; draftError = "Não foi possível salvar o rascunho. Tente novamente antes de finalizar." }
        }
    }
    LaunchedEffect(photoPath, photoRevision) {
        bitmap = null; validatedPath = null; photoError = ""
        val path = photoPath ?: return@LaunchedEffect
        try { bitmap = withContext(Dispatchers.IO) { StartTripData.preview(File(path)) }; validatedPath = path }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { photoError = "A foto não pôde ser aberta. Fotografe novamente." }
    }
    LaunchedEffect(session.username, trip.id) {
        summary = withContext(Dispatchers.IO) { runCatching { DriverHomeData.loadSummary(context, session.username, trip.id) }.getOrNull() }
        try {
            val fresh = withContext(Dispatchers.IO) { session.authenticatedRequest("/api/trips/${trip.id}/live-summary/") }
            check(fresh.getInt("trip_id") == trip.id)
            summary = fresh; summaryCached = false
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { }
    }
    LaunchedEffect(trip.id) {
        while (true) {
            try { pending = withContext(Dispatchers.IO) { TripPointQueue.status(context, trip.id).pendingCount }; queueError = false }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { queueError = true }
            delay(5_000L)
        }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val candidate = cameraPath?.let(::File)
        cameraPath = null
        val owned = candidate != null && candidate.parentFile?.absolutePath == File(context.cacheDir, "odometer").absolutePath && candidate.name.startsWith("finish-odometer-")
        if (success && owned && candidate != null) {
            busy = true; onBusy(true); photoRevision += 1
            scope.launch {
                try {
                    val stored = withContext(Dispatchers.IO) {
                        val draft = requireNotNull(OdometerDraftStore.load(context, session.username, trip.id, false))
                        OdometerDraftStore.capture(context, session.username, trip.id, false, candidate, draft.kilometers, null)
                    }
                    photoRevision += 1; photoPath = stored.absolutePath; error = ""
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { error = failure.message ?: "Não foi possível guardar a foto. A anterior foi preservada." }
                finally { candidate.delete(); busy = false; onBusy(false) }
            }
        } else {
            if (owned) candidate?.delete()
            busy = false; onBusy(false)
            error = if (photoPath != null) "Captura cancelada. A foto anterior foi mantida." else "A foto não foi registrada."
        }
    }
    val km = kilometers.toLongOrNull()
    val initial = trip.startKm
    val validKm = km != null && initial != null && km >= initial && km >= 0
    val photoReady = photoPath != null && validatedPath == photoPath
    val draftSaved = loaded && savedFields == kilometers && draftError.isBlank()
    val otherCollection = tracking.tripId != null && tracking.tripId != trip.id
    val invalid = kilometers.isNotBlank() && !validKm

    Column(modifier.fillMaxSize().imePadding()) {
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(top = 12.dp, bottom = 18.dp)) {
            item {
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = DriverNavy, contentColor = Color.White)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("${trip.origin} → ${trip.destination}", fontWeight = FontWeight.SemiBold)
                        Text("Veículo ${trip.plate}")
                        Text("Hodômetro inicial: ${initial?.let(StartTripData::kilometers) ?: "não informado"}")
                        summary?.optString("started_at")?.takeIf { it.isNotBlank() && it != "null" }?.let { Text("Início: ${finishTripTime(it)}") }
                        if (summaryCached && summary != null) Text("Horário recuperado do último resumo salvo.")
                    }
                }
            }
            item { FinishFormCard {
                Text("1 · Foto final do hodômetro", fontWeight = FontWeight.SemiBold, color = DriverNavy)
                val preview = bitmap
                if (preview != null) Image(preview.asImageBitmap(), "Foto final salva do hodômetro", Modifier.fillMaxWidth().height(180.dp), contentScale = ContentScale.Fit)
                Text(if (photoReady) "Foto salva no celular. Confira os números antes de finalizar." else "Fotografe o painel com a quilometragem atual legível.", color = DriverMuted)
                if (photoError.isNotBlank()) Text(photoError, color = MaterialTheme.colorScheme.error)
                OutlinedButton(enabled = !busy && draftSaved, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp), onClick = {
                    keyboard?.hide(); error = ""
                    try {
                        val directory = File(context.cacheDir, "odometer")
                        check(directory.isDirectory || directory.mkdirs())
                        val file = File.createTempFile("finish-odometer-", ".jpg", directory)
                        cameraPath = file.absolutePath
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.odometer", file)
                        busy = true; onBusy(true); camera.launch(uri)
                    } catch (_: Exception) {
                        cameraPath?.let(::File)?.delete(); cameraPath = null; busy = false; onBusy(false)
                        error = "Não foi possível abrir a câmera."
                    }
                }) { Text(if (photoPath == null) "Fotografar hodômetro" else "Refazer foto") }
            } }
            item { FinishFormCard {
                Text("2 · Quilometragem final", fontWeight = FontWeight.SemiBold, color = DriverNavy)
                OutlinedTextField(value = kilometers, onValueChange = { kilometers = it.filter { c -> c in '0'..'9' }.take(20); error = "" },
                    label = { Text("Valor informado no painel") }, suffix = { Text("km") }, singleLine = true, enabled = !busy && loaded,
                    isError = invalid, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { keyboard?.hide() }))
                if (validKm && km != null && initial != null) Text("Percorrido: ${StartTripData.kilometers(km - initial)}", fontWeight = FontWeight.SemiBold, color = DriverNavy)
                if (initial != null) Text("Não pode ser menor que ${StartTripData.kilometers(initial)}.", color = DriverMuted)
                else Text("Quilometragem inicial ausente. Atualize a viagem antes de finalizar.", color = MaterialTheme.colorScheme.error)
                if (invalid) Text("Confira a quilometragem final. Informe um número inteiro igual ou maior que o inicial.", color = MaterialTheme.colorScheme.error)
            } }
            item { FinishFormCard {
                Text("Envio dos registros", fontWeight = FontWeight.SemiBold, color = DriverNavy)
                Text(when {
                    queueError -> "Não foi possível conferir a fila. Os registros existentes foram preservados."
                    pending == null -> "Conferindo os pontos salvos…"
                    pending == 0 -> "Nenhum ponto pendente na última consulta. Novos pontos podem ser capturados até a finalização."
                    else -> "$pending pontos aguardam envio. Eles permanecem salvos no celular."
                }, color = DriverMuted)
                Text("Sem conexão, a finalização será salva neste aparelho. A confirmação do servidor ficará pendente até o envio ser aceito.", color = DriverMuted)
            } }
            if (otherCollection) item { Text("Existe coleta em outra viagem. Confira a aba Viagem antes de finalizar.", color = MaterialTheme.colorScheme.error) }
            if (error.isNotBlank()) item { Text(error, color = MaterialTheme.colorScheme.error) }
            if (draftError.isNotBlank()) item {
                Text(draftError, color = MaterialTheme.colorScheme.error)
                OutlinedButton(enabled = !busy, onClick = { revision += 1 }) { Text("Recuperar rascunho salvo") }
            }
        }
        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(when { draftError.isNotBlank() -> "Rascunho ainda não confirmado no celular"; !loaded -> "Recuperando rascunho…"; draftSaved -> "Rascunho salvo no celular"; else -> "Salvando rascunho…" }, color = DriverMuted)
            Button(enabled = !busy && !otherCollection && validKm && photoReady && draftSaved,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp), colors = ButtonDefaults.buttonColors(containerColor = DriverNavy), onClick = {
                    val finalKm = km ?: return@Button
                    val file = photoPath?.let(::File) ?: return@Button
                    keyboard?.hide(); busy = true; onBusy(true); error = ""
                    scope.launch {
                        try {
                            check(!session.closed) { "Entre novamente antes de finalizar a viagem." }
                            check(TripLocationService.state.value.tripId == null || TripLocationService.state.value.tripId == trip.id) { "Existe coleta ativa em outra viagem." }
                            if (TripLocationService.state.value.tripId == trip.id) {
                                context.stopService(Intent(context, TripLocationService::class.java))
                                val stopped = withTimeoutOrNull(10_000L) {
                                    while (TripLocationService.state.value.tripId == trip.id) delay(50L)
                                    true
                                } ?: false
                                check(stopped) { "A coleta ainda não encerrou. Aguarde e tente finalizar novamente." }
                            }
                            val result = withContext(NonCancellable + Dispatchers.IO) {
                                synchronized(session) { TripFinishQueue.submit(context.applicationContext, session, trip, finalKm, file) }
                            }
                            loaded = false
                            onSaved(result)
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (failure: Exception) { error = (failure.message ?: "Não foi possível concluir a finalização.") + " Confira se a coleta precisa ser retomada. O rascunho foi preservado quando ainda não havia finalização salva." }
                        finally { busy = false; onBusy(false) }
                    }
                }) { Text(if (busy) "Salvando e verificando envio…" else "Finalizar viagem") }
            Text("Depois de finalizar, não será possível continuar esta viagem.", color = DriverMuted)
        }
    }
}

@Composable
private fun FinishFormCard(content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

private fun finishTripTime(value: String): String = runCatching {
    DateTimeFormatter.ofPattern("dd/MM HH:mm:ss").withZone(ZoneId.systemDefault()).format(Instant.parse(value))
}.getOrDefault("não disponível")
