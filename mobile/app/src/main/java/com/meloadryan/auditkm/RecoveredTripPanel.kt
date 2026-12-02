package com.meloadryan.auditkm

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun RecoveredTripPanel(username: String, tripId: Int) {
    val context = LocalContext.current.applicationContext
    val active = TripLocationService.state.value.tripId == tripId
    var position by remember(username, tripId) { mutableStateOf<RecoveredPosition?>(null) }
    var error by remember(username, tripId) { mutableStateOf("") }
    LaunchedEffect(username, tripId, active) {
        error = ""
        if (active) { position = null; return@LaunchedEffect }
        try {
            position = withContext(Dispatchers.IO) { TripRecoveryStore.position(context, username, tripId) }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { error = "Não foi possível consultar a última posição salva. A fila GPS continua separada." }
    }
    if (!active) {
        val saved = position
        if (saved != null) {
            val time = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss").withZone(ZoneId.systemDefault()).format(saved.recordedAt)
            Text("Última posição salva no celular · $time")
            Text(String.format(Locale.US, "Latitude %.6f · Longitude %.6f", saved.latitude, saved.longitude))
            Text("Precisão registrada · ${saved.accuracy?.let { String.format(Locale.forLanguageTag("pt-BR"), "%.1f m", it) } ?: "não informada"}")
            Text("Esta é uma posição histórica. Use Iniciar coleta para retomar os novos registros.")
            LiveTripMap(TrackingState(latitude = saved.latitude, longitude = saved.longitude,
                accuracyMeters = saved.accuracy, lastRecordedAt = saved.recordedAt), isLive = false)
        }
        if (error.isNotBlank()) Text(error)
    }
}
