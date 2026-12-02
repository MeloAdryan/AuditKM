package com.meloadryan.auditkm

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun FinishReceiptPanel(username: String, tripId: Int) {
    val context = LocalContext.current.applicationContext
    var receipt by remember(username, tripId) { mutableStateOf<FinishReceipt?>(null) }
    var pending by remember(username, tripId) { mutableStateOf<Int?>(null) }
    var error by remember(username, tripId) { mutableStateOf("") }
    var loaded by remember(username, tripId) { mutableStateOf(false) }
    LaunchedEffect(username, tripId) {
        while (true) {
            try {
                val values = withContext(Dispatchers.IO) {
                    TripFinishQueue.receipt(context, username, tripId) to TripPointQueue.status(context, tripId).pendingCount
                }
                receipt = values.first; pending = values.second; error = ""; loaded = true
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { error = "Não foi possível consultar o comprovante local. Isso não confirma o envio." }
            delay(5_000L)
        }
    }
    val current = receipt
    if (current != null) {
        Text(if (current.confirmedAt == null) "Finalização salva no celular · aguardando confirmação" else "Finalização confirmada pelo servidor")
        current.confirmedAt?.let {
            Text("Comprovante recebido em " + DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss").withZone(ZoneId.systemDefault()).format(it))
        }
        if (current.lastError.isNotBlank()) Text(current.lastError)
    } else if (error.isBlank()) Text(if (loaded) "Sem comprovante local de finalização neste aparelho." else "Consultando comprovante…")
    pending?.let { Text("Pontos GPS aguardando envio neste aparelho · $it") }
    if (error.isNotBlank()) Text(error)
    Text("A confirmação da finalização e o envio dos pontos GPS são acompanhados separadamente.")
}
