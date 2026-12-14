package com.meloadryan.auditkm

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun DriverAccountScreen(session: DriverSession, shownTrips: List<MobileTrip>, busy: Boolean,
    onLogout: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var pendingPoints by remember { mutableStateOf<Int?>(null) }
    var pendingFinishes by remember { mutableStateOf<Int?>(null) }
    var confirmedAt by remember { mutableStateOf<Instant?>(null) }
    var statusError by remember { mutableStateOf("") }
    var settingsError by remember { mutableStateOf("") }
    var locationAllowed by remember { mutableStateOf(false) }
    var notificationsAllowed by remember { mutableStateOf(false) }
    var unrestrictedBattery by remember { mutableStateOf(false) }
    var confirmLogout by remember { mutableStateOf(false) }

    LaunchedEffect(session.username, shownTrips) {
        while (true) {
            try {
                val values = withContext(Dispatchers.IO) {
                    val cached = TripRecoveryStore.trips(context, session.username).trips
                    val ids = (cached + shownTrips).map { it.id }.distinct()
                    val states = ids.map { TripPointQueue.status(context, it) }
                    Triple(states.sumOf { it.pendingCount },
                        TripFinishQueue.pendingTrips(context, session.username).size,
                        states.mapNotNull { it.lastConfirmedAt }.maxOrNull())
                }
                pendingPoints = values.first; pendingFinishes = values.second; confirmedAt = values.third; statusError = ""
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { pendingPoints = null; pendingFinishes = null; statusError = "Não foi possível consultar a sincronização. Os dados locais foram preservados." }
            locationAllowed = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            notificationsAllowed = (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
                (context.getSystemService(android.app.NotificationManager::class.java)?.areNotificationsEnabled() == true)
            unrestrictedBattery = context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true
            delay(5_000L)
        }
    }

    fun appSettings() {
        try { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }
        catch (_: Exception) { settingsError = "Abra as configurações do Android e procure o AuditKM." }
    }

    Column(modifier.verticalScroll(rememberScrollState()).padding(top = 16.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        AccountCard {
            Text("Sincronização", fontWeight = FontWeight.SemiBold)
            Text("Pontos GPS aguardando envio · ${pendingPoints ?: "consultando"}")
            Text("Finalizações aguardando confirmação · ${pendingFinishes ?: "consultando"}")
            confirmedAt?.let {
                val time = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(ZoneId.systemDefault()).format(it)
                Text("Último envio de pontos confirmado · $time", color = DriverMuted)
            }
            if (pendingPoints == 0 && pendingFinishes == 0) Text("Sem pendências nas viagens conhecidas neste aparelho.", color = DriverTeal)
            if (statusError.isNotBlank()) Text(statusError, color = MaterialTheme.colorScheme.error)
        }
        AccountCard {
            Text("Permissões do aparelho", fontWeight = FontWeight.SemiBold)
            Text("Localização precisa · ${if (locationAllowed) "permitida" else "não permitida"}")
            Text("Notificações · ${if (notificationsAllowed) "permitidas" else "não permitidas"}")
            OutlinedButton(enabled = !busy, onClick = ::appSettings, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = RoundedCornerShape(12.dp)) { Text("Abrir permissões") }
        }
        AccountCard {
            Text("Bateria durante a viagem", fontWeight = FontWeight.SemiBold)
            Text(if (unrestrictedBattery) "O Android informou que o aplicativo está fora da otimização de bateria." else
                "A economia de bateria pode interromper o GPS com a tela bloqueada. Procure a opção de uso sem restrições nas configurações do aplicativo.")
            Text("O sinal GPS e as permissões também influenciam a coleta.", color = DriverMuted)
            OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = RoundedCornerShape(12.dp), onClick = {
                try { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                catch (_: Exception) { appSettings() }
            }) { Text("Configurações de bateria") }
        }
        AccountCard {
            Text("Aplicativo", fontWeight = FontWeight.SemiBold)
            Text("AuditKM · ${BuildConfig.VERSION_NAME}")
            Text("Versão ${BuildConfig.BUILD_TYPE}", color = DriverMuted)
        }
        if (settingsError.isNotBlank()) Text(settingsError, color = MaterialTheme.colorScheme.error)
        OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = RoundedCornerShape(12.dp), onClick = { confirmLogout = true }) {
            Text(if (busy) "Aguarde…" else "Sair da conta")
        }
    }
    if (confirmLogout) AlertDialog(onDismissRequest = { if (!busy) confirmLogout = false },
        containerColor = Color.White, titleContentColor = DriverNavy, textContentColor = DriverMuted,
        tonalElevation = 0.dp, shape = RoundedCornerShape(20.dp), title = { Text("Sair da conta?") },
        text = { Text("Os dados pendentes permanecem neste celular. O envio em segundo plano fica suspenso até você entrar novamente. Pause a coleta antes de sair.") },
        confirmButton = { TextButton(enabled = !busy, modifier = Modifier.heightIn(min = 48.dp), colors = ButtonDefaults.textButtonColors(contentColor = DriverNavy), onClick = { confirmLogout = false; onLogout() }) { Text("Sair da conta") } },
        dismissButton = { TextButton(enabled = !busy, modifier = Modifier.heightIn(min = 48.dp), colors = ButtonDefaults.textButtonColors(contentColor = DriverTeal), onClick = { confirmLogout = false }) { Text("Continuar conectado") } })
}

@Composable
private fun AccountCard(content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}
