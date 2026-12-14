package com.meloadryan.auditkm

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun DriverStartTripScreen(session: DriverSession, trip: MobileTrip,
    onBusy: (Boolean) -> Unit, onSaved: (MobileTrip) -> Unit) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    var kilometers by rememberSaveable(trip.id) { mutableStateOf("") }
    var vehicleId by rememberSaveable(trip.id) { mutableStateOf<Int?>(null) }
    var photoPath by rememberSaveable(trip.id) { mutableStateOf<String?>(null) }
    var photoVehicleId by rememberSaveable(trip.id) { mutableStateOf<Int?>(null) }
    var cameraPath by rememberSaveable(trip.id) { mutableStateOf<String?>(null) }
    var cameraVehicleId by rememberSaveable(trip.id) { mutableStateOf<Int?>(null) }
    var notifiedPermission by rememberSaveable(trip.id) { mutableStateOf(false) }
    var query by rememberSaveable(trip.id) { mutableStateOf("") }
    var visibleVehicles by rememberSaveable(query) { mutableIntStateOf(8) }
    var vehicles by remember(trip.id) { mutableStateOf<List<StartVehicleChoice>?>(null) }
    var vehicleError by remember(trip.id) { mutableStateOf("") }
    var vehicleRevision by remember { mutableIntStateOf(0) }
    var draftRevision by remember { mutableIntStateOf(0) }
    var draftLoaded by remember(trip.id) { mutableStateOf(false) }
    var draftError by remember(trip.id) { mutableStateOf("") }
    var savedFields by remember(trip.id) { mutableStateOf<Pair<String, Int?>?>(null) }
    var operationError by remember(trip.id) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var photoRevision by remember { mutableIntStateOf(0) }
    var bitmap by remember(trip.id) { mutableStateOf<Bitmap?>(null) }
    var validatedPhotoPath by remember(trip.id) { mutableStateOf<String?>(null) }
    var photoError by remember(trip.id) { mutableStateOf("") }

    LaunchedEffect(session.username, trip.id, draftRevision) {
        draftLoaded = false; draftError = ""
        val beforePhoto = photoRevision
        try {
            val draft = withContext(Dispatchers.IO) { OdometerDraftStore.load(context, session.username, trip.id, true) }
            kilometers = draft?.kilometers.orEmpty(); vehicleId = draft?.vehicleId
            if (photoRevision == beforePhoto) { photoPath = draft?.photo?.absolutePath; photoVehicleId = draft?.photoVehicleId }
            savedFields = draft?.let { it.kilometers to it.vehicleId }
            draftLoaded = true
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { draftError = "Não foi possível recuperar o rascunho. Os dados existentes foram preservados." }
    }

    LaunchedEffect(session.username, trip.id, draftLoaded) {
        if (!draftLoaded) return@LaunchedEffect
        snapshotFlow { kilometers to vehicleId }.collect { fields ->
            try {
                withContext(Dispatchers.IO) { OdometerDraftStore.update(context, session.username, trip.id, true, fields.first, fields.second) }
                if (kilometers == fields.first && vehicleId == fields.second) { savedFields = fields; draftError = "" }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { savedFields = null; draftError = "Não foi possível salvar o rascunho. Mantenha a tela aberta e tente novamente." }
        }
    }

    LaunchedEffect(session, trip.id, vehicleRevision) {
        vehicles = null; vehicleError = ""
        try { vehicles = withContext(Dispatchers.IO) { StartTripData.vehicles(session, trip.id) } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { vehicleError = failure.message ?: "Não foi possível carregar os veículos." }
    }

    LaunchedEffect(photoPath, photoRevision) {
        bitmap = null; validatedPhotoPath = null; photoError = ""
        val path = photoPath ?: return@LaunchedEffect
        try { bitmap = withContext(Dispatchers.IO) { StartTripData.preview(File(path)) }; validatedPhotoPath = path }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { photoError = failure.message ?: "Fotografe o hodômetro novamente." }
    }

    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        busy = false; onBusy(false)
        operationError = if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED)
            "Permissões conferidas. Toque em Iniciar viagem para confirmar." else "Autorize a localização precisa antes de iniciar a viagem."
    }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val path = cameraPath
        val expectedVehicle = cameraVehicleId
        cameraPath = null; cameraVehicleId = null
        val candidate = path?.let(::File)
        val cacheFolder = File(context.cacheDir, "odometer")
        val ownedFile = candidate != null && candidate.parentFile?.absolutePath == cacheFolder.absolutePath && candidate.name.startsWith("start-odometer-")
        if (success && ownedFile && candidate != null) {
            busy = true; onBusy(true); photoRevision += 1
            scope.launch {
                try {
                    val saved = withContext(Dispatchers.IO) {
                        val draft = requireNotNull(OdometerDraftStore.load(context, session.username, trip.id, true))
                        check(draft.vehicleId != null && draft.vehicleId == expectedVehicle) { "Confira o veículo e fotografe novamente." }
                        val stored = OdometerDraftStore.capture(context, session.username, trip.id, true, candidate, draft.kilometers, draft.vehicleId)
                        Triple(stored, draft.vehicleId, draft.kilometers)
                    }
                    photoRevision += 1
                    photoPath = saved.first.absolutePath; photoVehicleId = saved.second
                    savedFields = saved.third to saved.second
                    operationError = ""
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { operationError = failure.message ?: "Não foi possível salvar a foto. A anterior foi preservada." }
                finally { candidate.delete(); busy = false; onBusy(false) }
            }
        } else {
            if (ownedFile) candidate?.delete()
            busy = false; onBusy(false)
            operationError = if (photoPath == null) "A foto não foi registrada." else "Captura cancelada. A foto anterior foi mantida."
        }
    }

    val selectedVehicle = vehicles?.firstOrNull { it.id == vehicleId }
    val value = kilometers.toLongOrNull()
    val validKilometers = value != null && selectedVehicle != null && value >= selectedVehicle.currentKm
    val photoMatches = selectedVehicle != null && photoVehicleId == selectedVehicle.id && photoPath != null && validatedPhotoPath == photoPath
    val draftSaved = draftLoaded && savedFields == (kilometers to vehicleId) && draftError.isBlank()
    val completedSteps = listOf(selectedVehicle != null, photoMatches, validKilometers).count { it }

    Column(Modifier.fillMaxSize().imePadding()) {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = 12.dp, bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("$completedSteps de 3 etapas preenchidas", color = DriverMuted)
                    LinearProgressIndicator(progress = { completedSteps / 3f }, modifier = Modifier.fillMaxWidth(), color = DriverTeal, trackColor = Color(0xFFDDE3E8))
                }
            }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = DriverNavy, contentColor = Color.White), shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${trip.origin} → ${trip.destination}", fontWeight = FontWeight.SemiBold)
                        Text(selectedVehicle?.let { "Veículo ${it.plate}" } ?: "Escolha o veículo abaixo", color = Color(0xFFD2DBE3))
                    }
                }
            }
            item { StartStepCard(1, "Escolha o veículo", selectedVehicle != null) {
                if (vehicleId != null && vehicles != null && selectedVehicle == null) Text("O veículo do rascunho não está disponível. Escolha outro veículo.", color = MaterialTheme.colorScheme.error)
                when {
                    vehicleError.isNotBlank() -> {
                        Text(vehicleError, color = MaterialTheme.colorScheme.error)
                        OutlinedButton(enabled = !busy, onClick = { vehicleRevision += 1 }) { Text("Tentar novamente") }
                    }
                    vehicles == null -> { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("Carregando veículos disponíveis…") }
                    vehicles.orEmpty().isEmpty() -> Text("Nenhum veículo ativo e disponível. Atualize ou consulte a gestão.")
                    else -> {
                        if (vehicles.orEmpty().size > 4) OutlinedTextField(value = query, onValueChange = { query = it },
                            enabled = !busy, singleLine = true, label = { Text("Buscar por placa ou modelo") }, modifier = Modifier.fillMaxWidth())
                        val filtered = vehicles.orEmpty().filter { query.isBlank() || "${it.plate} ${it.description}".contains(query.trim(), ignoreCase = true) }
                        if (filtered.isEmpty()) Text("Nenhum veículo encontrado nessa busca.")
                        filtered.take(visibleVehicles).forEach { vehicle ->
                            val chosen = vehicle.id == vehicleId
                            Row(Modifier.fillMaxWidth().background(if (chosen) Color(0xFFEAF2EF) else Color(0xFFF5F6F8), RoundedCornerShape(12.dp))
                                .selectable(selected = chosen, enabled = !busy && draftLoaded, role = Role.RadioButton, onClick = {
                                    vehicleId = vehicle.id; operationError = ""
                                }).heightIn(min = 72.dp).padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                RadioButton(selected = chosen, onClick = null, enabled = !busy && draftLoaded)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(vehicle.plate, fontWeight = FontWeight.SemiBold, color = DriverNavy)
                                    Text(vehicle.description, color = DriverMuted)
                                    Text("Último hodômetro: ${StartTripData.kilometers(vehicle.currentKm)}", color = DriverMuted)
                                }
                            }
                        }
                        if (filtered.size > visibleVehicles) TextButton(enabled = !busy, onClick = { visibleVehicles += 8 }) { Text("Mostrar mais veículos") }
                    }
                }
            } }
            item { StartStepCard(2, "Foto do hodômetro", photoMatches) {
                val preview = bitmap
                if (preview != null) Image(preview.asImageBitmap(), "Foto salva do hodômetro", modifier = Modifier.fillMaxWidth().height(180.dp), contentScale = ContentScale.Fit)
                if (photoPath != null && !photoMatches && selectedVehicle != null && photoVehicleId != selectedVehicle.id)
                    Text("Esta foto não foi confirmada para o veículo selecionado. Refaça a foto.", color = MaterialTheme.colorScheme.error)
                if (photoError.isNotBlank()) Text(photoError, color = MaterialTheme.colorScheme.error)
                Text(if (photoMatches) "Foto salva no celular. Confira se os números estão legíveis." else "Selecione o veículo e fotografe o painel com os números legíveis.", color = DriverMuted)
                OutlinedButton(enabled = !busy && draftSaved && selectedVehicle != null, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp), onClick = {
                    keyboard?.hide(); operationError = ""
                    try {
                        val directory = File(context.cacheDir, "odometer")
                        check(directory.isDirectory || directory.mkdirs())
                        val file = File.createTempFile("start-odometer-", ".jpg", directory)
                        cameraPath = file.absolutePath; cameraVehicleId = selectedVehicle?.id
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.odometer", file)
                        busy = true; onBusy(true); camera.launch(uri)
                    } catch (_: Exception) {
                        cameraPath?.let(::File)?.delete(); cameraPath = null; cameraVehicleId = null
                        busy = false; onBusy(false); operationError = "Não foi possível abrir a câmera."
                    }
                }) { Text(if (photoPath == null) "Fotografar hodômetro" else "Refazer foto") }
            } }
            item { StartStepCard(3, "Quilometragem atual", validKilometers) {
                val invalid = kilometers.isNotBlank() && (value == null || selectedVehicle != null && value < selectedVehicle.currentKm)
                OutlinedTextField(value = kilometers, onValueChange = { kilometers = it.filter { char -> char in '0'..'9' }.take(20); operationError = "" },
                    label = { Text("Valor informado no painel") }, suffix = { Text("km") }, enabled = !busy && draftLoaded,
                    isError = invalid, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { keyboard?.hide() }))
                selectedVehicle?.let { Text("Não pode ser menor que ${StartTripData.kilometers(it.currentKm)}.", color = DriverMuted) }
                if (invalid) Text(if (value == null) "Informe uma quilometragem inteira válida." else "Confira o último hodômetro do veículo.", color = MaterialTheme.colorScheme.error)
            } }
            if (operationError.isNotBlank()) item { Text(operationError, color = MaterialTheme.colorScheme.error) }
            if (draftError.isNotBlank()) item {
                Text(draftError, color = MaterialTheme.colorScheme.error)
                OutlinedButton(enabled = !busy, onClick = { draftRevision += 1 }) { Text("Recuperar rascunho salvo") }
            }
            if (operationError.contains("localização precisa")) item {
                TextButton(onClick = { runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) } }) { Text("Abrir permissões do aplicativo") }
            }
        }
        Column(Modifier.fillMaxWidth().background(DriverBackground).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(when { draftError.isNotBlank() -> "Rascunho ainda não confirmado no celular"; !draftLoaded -> "Recuperando rascunho…";
                draftSaved -> "Rascunho salvo no celular"; else -> "Salvando rascunho…" }, color = if (draftSaved) DriverTeal else DriverMuted)
            Button(enabled = !busy && draftSaved && completedSteps == 3,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp), onClick = {
                    keyboard?.hide(); operationError = ""
                    val required = mutableListOf<String>()
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                        required += Manifest.permission.ACCESS_COARSE_LOCATION; required += Manifest.permission.ACCESS_FINE_LOCATION
                    }
                    if (Build.VERSION.SDK_INT >= 33 && !notifiedPermission && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        notifiedPermission = true; required += Manifest.permission.POST_NOTIFICATIONS
                    }
                    if (required.isNotEmpty()) { busy = true; onBusy(true); permissions.launch(required.toTypedArray()); return@Button }
                    val chosen = selectedVehicle ?: return@Button
                    val km = value ?: return@Button
                    val photo = photoPath?.let(::File) ?: return@Button
                    busy = true; onBusy(true)
                    scope.launch {
                        try {
                            val confirmed = withContext(Dispatchers.IO) { StartTripData.confirm(context, session, trip.id, chosen, km, photo) }
                            draftLoaded = false
                            withContext(Dispatchers.IO) { runCatching { OdometerDraftStore.clear(context, session.username, trip.id, true) } }
                            try {
                                TripLocationService.pendingSession = session
                                ContextCompat.startForegroundService(context, Intent(context, TripLocationService::class.java).putExtra(TripLocationService.EXTRA_TRIP_ID, trip.id))
                            } catch (_: Exception) {
                                TripLocationService.pendingSession = null
                                TripLocationService.state.value = TrackingState(error = "Viagem iniciada. Confira a localização e retome a coleta GPS na aba Viagem.")
                            }
                            onSaved(confirmed)
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (failure: Exception) { operationError = failure.message ?: "O início não foi confirmado. O rascunho foi preservado."; vehicleRevision += 1 }
                        finally { busy = false; onBusy(false) }
                    }
                }) { Text(if (busy) "Aguarde…" else "Iniciar viagem") }
            Text("Veículo, foto e quilometragem são obrigatórios. O início precisa de confirmação do servidor.", color = DriverMuted)
        }
    }
}

@Composable
private fun StartStepCard(number: Int, title: String, completed: Boolean, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, Color(0xFFE1E5E9)),
        colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(shape = RoundedCornerShape(50), color = if (completed) Color(0xFFDCEFE9) else Color(0xFFE8ECF0)) {
                    Text(number.toString(), Modifier.padding(horizontal = 12.dp, vertical = 8.dp), fontWeight = FontWeight.SemiBold, color = if (completed) DriverTeal else DriverNavy)
                }
                Text(title, fontWeight = FontWeight.SemiBold, color = DriverNavy)
            }
            content()
        }
    }
}
