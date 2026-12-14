package com.meloadryan.auditkm

import android.os.Bundle
import android.content.Context
import org.json.JSONArray
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import java.io.File
import java.io.OutputStream
import java.util.UUID
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meloadryan.auditkm.ui.theme.AuditKmTheme

private val Navy = Color(0xFF102C4C)
private val Teal = Color(0xFF23CDBD)
private val DarkTeal = Color(0xFF00867F)
private val PageBackground = Color(0xFFF1F4F8)
private val FieldBackground = Color(0xFFF7F9FC)
private val BorderColor = Color(0xFFCCD7E6)
private val MainText = Color(0xFF141D30)
private val SecondaryText = Color(0xFF53647C)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(
                0xFF102C4C.toInt()
            ),
            navigationBarStyle = SystemBarStyle.light(
                0xFFF1F4F8.toInt(),
                0xFF102C4C.toInt()
            )
        )

        setContent {
            AuditKmTheme {
                AuditKmMobile()
            }
        }
    }
}

@Composable
private fun AuditKmMobile() {
    var session by remember { mutableStateOf<DriverSession?>(null) }
    var showPermissionScreen by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val sessionStore = remember(context) { DriverSessionStore(context.applicationContext) }

    LaunchedEffect(sessionStore) {
        try {
            session = withContext(Dispatchers.IO) { sessionStore.restore() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            withContext(Dispatchers.IO) { sessionStore.clear() }
            error = "A sessão salva não pôde ser recuperada. Entre novamente."
        } finally {
            loading = false
        }
    }

    val activeSession = session
    if (activeSession == null) {
        LoginScreen(
            loading = loading,
            error = error,
            onLogin = { username, password, rememberMe ->
                if (!loading) {
                    loading = true
                    error = ""
                    scope.launch {
                        try {
                            ApiEndpoint.validateConfiguration()
                            val loggedIn = withContext(Dispatchers.IO) {
                                verifyDriverLogin(username, password).also {
                                    if (rememberMe) {
                                        sessionStore.save(it)
                                        it.sessionStore = sessionStore
                                    } else {
                                        sessionStore.clear()
                                    }
                                }
                            }
                            showPermissionScreen = ContextCompat.checkSelfPermission(
                                context, Manifest.permission.ACCESS_FINE_LOCATION
                            ) != PackageManager.PERMISSION_GRANTED
                            session = loggedIn
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            error = failure.message ?: "Não foi possível entrar."
                        } finally {
                            loading = false
                        }
                    }
                }
            }
        )
    } else if (activeSession.role in setOf("ADMIN", "MANAGER")) {
        AdminAuditScreen(activeSession) { notice ->
            error = notice
            session = null
        }
    } else if (showPermissionScreen) {
        DriverPermissionScreen(onContinue = { showPermissionScreen = false })
    } else {
        DriverTripsScreen(activeSession) { notice ->
            error = notice
            session = null
        }
    }
}


@Composable
private fun DriverPermissionScreen(onContinue: () -> Unit) {
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { onContinue() }

    Column(
        modifier = Modifier.fillMaxSize()
            .background(PageBackground)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Localização durante a viagem", fontSize = 27.sp, color = Navy, fontWeight = FontWeight.Bold)
        Text("O AuditKM usa a localização para registrar o percurso durante a coleta de uma viagem ativa.")
        Text("A coleta pode continuar com a tela bloqueada. A gestão da frota usa os registros para conferir o percurso e a quilometragem.")
        Button(
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Navy),
            onClick = {
                launcher.launch(arrayOf(
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.ACCESS_FINE_LOCATION
                ))
            }
        ) { Text("Permitir localização") }
        TextButton(
            onClick = onContinue,
            colors = ButtonDefaults.textButtonColors(contentColor = Navy)
        ) { Text("Agora não") }
    }
}

internal class DriverSession(
    val username: String,
    val role: String = "DRIVER",
    var accessToken: String,
    var refreshToken: String,
    var sessionStore: DriverSessionStore? = null
) {
    @Volatile var closed = false
    init { DriverSessionRegistry.current = this }
}

internal class ApiFailure(val status: Int, message: String) : IllegalStateException(message)

internal data class MobileTrip(
    val id: Int,
    val origin: String,
    val destination: String,
    val plate: String,
    val status: String,
    val notes: String,
    val startKm: Long?,
    val endKm: Long?
)

private data class MobileTripPage(
    val trips: List<MobileTrip>,
    val hasNext: Boolean
)

internal fun DriverSession.authenticatedRequest(
    path: String,
    method: String? = null,
    body: (() -> JSONObject)? = null
): JSONObject = synchronized(this) {
    check(!closed) { "Sessão encerrada. Entre novamente para enviar os pontos salvos." }
    // O mesmo corpo sera reenviado apos a renovacao, mantendo os point_id.
    val payload = body?.invoke()
    try {
        return@synchronized requestJson(path, credentials = payload, accessToken = accessToken, httpMethod = method)
    } catch (failure: ApiFailure) {
        if (failure.status != 401) throw failure
    }
    renewTokens()
    requestJson(path, credentials = payload, accessToken = accessToken, httpMethod = method)
}

private fun DriverSession.renewTokens() {
    val renewed = requestJson(
        "/api/auth/refresh/",
        credentials = JSONObject().put("refresh", refreshToken)
    )
    val newAccess = renewed.getString("access")
    // Alguns servidores renovam apenas o access, sem rotacionar o refresh.
    val newRefresh = renewed.optString("refresh").ifBlank { refreshToken }
    accessToken = newAccess
    refreshToken = newRefresh
    sessionStore?.save(this)
}

private fun DriverSession.loadTrips(context: Context, page: Int): MobileTripPage {
    val response = authenticatedRequest("/api/trips/?page=$page")
    val rows = response.getJSONArray("results")
    val trips = List(rows.length()) { index -> rows.getJSONObject(index).toMobileTrip() }
    runCatching { TripRecoveryStore.saveTrips(context, username, trips) }
    return MobileTripPage(trips, !response.isNull("next"))
}

internal fun JSONObject.toMobileTrip() = MobileTrip(
    id = getInt("id"),
    origin = getString("origin"),
    destination = getString("destination"),
    plate = getString("vehicle_plate"),
    status = getString("status"),
    notes = optString("notes"),
    startKm = if (isNull("start_km")) null else getLong("start_km"),
    endKm = if (isNull("end_km")) null else getLong("end_km")
)

private data class StartVehicle(val id: Int, val label: String, val currentKm: Long)

private fun DriverSession.loadStartVehicles(tripId: Int): List<StartVehicle> {
    val rows = authenticatedRequest("/api/trips/$tripId/start-vehicles/").getJSONArray("results")
    return List(rows.length()) { index ->
        val row = rows.getJSONObject(index)
        StartVehicle(
            id = row.getInt("id"),
            label = "${row.getString("plate")} · ${row.getString("brand")} ${row.getString("model")}",
            currentKm = row.getLong("current_km")
        )
    }
}

private fun MobileTrip.statusLabel(): String = when (status) {
    "PLANNED" -> "Planejada"
    "IN_PROGRESS" -> "Em andamento"
    "COMPLETED" -> "Finalizada"
    "FINISH_PENDING" -> "Finalização pendente de envio"
    "CANCELLED" -> "Cancelada"
    else -> "Estado indisponível"
}

@Composable
private fun OdometerAction(
    session: DriverSession,
    trip: MobileTrip,
    onBusy: (Boolean) -> Unit,
    onSaved: (MobileTrip) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val starting = trip.status == "PLANNED"
    val action = if (starting) "Iniciar viagem" else "Finalizar viagem"
    var kilometers by rememberSaveable(trip.id) { mutableStateOf("") }
    var photoPath by rememberSaveable(trip.id) { mutableStateOf<String?>(null) }
    var captured by rememberSaveable(trip.id) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var vehicleId by rememberSaveable(trip.id) { mutableStateOf<Int?>(null) }
    var vehicleList by remember { mutableStateOf<List<StartVehicle>?>(null) }
    var vehicleError by remember { mutableStateOf("") }
    var vehiclesExpanded by remember { mutableStateOf(false) }
    var vehicleRevision by remember { mutableIntStateOf(0) }
    var draftLoaded by remember(trip.id, starting) { mutableStateOf(false) }
    var draftNotice by remember(trip.id, starting) { mutableStateOf("Recuperando rascunho…") }
    var recoveredPhoto by remember(trip.id, starting) { mutableStateOf(false) }
    var cameraPath by rememberSaveable(trip.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(trip.id, starting) {
        try {
            val draft = withContext(Dispatchers.IO) { OdometerDraftStore.load(context, session.username, trip.id, starting) }
            if (draft != null) { kilometers = draft.kilometers; vehicleId = draft.vehicleId }
            photoPath = draft?.photo?.absolutePath
            captured = draft?.photo != null
            recoveredPhoto = captured
            draftLoaded = true
            draftNotice = if (draft == null) "Preencha os dados para salvar o rascunho." else "Rascunho recuperado do celular. Confira foto e quilometragem."
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { draftNotice = "Nao foi possivel recuperar o rascunho. Os dados existentes foram preservados." }
    }
    LaunchedEffect(trip.id, starting, draftLoaded) {
        if (!draftLoaded) return@LaunchedEffect
        snapshotFlow { kilometers to vehicleId }.collect { (km, vehicle) ->
            try {
                withContext(Dispatchers.IO) { OdometerDraftStore.update(context, session.username, trip.id, starting, km, vehicle) }
                if (kilometers == km && vehicleId == vehicle) draftNotice = "Rascunho salvo no celular. Ainda nao e confirmacao de viagem."
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { draftNotice = "Nao foi possivel salvar o rascunho. Mantenha a tela aberta e tente novamente." }
        }
    }


    LaunchedEffect(trip.id, starting, vehicleRevision) {
        if (starting) {
            vehicleError = ""
            vehicleList = null
            try {
                vehicleList = withContext(Dispatchers.IO) {
                    synchronized(session) { session.loadStartVehicles(trip.id) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                vehicleError = failure.message ?: "Não foi possível carregar os veículos."
            }
        }
    }
    val selectedVehicle = vehicleList?.find { it.id == vehicleId }
    val startPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        error = "Confira as permissões e toque em Iniciar viagem novamente."
    }

    val camera = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val candidate = cameraPath?.let(::File)
        cameraPath = null
        if (success && candidate != null && candidate.isFile && candidate.length() > 0) {
            saving = true; onBusy(true)
            scope.launch {
                try {
                    val stored = withContext(Dispatchers.IO) {
                        OdometerDraftStore.capture(context, session.username, trip.id, starting, candidate, kilometers, vehicleId)
                    }
                    photoPath = stored.absolutePath; captured = true; recoveredPhoto = false
                    draftNotice = "Foto e rascunho salvos no celular."
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { error = failure.message ?: "Nao foi possivel guardar a foto. Tente novamente." }
                finally { candidate.delete(); saving = false; onBusy(false) }
            }
        } else {
            candidate?.delete()
            error = if (captured) "Nova foto cancelada. A foto anterior foi mantida." else "A foto nao foi registrada. Tente novamente."
        }
    }

    HorizontalDivider()
    TripRouteCard(trip)
    if (recoveredPhoto) Text("Foto recuperada do rascunho. Confira se corresponde ao hodômetro atual e refaça se necessário.", color = SecondaryText)
    if (starting) {
        Text("Veículo da viagem", color = Navy, fontWeight = FontWeight.SemiBold)
        when {
            vehicleError.isNotEmpty() -> {
                Text(vehicleError, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { vehicleRevision += 1 }) { Text("Tentar novamente") }
            }
            vehicleList == null -> Text("Carregando veículos…", color = SecondaryText)
            vehicleList.orEmpty().isEmpty() -> Text("Nenhum veículo ativo e disponível.", color = SecondaryText)
            else -> Box {
                OutlinedButton(
                    onClick = { vehiclesExpanded = true },
                    enabled = !saving && draftLoaded,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Navy)
                ) { Text(selectedVehicle?.label ?: "Escolher veículo") }
                DropdownMenu(expanded = vehiclesExpanded, onDismissRequest = { vehiclesExpanded = false }) {
                    vehicleList.orEmpty().forEach { vehicle ->
                        DropdownMenuItem(
                            text = { Text(vehicle.label) },
                            onClick = {
                                vehicleId = vehicle.id
                                vehiclesExpanded = false
                                error = ""
                            }
                        )
                    }
                }
            }
        }
        selectedVehicle?.let {
            Text("Último hodômetro: ${formatKilometers(it.currentKm)}", color = SecondaryText)
        }
    }
    Text(
        if (starting) "Foto do hodômetro" else "Foto final do hodômetro",
        color = MainText,
        fontWeight = FontWeight.SemiBold
    )

    OutlinedButton(
        enabled = !saving && draftLoaded,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Navy),
        onClick = {
            error = ""
            try {
                val directory = File(context.cacheDir, "odometer")
                directory.mkdirs()
                cameraPath?.let(::File)?.delete()
                val file = File.createTempFile("odometer-", ".jpg", directory)
                cameraPath = file.absolutePath

                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.odometer",
                    file
                )
                camera.launch(uri)
            } catch (_: Exception) {
                cameraPath?.let(::File)?.delete()
                cameraPath = null
                error = "Não foi possível abrir a câmera."
            }
        }
    ) { Text(if (captured) "Refazer foto" else "Fotografar hodômetro") }

    Text(
        if (captured) "Foto capturada." else "Enquadre o painel e deixe os números legíveis.",
        color = if (captured) DarkTeal else SecondaryText
    )
    OutlinedTextField(
        value = kilometers,
        onValueChange = { kilometers = it.filter { char -> char in '0'..'9' }.take(20); draftNotice = "Salvando rascunho…" },
        label = { Text(if (starting) "Quilometragem atual" else "Quilometragem final") },
        suffix = { Text("km") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        enabled = !saving && draftLoaded,
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    if (!starting) {
        trip.startKm?.let { Text("Hodômetro inicial: ${formatKilometers(it)}", color = SecondaryText) }
    }
    Text(draftNotice, color = SecondaryText)
    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)

    Button(
        enabled = !saving && draftLoaded && captured && kilometers.isNotEmpty() &&
            (!starting || selectedVehicle != null),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Navy),
        onClick = {
            if (saving) return@Button
            if (starting && ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                startPermissions.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
                return@Button
            }
            val km = kilometers.toLongOrNull()
            val file = photoPath?.let(::File)

            when {
                km == null -> error = "Informe uma quilometragem válida."
                starting && selectedVehicle != null && km < selectedVehicle.currentKm ->
                    error = "A quilometragem inicial deve ser igual ou maior que a do veículo."
                !starting && trip.startKm != null && km < trip.startKm ->
                    error = "O hodômetro final deve ser igual ou maior que o inicial."
                file == null || !file.isFile || file.length() == 0L ->
                    error = "Fotografe o hodômetro novamente."
                file.length() > 10L * 1024 * 1024 ->
                    error = "A foto excede 10 MB. Capture outra foto."
                else -> {
                    saving = true
                    onBusy(true)
                    error = ""

                    scope.launch {
                        try {
                            if (!starting && TripLocationService.state.value.tripId == trip.id) {
                                context.stopService(Intent(context, TripLocationService::class.java))
                                kotlinx.coroutines.withTimeout(10_000L) {
                                    while (TripLocationService.state.value.tripId == trip.id) delay(50L)
                                }
                            }
                            val updatedTrip = withContext(Dispatchers.IO) {
                                synchronized(session) {
                                    if (starting) session.submitOdometer(trip.id, true, km, file, selectedVehicle?.id)
                                    else TripFinishQueue.submit(context.applicationContext, session, trip, km, file)
                                }
                            }
                            draftLoaded = false
                            withContext(Dispatchers.IO) { runCatching { OdometerDraftStore.clear(context, session.username, trip.id, starting) } }
                            if (starting) {
                                try {
                                    TripLocationService.pendingSession = session
                                    ContextCompat.startForegroundService(context, Intent(context, TripLocationService::class.java)
                                        .putExtra(TripLocationService.EXTRA_TRIP_ID, trip.id))
                                } catch (_: Exception) {
                                    TripLocationService.pendingSession = null
                                    TripLocationService.state.value = TrackingState(error = "Viagem iniciada. Não foi possível ativar a coleta GPS. Verifique a localização e toque em Iniciar coleta.")
                                }
                            }
                            onSaved(updatedTrip)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            error = failure.message ?: "Não foi possível salvar a viagem."
                        } finally {
                            saving = false
                            onBusy(false)
                        }
                    }
                }
            }
        }
    ) { Text(if (saving) "Salvando e verificando envio…" else action) }
}

private fun formatKilometers(value: Long): String {
    val formatter = java.text.NumberFormat.getIntegerInstance(java.util.Locale.forLanguageTag("pt-BR"))
    return "${formatter.format(value)} km"
}

@Composable
private fun TripRouteCard(trip: MobileTrip) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Navy, contentColor = Color.White),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("${trip.origin} → ${trip.destination}", fontWeight = FontWeight.Bold)
            Text("Veículo ${trip.plate}")
        }
    }
}

internal fun DriverSession.submitOdometer(
    tripId: Int,
    starting: Boolean,
    kilometers: Long,
    photo: File,
    vehicleId: Int?,
    operationId: String? = null,
    capturedAt: String? = null
): MobileTrip {
    val action = if (starting) "start" else "finish"
    val prefix = if (starting) "start" else "end"
    val path = "/api/trips/$tripId/$action/"
    val boundary = "AuditKm-${UUID.randomUUID()}"

    fun send(): JSONObject {
        return requestJson(
            path,
            accessToken = accessToken,
            contentType = "multipart/form-data; boundary=$boundary",
            writeBody = { stream ->
                if (!starting && operationId != null && capturedAt != null) {
                    for ((field, value) in listOf("finish_operation_id" to operationId, "captured_at" to capturedAt)) {
                        stream.write(("--$boundary\r\n" +
                            "Content-Disposition: form-data; name=\"$field\"\r\n\r\n" +
                            "$value\r\n").toByteArray(Charsets.UTF_8))
                    }
                }
                if (starting && vehicleId != null) {
                    stream.write(
                        ("--$boundary\r\n" +
                            "Content-Disposition: form-data; name=\"vehicle_id\"\r\n\r\n" +
                            "$vehicleId\r\n").toByteArray(Charsets.UTF_8)
                    )
                }
                stream.write(
                    ("--$boundary\r\n" +
                        "Content-Disposition: form-data; name=\"${prefix}_km\"\r\n\r\n" +
                        "$kilometers\r\n" +
                        "--$boundary\r\n" +
                        "Content-Disposition: form-data; name=\"${prefix}_odometer_photo\"; filename=\"odometer.jpg\"\r\n" +
                        "Content-Type: image/jpeg\r\n\r\n").toByteArray(Charsets.UTF_8)
                )
                photo.inputStream().use { it.copyTo(stream) }
                stream.write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
            }
        )
    }

    val result = try {
        send()
    } catch (failure: ApiFailure) {
        if (failure.status != 401) throw failure
        renewTokens()
        send()
    }
    val updated = result.toMobileTrip()
    check(updated.id == tripId && updated.status == (if (starting) "IN_PROGRESS" else "COMPLETED")) {
        "A API nao confirmou a situacao esperada. Os dados locais foram preservados."
    }
    if (!starting) {
        check(updated.endKm == kilometers)
        if (operationId != null) check(result.optString("finish_operation_id") == operationId) {
            "Comprovante da API ausente ou divergente. Atualize o backend e reenvie os dados salvos."
        }
    }
    return updated
}



@Composable
internal fun TrackingControls(session: DriverSession, tripId: Int, compact: Boolean = false, details: Boolean = true) {
    val context = LocalContext.current
    val tracking = TripLocationService.state.value
    var error by remember { mutableStateOf("") }
    var askedForNotifications by rememberSaveable { mutableStateOf(false) }
    var showLocationExplanation by rememberSaveable(tripId) { mutableStateOf(false) }

    val permissions = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        error = if (
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            "Localização autorizada. Toque novamente em Iniciar coleta."
        } else {
            "Autorize a localização precisa nas permissões do AuditKm."
        }
    }

    if (showLocationExplanation) {
        AlertDialog(
            onDismissRequest = { showLocationExplanation = false },
            title = { Text("Localização durante a viagem", color = Navy) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("O AuditKM registra o percurso quando você inicia a coleta em uma viagem ativa.")
                    Text("A coleta pode continuar com a tela bloqueada. Autorize notificações para acompanhar o aviso de coleta.")
                    Text("A gestão da frota usa o percurso para conferir a viagem e a quilometragem.")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showLocationExplanation = false
                    permissions.launch(arrayOf(
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                        Manifest.permission.ACCESS_FINE_LOCATION
                    ))
                }, colors = ButtonDefaults.textButtonColors(contentColor = Navy)) {
                    Text("Permitir localização")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showLocationExplanation = false },
                    colors = ButtonDefaults.textButtonColors(contentColor = Navy)
                ) { Text("Agora não") }
            }
        )
    }
    HorizontalDivider()
    Text("Coleta GPS", color = Navy, fontWeight = FontWeight.Bold)
    if (details) TrackingStatusPanel(tripId, tracking)

    when {
        tracking.tripId == tripId -> {
            if (!compact) LiveTripMap(tracking)
            if (details) {
            Text("Coleta ativa · ${tracking.count} pontos salvos no celular", color = DarkTeal)
            Text("Pontos confirmados pela API nesta coleta: ${tracking.confirmedCount}")
            if (tracking.syncError.isNotEmpty()) {
                Text(tracking.syncError, color = SecondaryText)
            }
            if (tracking.count == 0) {
                Text("Aguardando a primeira posição do Android…", color = SecondaryText)
            } else {
                val source = when (tracking.provider) {
                    "gps" -> "GPS"
                    "network" -> "Rede"
                    else -> "Android"
                }
                val accuracy = tracking.accuracyMeters?.let {
                    String.format(java.util.Locale("pt", "BR"), "%.0f m", it)
                } ?: "não informada"
                Text("Fonte: $source · Precisão: $accuracy", color = SecondaryText)
            }
            tracking.lastRecordedAt?.let { instant ->
                val localTime = instant.atZone(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("HH:mm:ss"))
                Text("Último ponto: $localTime", color = SecondaryText)
            }
            }
            OutlinedButton(onClick = {
                context.stopService(Intent(context, TripLocationService::class.java))
            }) { Text("Pausar coleta", color = Navy) }
        }
        tracking.tripId != null -> Text("Há coleta ativa em outra viagem.")
        else -> {
            if (tracking.count > 0) Text("Última coleta: ${tracking.count} pontos salvos no celular.")
            Button(
                onClick = {
                    error = ""
                    val required = mutableListOf<String>()
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) !=
                        PackageManager.PERMISSION_GRANTED
                    ) {
                        showLocationExplanation = true
                        return@Button
                    }
                    if (Build.VERSION.SDK_INT >= 33 && !askedForNotifications &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                        PackageManager.PERMISSION_GRANTED
                    ) {
                        askedForNotifications = true
                        required.add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    if (required.isNotEmpty()) {
                        permissions.launch(required.toTypedArray())
                    } else {
                        try {
                            TripLocationService.pendingSession = session
                            ContextCompat.startForegroundService(
                                context,
                                Intent(context, TripLocationService::class.java)
                                    .putExtra(TripLocationService.EXTRA_TRIP_ID, tripId)
                            )
                        } catch (_: Exception) {
                            TripLocationService.pendingSession = null
                            error = "Não foi possível iniciar a coleta GPS."
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = Navy)
            ) { Text("Iniciar coleta") }
        }
    }

    Text("O app envia os pontos durante a coleta e guarda os que aguardam confirmação.", color = SecondaryText)
    if (error.isNotEmpty()) Text(error, color = SecondaryText)
    if (tracking.error.isNotEmpty()) Text(tracking.error, color = MaterialTheme.colorScheme.error)
}



@Composable
internal fun TripPointSync(
    session: DriverSession,
    tripId: Int,
    onBusy: (Boolean) -> Unit
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var sending by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }

    OutlinedButton(
        enabled = !sending,
        onClick = {
            if (sending) return@OutlinedButton
            sending = true
            onBusy(true)
            message = ""
            error = ""

            scope.launch {
                try {
                    val count = withContext(Dispatchers.IO) {
                        session.syncTripPoints(context, tripId)
                    }
                    message = if (count == 0) {
                        "Nenhum ponto pendente neste celular."
                    } else {
                        "$count pontos confirmados pelo servidor."
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    error = "${failure.message ?: "Falha ao sincronizar."} Os pontos sem confirmação continuam no celular."
                } finally {
                    sending = false
                    onBusy(false)
                }
            }
        }
    ) {
        Text(if (sending) "Enviando pontos…" else "Enviar pontos salvos", color = Navy)
    }

    if (message.isNotEmpty()) Text(message, color = DarkTeal)
    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
}

internal fun DriverSession.syncTripPoints(
    context: Context,
    tripId: Int,
    maxBatches: Int = Int.MAX_VALUE
): Int = synchronized(this) {
    if (closed) return@synchronized 0
    var confirmed = 0

    repeat(maxBatches) {
        val points = TripPointQueue.batch(context, tripId)
        if (points.isEmpty()) return@synchronized confirmed

        val ids = points.map { it.getString("point_id") }.toSet()
        check(ids.size == points.size) { "A fila contém pontos repetidos." }

        val payload = JSONObject().put("points", JSONArray(points))
        val response = authenticatedRequest("/api/trips/$tripId/locations/batch/") { payload }
        val results = response.getJSONArray("results")
        val acknowledged = List(results.length()) { index ->
            results.getJSONObject(index).getString("point_id")
        }.toSet()

        check(response.getInt("received") == points.size &&
            results.length() == points.size && acknowledged == ids) {
            "O servidor retornou uma confirmação incompleta."
        }

        TripPointQueue.acknowledge(context, tripId, ids)
        confirmed += points.size
    }
    confirmed
}

@Composable
private fun DriverTripsScreen(
    session: DriverSession,
    onLogout: (String) -> Unit
) {
    var tabName by rememberSaveable(session.username) { mutableStateOf(DriverTab.HOME.name) }
    var navigationTouched by remember(session.username) { mutableStateOf(false) }
    var homeActiveChecked by remember(session.username) { mutableStateOf(false) }
    var tripLookupRevision by remember { mutableIntStateOf(0) }
    var tripLookupLoading by remember { mutableStateOf(false) }
    var knownActive by remember { mutableStateOf<MobileTrip?>(null) }
    var page by remember { mutableIntStateOf(1) }
    var revision by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<MobileTripPage?>(null) }
    var selected by remember { mutableStateOf<MobileTrip?>(null) }
    var openingFinishForm by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var syncingPoints by remember { mutableStateOf(false) }
    var savingOdometer by remember { mutableStateOf(false) }
    var signingOut by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    val applicationContext = LocalContext.current.applicationContext
    var recoveryNotice by remember { mutableStateOf("") }
    var recoveryLoaded by remember { mutableStateOf(false) }
    var accessDenied by remember { mutableStateOf(false) }

    LaunchedEffect(session.username) {
        try {
            val saved = withContext(Dispatchers.IO) { TripRecoveryStore.trips(applicationContext, session.username) }
            if (selected == null && !accessDenied && !navigationTouched) {
                val stored = saved.trips.firstOrNull { it.id == saved.selectedId }
                val candidate = result?.trips?.firstOrNull { it.id == saved.selectedId } ?: stored
                if (candidate != null && candidate.status in setOf("IN_PROGRESS", "FINISH_PENDING")) {
                    selected = withContext(Dispatchers.IO) { TripFinishQueue.overlay(applicationContext, session.username, candidate) }
                    if (selected?.status == "IN_PROGRESS") { knownActive = selected; tabName = DriverTab.TRIP.name }
                    else tabName = DriverTab.HISTORY.name
                }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { recoveryNotice = "Não foi possível recuperar a tela anterior. Os pontos GPS continuam na fila separada." }
        finally { recoveryLoaded = true }
    }

    LaunchedEffect(session.username, selected, recoveryLoaded) {
        if (!recoveryLoaded) return@LaunchedEffect
        val current = selected
        try {
            withContext(Dispatchers.IO) {
                if (current != null) TripRecoveryStore.saveTrips(applicationContext, session.username, listOf(current))
                TripRecoveryStore.select(applicationContext, session.username, current?.id)
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { recoveryNotice = "Não foi possível salvar a recuperação desta tela. Os pontos GPS continuam na fila separada." }
    }

    LaunchedEffect(session) {
        FinishSyncJobService.scheduleRecovery(applicationContext)
        while (true) {
            if (TripLocationService.state.value.tripId == null && !signingOut) {
                withContext(Dispatchers.IO) {
                    TripFinishQueue.synchronize(applicationContext, session)
                    for (tripId in TripPointQueue.pendingTripIds(applicationContext)) {
                        try {
                            session.syncTripPoints(applicationContext, tripId, maxBatches = 1)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            continue
                        }
                    }
                }
                val pending = withContext(Dispatchers.IO) { TripFinishQueue.pendingTrips(applicationContext, session.username) }
                val shown = selected
                if (shown?.status == "FINISH_PENDING" && pending.none { it.id == shown.id }) {
                    val confirmed = withContext(Dispatchers.IO) { TripFinishQueue.confirmed(applicationContext, session.username, shown.id) }
                    if (confirmed != null) { selected = confirmed; revision += 1 }
                }
            }
            delay(30_000L)
        }
    }

    LaunchedEffect(page, revision) {
        try {
            result = withContext(Dispatchers.IO) {
                synchronized(session) {
                    val remote = session.loadTrips(applicationContext, page)
                    remote.copy(trips = ((if (page > 1) result?.trips.orEmpty() else emptyList()) + remote.trips).associateBy { it.id }
                        .values.map { TripFinishQueue.overlay(applicationContext, session.username, it) })
                }
            }
            val active = result?.trips?.firstOrNull { it.status == "IN_PROGRESS" }
            if (active != null) knownActive = active
            else if ((page == 1 && result?.hasNext == false) || result?.trips?.any { it.id == knownActive?.id && it.status != "IN_PROGRESS" } == true) knownActive = null
            accessDenied = false
            recoveryNotice = ""
            error = ""
            val refreshed = result?.trips?.firstOrNull { it.id == selected?.id }
            if (refreshed != null && !savingOdometer && !openingFinishForm) selected = refreshed
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message ?: "Não foi possível carregar as viagens."
            val pending = withContext(Dispatchers.IO) { TripFinishQueue.pendingTrips(applicationContext, session.username) }
            accessDenied = failure is ApiFailure && failure.status in setOf(401, 403)
            if (accessDenied) {
                selected = null
                result = null
                knownActive = null
                recoveryNotice = "Entre novamente para confirmar o acesso. Os dados locais foram preservados."
            } else {
                val cached = withContext(Dispatchers.IO) {
                    runCatching { TripRecoveryStore.trips(applicationContext, session.username).trips }.getOrDefault(emptyList())
                }
                val recovered = withContext(Dispatchers.IO) {
                    (pending + cached).distinctBy { it.id }.map { TripFinishQueue.overlay(applicationContext, session.username, it) }
                }
                if (recovered.isNotEmpty()) {
                    result = MobileTripPage(recovered, false)
                    recoveryNotice = "Dados locais recuperados. A situação da viagem pode ter mudado no servidor. Use Atualizar quando houver conexão."
                }
            }
        } finally {
            loading = false
        }
    }

    fun refresh(nextPage: Int) {
        loading = true
        error = ""
        if (nextPage == 1) { result = null; homeActiveChecked = false; tripLookupRevision += 1 }
        page = nextPage
        revision += 1
    }

    fun logout() {
        if (TripLocationService.state.value.tripId != null) {
            error = "Abra a viagem em andamento e pare a coleta antes de sair."
            return
        }
        signingOut = true
        scope.launch {
            var notice = ""
            try {
                withContext(Dispatchers.IO) {
                    synchronized(session) {
                        try {
                            session.authenticatedRequest("/api/auth/logout/") {
                                JSONObject().put("refresh", session.refreshToken)
                            }
                        } finally {
                            session.closed = true
                            FinishSyncJobService.cancel(applicationContext)
                            session.sessionStore?.clear()
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notice = "Sessão encerrada no app. O servidor não confirmou a saída."
            }
            onLogout(notice)
        }
    }
    val currentTab = DriverTab.valueOf(tabName)
    val inTaskFlow = selected?.status == "PLANNED" || openingFinishForm
    val navigationBusy = signingOut || savingOdometer || syncingPoints

    LaunchedEffect(session.username, tabName, tripLookupRevision) {
        if (tabName != DriverTab.TRIP.name && (tabName != DriverTab.HOME.name || homeActiveChecked)) return@LaunchedEffect
        tripLookupLoading = true
        try {
            val active = withContext(Dispatchers.IO) {
                val trackedId = TripLocationService.state.value.tripId
                if (trackedId != null) {
                    TripFinishQueue.overlay(applicationContext, session.username,
                        session.authenticatedRequest("/api/trips/$trackedId/").toMobileTrip())
                } else {
                    var number = 1
                    var found: MobileTrip? = null
                    while (true) {
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        val rows = session.loadTrips(applicationContext, number)
                        found = rows.trips.firstOrNull { it.status == "IN_PROGRESS" }?.let {
                            TripFinishQueue.overlay(applicationContext, session.username, it)
                        }
                        if (found != null || !rows.hasNext) break
                        number += 1
                    }
                    found
                }
            }
            knownActive = active?.takeIf { it.status == "IN_PROGRESS" }
            if (tabName == DriverTab.TRIP.name) selected = active
            homeActiveChecked = true
            error = ""
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) {
            if (failure is ApiFailure && failure.status in setOf(401, 403)) {
                knownActive = null; selected = null
                error = "Entre novamente para confirmar o acesso. Os dados locais foram preservados."
            } else {
                val cached = withContext(Dispatchers.IO) {
                    runCatching { TripRecoveryStore.trips(applicationContext, session.username).trips }.getOrDefault(emptyList())
                }
                val fallback = knownActive ?: cached.firstOrNull { it.status == "IN_PROGRESS" }
                val recoveredActive = withContext(Dispatchers.IO) { runCatching {
                    fallback?.let { TripFinishQueue.overlay(applicationContext, session.username, it) }
                }.getOrNull() }
                if (tabName == DriverTab.TRIP.name) selected = recoveredActive
                knownActive = recoveredActive?.takeIf { it.status == "IN_PROGRESS" }
                error = "Não foi possível confirmar a viagem no servidor. Os dados exibidos podem estar desatualizados."
            }
            homeActiveChecked = true
        } finally { tripLookupLoading = false }
    }

    androidx.activity.compose.BackHandler(enabled = !navigationBusy && (selected != null || currentTab != DriverTab.HOME)) {
        when {
            openingFinishForm -> openingFinishForm = false
            selected?.status == "PLANNED" -> { selected = null; tabName = DriverTab.HOME.name }
            selected != null && currentTab == DriverTab.HISTORY -> selected = null
            else -> { selected = null; tabName = DriverTab.HOME.name }
        }
    }
    DriverScaffold(currentTab, showNavigation = !inTaskFlow,
        hasActiveTrip = knownActive != null || TripLocationService.state.value.tripId != null,
        busy = navigationBusy, onNavigate = { destination ->
            navigationTouched = true
            openingFinishForm = false
            selected = if (destination == DriverTab.TRIP) knownActive else null
            tabName = destination.name
            if (destination == DriverTab.TRIP) tripLookupRevision += 1
        }, flowTitle = if (inTaskFlow) (if (openingFinishForm) "Finalizar viagem" else "Iniciar viagem") else null,
        onFlowBack = { if (openingFinishForm) openingFinishForm = false else selected = null }
    ) { scaffoldPadding ->
        Column(Modifier.fillMaxSize().padding(scaffoldPadding).consumeWindowInsets(scaffoldPadding)) {
            val homeVisible = currentTab == DriverTab.HOME && selected == null
            if (!inTaskFlow && !homeVisible) DriverNavigationHeader(
                title = when {
                    selected?.status == "FINISH_PENDING" -> "Finalização salva no celular"
                    selected?.status == "COMPLETED" -> "Viagem concluída"
                    selected != null -> "Viagem em andamento"
                    else -> currentTab.label
                }, username = session.username)
            Column(Modifier.weight(1f).padding(horizontal = if (homeVisible) 0.dp else 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (recoveryNotice.isNotBlank() && !homeVisible) Text(recoveryNotice, color = SecondaryText)
                if (error.isNotBlank() && !homeVisible) Text(error, color = MaterialTheme.colorScheme.error)
                if (homeVisible) {
                    DriverHomeScreen(session = session, trips = result?.trips.orEmpty(), activeTrip = knownActive,
                        loading = loading || tripLookupLoading, busy = navigationBusy || tripLookupLoading,
                        hasMore = result?.hasNext == true, onRefresh = { refresh(1) }, onMore = { refresh(page + 1) },
                        onOpenTrip = { entry ->
                            navigationTouched = true
                            selected = entry
                            tabName = when (entry.status) {
                                "IN_PROGRESS" -> { knownActive = entry; tripLookupRevision += 1; DriverTab.TRIP.name }
                                "PLANNED" -> DriverTab.HOME.name
                                else -> DriverTab.HISTORY.name
                            }
                        }, onHistory = { selected = null; tabName = DriverTab.HISTORY.name },
                        onRemoteTripChanged = { updated ->
                            if (updated.id == knownActive?.id && updated.status != "IN_PROGRESS") knownActive = null
                            result = result?.let { current -> current.copy(trips = current.trips.map { if (it.id == updated.id) updated else it }) }
                        }, screenNotice = recoveryNotice, screenError = error, modifier = Modifier.weight(1f))
                } else if (currentTab == DriverTab.ACCOUNT && !inTaskFlow) {
                    DriverAccountScreen(session, result?.trips.orEmpty(), navigationBusy, ::logout, Modifier.weight(1f))
                } else {
                    val trip = selected
                    if (trip != null) {
                        if (!inTaskFlow) OutlinedButton(
                            enabled = !savingOdometer && !syncingPoints,
                            onClick = {
                                if (openingFinishForm) openingFinishForm = false else { selected = null; if (currentTab == DriverTab.TRIP) tabName = DriverTab.HOME.name }
                            },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Navy)
                        ) { Text(if (openingFinishForm) "Voltar à viagem" else if (currentTab == DriverTab.HISTORY) "Voltar ao histórico" else "Voltar ao início") }

                        if (!inTaskFlow) OutlinedButton(enabled = !loading && !savingOdometer && !syncingPoints,
                            onClick = { refresh(page) }) { Text("Atualizar viagem") }
                        if (trip.status == "PLANNED") {
                            key(trip.id) {
                                DriverStartTripScreen(session, trip, onBusy = { savingOdometer = it }, onSaved = { updatedTrip ->
                                    selected = updatedTrip
                                    knownActive = updatedTrip.takeIf { it.status == "IN_PROGRESS" }
                                    tabName = DriverTab.TRIP.name
                                    openingFinishForm = false
                                    refresh(1)
                                })
                            }
                        } else if (openingFinishForm) {
                            key(trip.id) {
                                DriverFinishTripScreen(session, trip, onBusy = { savingOdometer = it }, onSaved = { updatedTrip ->
                                    selected = updatedTrip
                                    knownActive = null
                                    tabName = DriverTab.HISTORY.name
                                    openingFinishForm = false
                                    refresh(1)
                                }, modifier = Modifier.weight(1f))
                            }
                        } else if (trip.status in setOf("COMPLETED", "FINISH_PENDING")) {
                            DriverFinishReceiptScreen(session, trip, onBusy = { syncingPoints = it },
                                onTripChanged = { updated ->
                                    if (selected?.id == updated.id && selected != updated) {
                                        selected = updated
                                        if (knownActive?.id == updated.id) knownActive = null
                                    }
                                }, onBack = { selected = null; tabName = DriverTab.HOME.name; refresh(1) },
                                modifier = Modifier.weight(1f))
                        } else if (trip.status == "IN_PROGRESS" && !openingFinishForm) {
                            DriverActiveTripScreen(session, trip, savingOdometer || syncingPoints,
                                onBusy = { syncingPoints = it }, onFinish = { openingFinishForm = true },
                                modifier = Modifier.weight(1f))
                        } else Column(
                            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (openingFinishForm) {
                                key(trip.id, trip.status) {
                                    OdometerAction(
                                        session = session,
                                        trip = trip,
                                        onBusy = { savingOdometer = it },
                                        onSaved = { updatedTrip ->
                                            selected = updatedTrip
                                            knownActive = updatedTrip.takeIf { it.status == "IN_PROGRESS" }
                                            tabName = if (updatedTrip.status == "IN_PROGRESS") DriverTab.TRIP.name else DriverTab.HISTORY.name
                                            openingFinishForm = false
                                            refresh(1)
                                        }
                                    )
                                }
                            } else {
                                Text("Viagem #${trip.id}", fontWeight = FontWeight.Bold)
                                Text(trip.statusLabel(), color = DarkTeal)
                                TripRouteCard(trip)
                                if (trip.status == "IN_PROGRESS") RecoveredTripPanel(session.username, trip.id)
                                if (trip.status == "COMPLETED" || trip.status == "FINISH_PENDING") {
                                    val start = trip.startKm
                                    val end = trip.endKm
                                    if (start != null && end != null && end >= start) {
                                        Text(formatKilometers(end - start), color = Navy, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                                        Text("Distância pelo hodômetro", color = SecondaryText)
                                    }
                                }
                                Text("Hodômetro inicial: ${trip.startKm?.let { "$it km" } ?: "Não informado"}")
                                Text("Hodômetro final: ${trip.endKm?.let { "$it km" } ?: "Não informado"}")
                                if (trip.notes.isNotBlank()) Text("Observações: ${trip.notes}")
                                if (trip.status in setOf("FINISH_PENDING", "COMPLETED")) FinishReceiptPanel(session.username, trip.id)
                                if (trip.status == "FINISH_PENDING") {
                                    Text("A foto e a quilometragem estão salvas. A confirmação no servidor será feita quando houver conexão.", color = DarkTeal)
                                    var finishNotice by remember(trip.id) { mutableStateOf("") }
                                    OutlinedButton(enabled = !syncingPoints, onClick = {
                                        syncingPoints = true
                                        scope.launch {
                                            try {
                                                selected = withContext(Dispatchers.IO) { TripFinishQueue.sendOne(applicationContext, session, trip.id) }
                                                refresh(page)
                                            } catch (failure: Exception) {
                                                finishNotice = failure.message ?: "Finalização continua pendente."
                                            } finally { syncingPoints = false }
                                        }
                                    }) { Text("Enviar finalização") }
                                    if (finishNotice.isNotBlank()) Text(finishNotice, color = SecondaryText)
                                }
                                if (trip.status == "IN_PROGRESS" && !savingOdometer && !syncingPoints) {
                                    TrackingControls(session, trip.id)
                                }
                                if (
                                    (trip.status == "IN_PROGRESS" || trip.status == "COMPLETED") &&
                                    TripLocationService.state.value.tripId == null &&
                                    !savingOdometer
                                ) {
                                    key(trip.id) {
                                        TripPointSync(session, trip.id, onBusy = { syncingPoints = it })
                                    }
                                }

                                if (trip.status == "IN_PROGRESS") {
                                    Button(
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                                        enabled = !syncingPoints && !savingOdometer &&
                                            (TripLocationService.state.value.tripId == null ||
                                                TripLocationService.state.value.tripId == trip.id),
                                        colors = ButtonDefaults.buttonColors(containerColor = Navy),
                                        onClick = {
                                            openingFinishForm = true
                                        }
                                    ) { Text("Finalizar viagem") }
                                }
                            }
                        }

                    }
                    else if (currentTab == DriverTab.HISTORY) {
                        DriverHistoryScreen(session, navigationBusy, onOpen = { entry ->
                            navigationTouched = true
                            selected = entry
                        }, modifier = Modifier.weight(1f))
                    }
                    else if (currentTab == DriverTab.TRIP) {
                        DriverEmptyTripScreen(loading = tripLookupLoading, busy = navigationBusy,
                            onRefresh = { tripLookupRevision += 1 },
                            onHome = { tabName = DriverTab.HOME.name }, modifier = Modifier.weight(1f))
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(enabled = !loading && !signingOut, onClick = { refresh(1) }) { Text("Atualizar") }
                            if (loading) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        }
                        val shown = result?.trips.orEmpty().filter {
                            if (currentTab == DriverTab.HISTORY) it.status in setOf("COMPLETED", "FINISH_PENDING", "CANCELLED")
                            else it.status in setOf("IN_PROGRESS", "PLANNED")
                        }
                        if (!loading && shown.isEmpty()) Text(if (currentTab == DriverTab.HISTORY)
                            "Nenhuma viagem concluída nos registros carregados." else "Nenhuma viagem ativa ou planejada nos registros carregados.")
                        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
                            items(shown, key = { it.id }) { entry ->
                                val active = entry.status == "IN_PROGRESS"
                                Card(onClick = {
                                    navigationTouched = true
                                    selected = entry
                                    if (active) { knownActive = entry; tabName = DriverTab.TRIP.name }
                                }, enabled = !navigationBusy, modifier = Modifier.fillMaxWidth(),
                                    colors = CardDefaults.cardColors(containerColor = if (active) DriverNavy else Color.White,
                                        contentColor = if (active) Color.White else DriverNavy)) {
                                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Text(entry.statusLabel(), fontWeight = FontWeight.SemiBold)
                                        Text("${entry.origin} → ${entry.destination}", fontWeight = FontWeight.Bold)
                                        Text("Veículo ${entry.plate}")
                                        Text(when (entry.status) {
                                            "IN_PROGRESS" -> "Continuar viagem"
                                            "PLANNED" -> "Iniciar viagem"
                                            "FINISH_PENDING" -> "Conferir envio da finalização"
                                            else -> "Ver detalhes"
                                        })
                                    }
                                }
                            }
                            if (result?.hasNext == true) item {
                                OutlinedButton(enabled = !loading && !signingOut,
                                    onClick = { refresh(page + 1) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Carregar mais") }
                            }
                        }
                    }
                }
            }
        }
    }
}


private fun verifyDriverLogin(username: String, password: String): DriverSession {
    val credentials = JSONObject()
        .put("username", username)
        .put("password", password)

    val tokens = requestJson("/api/auth/login/", credentials = credentials)
    val profile = requestJson("/api/auth/me/", accessToken = tokens.getString("access"))

    check(profile.getString("role") in setOf("DRIVER", "ADMIN", "MANAGER")) {
        "Seu perfil não possui acesso ao aplicativo."
    }

    return DriverSession(
        username = profile.getString("username"),
        role = profile.getString("role"),
        accessToken = tokens.getString("access"),
        refreshToken = tokens.getString("refresh")
    )
}

private fun requestJson(
    path: String,
    credentials: JSONObject? = null,
    accessToken: String? = null,
    contentType: String? = null,
    writeBody: ((OutputStream) -> Unit)? = null,
    httpMethod: String? = null
): JSONObject {
    val connection = ApiEndpoint.openConnection(path)

    try {
        connection.connectTimeout = 10000
        connection.readTimeout = 10000
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("Accept", "application/json")

        if (accessToken != null) {
            connection.setRequestProperty("Authorization", "Bearer $accessToken")
        }

        if (credentials != null) {
            connection.requestMethod = httpMethod ?: "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.outputStream.use { stream ->
                stream.write(credentials.toString().toByteArray(Charsets.UTF_8))
            }
        }

        if (writeBody != null) {
            connection.requestMethod = httpMethod ?: "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", requireNotNull(contentType))
            connection.outputStream.use(writeBody)
        }

        val status = connection.responseCode
        if (status !in 200..299) {
            val message = when (status) {
                401 -> "Usuário ou senha inválidos, ou sessão expirada."
                403 -> "Sua conta não tem permissão para entrar."
                else -> "A API respondeu com erro HTTP $status."
            }
            val detail = connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use {
                it.readText()
            }
            val apiMessage = detail?.let {
                runCatching {
                    val data = JSONObject(it)
                    data.optString("detail").ifBlank {
                        data.keys().asSequence().joinToString(" ") { field ->
                            data.optJSONArray(field)?.optString(0).orEmpty()
                        }.trim()
                    }
                }.getOrNull()
            }
            throw ApiFailure(status, apiMessage?.takeIf { it.isNotBlank() } ?: message)
        }

        if (status == 204) return JSONObject()

        return connection.inputStream.bufferedReader(Charsets.UTF_8).use {
            val content = it.readText()
            if (content.trimStart().startsWith("[")) JSONObject().put("results", JSONArray(content))
            else JSONObject(content)
        }
    } catch (failure: IOException) {
        throw IllegalStateException(
            ApiEndpoint.connectionError,
            failure
        )
    } finally {
        connection.disconnect()
    }
}


@Composable
private fun LoginScreen(
    loading: Boolean = false,
    error: String = "",
    onLogin: (String, String, Boolean) -> Unit = { _, _, _ -> }
) {
    var username by rememberSaveable { mutableStateOf("") }
    var rememberMe by rememberSaveable { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }

    val focusManager = LocalFocusManager.current

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = MainText,
        unfocusedTextColor = MainText,
        cursorColor = DarkTeal,
        focusedBorderColor = DarkTeal,
        unfocusedBorderColor = BorderColor,
        focusedContainerColor = FieldBackground,
        unfocusedContainerColor = FieldBackground,
        focusedPlaceholderColor = SecondaryText,
        unfocusedPlaceholderColor = SecondaryText
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PageBackground)
    ) {
        HeaderBackground()

        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = 480.dp)
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(232.dp)
                    .padding(top = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                AuditKmIcon(
                    modifier = Modifier.size(76.dp)
                )

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = buildAnnotatedString {
                        withStyle(
                            SpanStyle(
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        ) {
                            append("Audit")
                        }

                        withStyle(
                            SpanStyle(
                                color = Teal,
                                fontWeight = FontWeight.Bold
                            )
                        ) {
                            append("Km")
                        }
                    },
                    fontSize = 32.sp,
                    letterSpacing = (-1).sp
                )

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = "Controle, rastreamento e auditoria de deslocamentos",
                    modifier = Modifier.widthIn(max = 300.dp),
                    color = Color(0xFFCEDAE7),
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    textAlign = TextAlign.Center
                )
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                color = Color.White,
                shadowElevation = 6.dp
            ) {
                Column(
                    modifier = Modifier.padding(24.dp)
                ) {
                    Text(
                        text = "Bem-vindo de volta",
                        color = MainText,
                        fontSize = 25.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    Text(
                        text = "Entre com suas credenciais para continuar.",
                        color = SecondaryText,
                        fontSize = 14.sp,
                        lineHeight = 20.sp
                    )

                    Spacer(modifier = Modifier.height(24.dp))

                    FieldLabel("Usuário")

                    Spacer(modifier = Modifier.height(6.dp))

                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = fieldColors,
                        placeholder = {
                            Text(
                                text = "Digite seu usuário",
                                fontSize = 15.sp
                            )
                        },
                        leadingIcon = {
                            FieldSymbol(isPassword = false)
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Text,
                            imeAction = ImeAction.Next
                        ),
                        keyboardActions = KeyboardActions(
                            onNext = {
                                focusManager.moveFocus(
                                    androidx.compose.ui.focus.FocusDirection.Down
                                )
                            }
                        )
                    )

                    Spacer(modifier = Modifier.height(20.dp))

                    FieldLabel("Senha")

                    Spacer(modifier = Modifier.height(6.dp))

                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = fieldColors,
                        placeholder = {
                            Text(
                                text = "Digite sua senha",
                                fontSize = 15.sp
                            )
                        },
                        leadingIcon = {
                            FieldSymbol(isPassword = true)
                        },
                        trailingIcon = {
                            TextButton(
                                onClick = {
                                    passwordVisible = !passwordVisible
                                },
                                contentPadding = PaddingValues(
                                    horizontal = 8.dp
                                )
                            ) {
                                Text(
                                    text = if (passwordVisible) {
                                        "Ocultar"
                                    } else {
                                        "Mostrar"
                                    },
                                    color = SecondaryText,
                                    fontSize = 11.sp
                                )
                            }
                        },
                        visualTransformation = if (passwordVisible) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                focusManager.clearFocus()
                            }
                        )
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = rememberMe,
                            onCheckedChange = { rememberMe = it },
                            enabled = !loading,
                            modifier = Modifier.semantics { contentDescription = "Lembrar de mim" },
                            colors = CheckboxDefaults.colors(
                                checkedColor = DarkTeal,
                                uncheckedColor = SecondaryText
                            )
                        )

                        Spacer(modifier = Modifier.width(6.dp))

                        Text(
                            text = "Lembrar de mim",
                            color = SecondaryText,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f)
                        )

                        TextButton(
                            onClick = {},
                            enabled = false,
                            contentPadding = PaddingValues(
                                horizontal = 0.dp
                            ),
                            colors = ButtonDefaults.textButtonColors(
                                disabledContentColor = DarkTeal
                            )
                        ) {
                            Text(
                                text = "Esqueci minha senha",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(20.dp))

                    if (error.isNotEmpty()) {
                        Text(error, color = MaterialTheme.colorScheme.error)
                        Spacer(modifier = Modifier.height(8.dp))
                    }

                    Button(
                        onClick = {
                            focusManager.clearFocus()
                            onLogin(username.trim(), password, rememberMe)
                        },
                        enabled = !loading && username.isNotBlank() && password.isNotEmpty(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            disabledContainerColor = Navy,
                            disabledContentColor = Color.White
                        )
                    ) {
                        Text(
                            text = if (loading) "Entrando…" else "Entrar",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Spacer(modifier = Modifier.width(12.dp))

                        Text(
                            text = "→",
                            color = Teal,
                            fontSize = 22.sp
                        )
                    }

                }
            }

            Spacer(modifier = Modifier.height(36.dp))

            Text(
                text = "AuditKm · Gestão inteligente de frota",
                color = SecondaryText,
                fontSize = 12.sp,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun FieldLabel(text: String) {
    Text(
        text = text,
        color = SecondaryText,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold
    )
}

@Composable
private fun AuditKmIcon(modifier: Modifier = Modifier) {
    Canvas(
        modifier = modifier.semantics {
            contentDescription = "AuditKm, localização e auditoria"
        }
    ) {
        scale(
            scaleX = size.width / 100f,
            scaleY = size.height / 100f,
            pivot = Offset.Zero
        ) {
            drawRoundRect(
                color = Color(0xFF173657),
                size = Size(100f, 100f),
                cornerRadius = CornerRadius(25f, 25f)
            )

            val pin = Path().apply {
                moveTo(60f, 13f)
                cubicTo(44f, 13f, 33f, 25f, 33f, 40f)
                cubicTo(33f, 53f, 48f, 67f, 60f, 76f)
                cubicTo(72f, 67f, 87f, 53f, 87f, 40f)
                cubicTo(87f, 25f, 76f, 13f, 60f, 13f)
                close()
            }

            drawPath(pin, color = Teal)

            val check = Path().apply {
                moveTo(49f, 39f)
                lineTo(58f, 48f)
                lineTo(73f, 31f)
            }

            drawPath(
                path = check,
                color = Navy,
                style = Stroke(
                    width = 6f,
                    cap = StrokeCap.Round
                )
            )

            drawCircle(
                color = Color.White,
                radius = 4.5f,
                center = Offset(20f, 84f)
            )

            drawCircle(
                color = Color.White,
                radius = 2.7f,
                center = Offset(33f, 81f)
            )

            drawCircle(
                color = Color.White,
                radius = 2.5f,
                center = Offset(44f, 76f)
            )

            drawCircle(
                color = Color.White,
                radius = 2.3f,
                center = Offset(53f, 69f)
            )
        }
    }
}

@Composable
private fun HeaderBackground() {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(300.dp)
            .background(Navy)
    ) {
        val route = Path().apply {
            moveTo(0f, size.height * 0.82f)

            cubicTo(
                size.width * 0.22f,
                size.height * 0.62f,
                size.width * 0.32f,
                size.height,
                size.width * 0.57f,
                size.height * 0.72f
            )

            cubicTo(
                size.width * 0.77f,
                size.height * 0.46f,
                size.width * 0.82f,
                size.height * 0.36f,
                size.width,
                size.height * 0.49f
            )
        }

        drawPath(
            path = route,
            color = Teal.copy(alpha = 0.28f),
            style = Stroke(
                width = 2.dp.toPx(),
                cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(
                    floatArrayOf(
                        2.dp.toPx(),
                        8.dp.toPx()
                    )
                )
            )
        )

        drawCircle(
            color = Teal.copy(alpha = 0.4f),
            radius = 4.dp.toPx(),
            center = Offset(
                size.width * 0.85f,
                size.height * 0.42f
            )
        )
    }
}

@Composable
private fun FieldSymbol(isPassword: Boolean) {
    Canvas(modifier = Modifier.size(22.dp)) {
        val strokeWidth = 1.6.dp.toPx()

        if (isPassword) {
            drawRoundRect(
                color = SecondaryText,
                topLeft = Offset(
                    size.width * 0.2f,
                    size.height * 0.43f
                ),
                size = Size(
                    size.width * 0.6f,
                    size.height * 0.45f
                ),
                cornerRadius = CornerRadius(
                    2.dp.toPx(),
                    2.dp.toPx()
                ),
                style = Stroke(width = strokeWidth)
            )

            val shackle = Path().apply {
                moveTo(
                    size.width * 0.34f,
                    size.height * 0.43f
                )

                lineTo(
                    size.width * 0.34f,
                    size.height * 0.28f
                )

                cubicTo(
                    size.width * 0.34f,
                    size.height * 0.02f,
                    size.width * 0.66f,
                    size.height * 0.02f,
                    size.width * 0.66f,
                    size.height * 0.28f
                )

                lineTo(
                    size.width * 0.66f,
                    size.height * 0.43f
                )
            }

            drawPath(
                path = shackle,
                color = SecondaryText,
                style = Stroke(width = strokeWidth)
            )
        } else {
            drawCircle(
                color = SecondaryText,
                radius = size.width * 0.17f,
                center = Offset(
                    size.width * 0.5f,
                    size.height * 0.28f
                ),
                style = Stroke(width = strokeWidth)
            )

            val shoulders = Path().apply {
                moveTo(
                    size.width * 0.2f,
                    size.height * 0.88f
                )

                cubicTo(
                    size.width * 0.2f,
                    size.height * 0.46f,
                    size.width * 0.8f,
                    size.height * 0.46f,
                    size.width * 0.8f,
                    size.height * 0.88f
                )
            }

            drawPath(
                path = shoulders,
                color = SecondaryText,
                style = Stroke(
                    width = strokeWidth,
                    cap = StrokeCap.Round
                )
            )
        }
    }
}

@Preview(
    showBackground = true,
    widthDp = 390,
    heightDp = 844
)
@Composable
private fun LoginPreview() {
    AuditKmTheme {
        LoginScreen()
    }
}
