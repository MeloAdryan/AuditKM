package com.meloadryan.auditkm

import androidx.activity.ComponentActivity
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

internal enum class DriverHistoryFilter(val title: String) { ALL("Todas"), WEEK("Esta semana"), PENDING("Com pendência") }

@Composable
internal fun DriverHistoryScreen(session: DriverSession, busy: Boolean, onOpen: (MobileTrip) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current.applicationContext
    val lifecycle = (LocalContext.current as? ComponentActivity)?.lifecycle
    var filterName by rememberSaveable(session.username) { mutableStateOf(DriverHistoryFilter.ALL.name) }
    var showInformation by rememberSaveable { mutableStateOf(false) }
    val filter = DriverHistoryFilter.valueOf(filterName)
    var records by remember(session.username) { mutableStateOf<List<DriverHistoryRecord>>(emptyList()) }
    var rows by remember(session.username) { mutableStateOf<List<DriverHistoryRow>>(emptyList()) }
    var nextPage by remember(session.username) { mutableStateOf<Int?>(null) }
    var fetchedAt by remember(session.username) { mutableStateOf<java.time.Instant?>(null) }
    var loading by remember { mutableStateOf(false) }
    var initial by remember { mutableStateOf(true) }
    var remoteAvailable by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf("") }
    var cacheWarning by remember { mutableStateOf("") }
    var revision by remember { mutableIntStateOf(0) }
    var requestedPage by remember { mutableIntStateOf(1) }
    var today by remember { mutableStateOf(LocalDate.now()) }
    var nowZone by remember { mutableStateOf(ZoneId.systemDefault()) }
    val latestRecords by rememberUpdatedState(records)

    LaunchedEffect(session.username, requestedPage, revision) {
        loading = true; error = ""
        try {
            if (initial) {
                try {
                    val cache = withContext(Dispatchers.IO) { DriverHistoryData.load(context, session.username) }
                    if (cache != null) { records = cache.entries; fetchedAt = cache.fetchedAt }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { cacheWarning = "Não foi possível ler o histórico salvo. Os pontos GPS e as finalizações continuam em suas filas." }
                initial = false
            }
            val page = withContext(Dispatchers.IO) { DriverHistoryData.page(context, session, requestedPage) }
            val combined = DriverHistoryData.merge(records, page.entries)
            records = combined; nextPage = page.nextPage; fetchedAt = page.fetchedAt; remoteAvailable = true
            try {
                withContext(Dispatchers.IO) { DriverHistoryData.save(context, session.username, page.copy(entries = combined)) }
                cacheWarning = ""
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { cacheWarning = "Histórico recebido, mas a cópia para consulta offline não foi atualizada." }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) {
            remoteAvailable = false
            error = "Não foi possível carregar a página. Os registros já carregados continuam disponíveis."
            if (failure is ApiFailure && failure.status in setOf(401, 403)) {
                records = emptyList(); rows = emptyList(); nextPage = null
                error = "Acesso não confirmado. Entre novamente para consultar o histórico."
            }
        } finally { loading = false }
    }
    var accessDenied by remember { mutableStateOf(false) }
    LaunchedEffect(session.username, records, lifecycle, error) {
        accessDenied = error.startsWith("Acesso não confirmado")
        suspend fun observe() {
            while (true) {
                nowZone = ZoneId.systemDefault(); today = LocalDate.now(nowZone)
                if (!accessDenied) {
                    try {
                        rows = withContext(Dispatchers.IO) { DriverHistoryData.localRows(context, session.username, latestRecords) }
                        localError = ""
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { localError = "Não foi possível atualizar as pendências locais. A situação anterior pode estar desatualizada." }
                }
                delay(10_000L)
            }
        }
        if (lifecycle != null) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { observe() } else observe()
    }
    val weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val filtered = rows.filter { row -> when (filter) {
        DriverHistoryFilter.ALL -> true
        DriverHistoryFilter.WEEK -> row.timestamp?.atZone(nowZone)?.toLocalDate()?.let { !it.isBefore(weekStart) && !it.isAfter(today) } == true
        DriverHistoryFilter.PENDING -> row.hasPending || row.readError
    } }.sortedWith(compareByDescending<DriverHistoryRow> { it.timestamp }.thenByDescending { it.record.trip.id })
    val groups = filtered.groupBy { it.timestamp?.atZone(nowZone)?.toLocalDate() }
    val formatter = DateTimeFormatter.ofPattern("dd/MM/yyyy")
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
        item {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DriverHistoryFilter.entries.forEach { choice ->
                    FilterChip(selected = filter == choice, onClick = { filterName = choice.name },
                        label = { Text(choice.title) }, shape = RoundedCornerShape(12.dp),
                        colors = FilterChipDefaults.filterChipColors(containerColor = Color.White,
                            labelColor = DriverMuted, selectedContainerColor = Color(0xFFDCEFE9), selectedLabelColor = DriverTeal),
                        modifier = Modifier.heightIn(min = 48.dp))
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Viagens", modifier = Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold, color = DriverNavy)
                TextButton(enabled = !loading && !busy, onClick = { requestedPage = 1; revision += 1 },
                    modifier = Modifier.heightIn(min = 48.dp)) { Text("Atualizar") }
            }
        }
        if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (error.isNotBlank()) item { Text(error, color = MaterialTheme.colorScheme.error) }
        if (localError.isNotBlank()) item { Text(localError, color = MaterialTheme.colorScheme.error) }
        if (cacheWarning.isNotBlank()) item { Text(cacheWarning, color = DriverMuted) }
        if (!remoteAvailable && !loading && !accessDenied) item {
            Text("Exibindo registros salvos no celular.", style = MaterialTheme.typography.labelLarge, color = DriverMuted)
        }
        if (!loading && filtered.isEmpty()) item {
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(when (filter) {
                        DriverHistoryFilter.ALL -> "Nenhuma viagem no histórico"
                        DriverHistoryFilter.WEEK -> "Nenhuma viagem nesta semana"
                        DriverHistoryFilter.PENDING -> "Nenhuma pendência encontrada"
                    }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = DriverNavy)
                    Text(if (filter == DriverHistoryFilter.ALL) "Atualize para consultar suas viagens." else
                        "O resultado considera os registros carregados. Consulte Todas para ver outras viagens.",
                        style = MaterialTheme.typography.bodyMedium, color = DriverMuted)
                }
            }
        }
        groups.forEach { (date, entries) ->
            item(key = "day-$date") {
                Text(when (date) { null -> "Sem data disponível"; today -> "Hoje"; today.minusDays(1) -> "Ontem"; else -> formatter.format(date) }, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = DriverNavy)
            }
            items(entries, key = { "trip-${it.record.trip.id}" }) { row ->
                val trip = row.record.trip
                Card(onClick = { onOpen(trip) }, enabled = !busy && !accessDenied, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Viagem #${trip.id} · ${when(trip.status) { "FINISH_PENDING" -> "Finalização salva no celular"; "CANCELLED" -> "Cancelada"; else -> "Finalizada" }}", color = DriverMuted)
                        Text("${trip.origin} → ${trip.destination}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = DriverNavy)
                        Text("Veículo ${trip.plate}", color = DriverMuted)
                        row.timestamp?.let { time -> Text("${when { trip.status == "CANCELLED" -> "Atualizada"; row.record.endedAt != null -> "Fim registrado"; else -> "Horário do aparelho" }}: ${DateTimeFormatter.ofPattern("HH:mm").withZone(nowZone).format(time)}", color = DriverMuted) }
                        val start = trip.startKm; val end = trip.endKm
                        if (start != null && end != null && end >= start) Text("${StartTripData.kilometers(end - start)} pelo hodômetro", color = DriverNavy)
                        Text(when {
                            row.readError -> "Pendências não conferidas. Abra para revisar."
                            row.finishPending -> "Confirmação da finalização pendente${if ((row.pendingPoints ?: 0) > 0) " · ${row.pendingPoints} pontos GPS" else ""}"
                            (row.pendingPoints ?: 0) > 0 -> "${row.pendingPoints} pontos GPS aguardando envio"
                            else -> "Sem pendências locais na última consulta"
                        }, color = if (row.hasPending || row.readError) Color(0xFF86551B) else DriverMuted)
                        Text(if (trip.status == "CANCELLED") "Ver detalhes" else "Ver comprovante", color = DriverTeal)
                    }
                }
            }
        }
        if (nextPage != null) item {
            OutlinedButton(enabled = !loading && !busy && !accessDenied, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), onClick = {
                val next = nextPage ?: return@OutlinedButton
                if (requestedPage == next) revision += 1 else requestedPage = next
            }) { Text(if (loading) "Carregando…" else "Carregar mais") }
        }
        if (nextPage != null) item { Text("Há outras páginas disponíveis. Os filtros consideram as viagens carregadas.",
            style = MaterialTheme.typography.bodySmall, color = DriverMuted) }
        item {
            TextButton(onClick = { showInformation = !showInformation }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (showInformation) "Ocultar informações" else "Sobre estes registros")
            }
            if (showInformation) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                fetchedAt?.let { timestamp -> Text("Última consulta: ${DateTimeFormatter.ofPattern("dd/MM HH:mm").withZone(nowZone).format(timestamp)}",
                    style = MaterialTheme.typography.bodySmall, color = DriverMuted) }
                Text("O histórico reúne viagens consultadas e registros disponíveis neste aparelho. A ausência de pendências locais não confirma a situação em outros aparelhos.",
                    style = MaterialTheme.typography.bodySmall, color = DriverMuted)
                if (rows.any { it.timestamp == null }) Text("Viagens sem data ficam em Todas e não entram no filtro Esta semana.",
                    style = MaterialTheme.typography.bodySmall, color = DriverMuted)
                if (!remoteAvailable) Text("Restabeleça a conexão e use Atualizar para consultar outras páginas.",
                    style = MaterialTheme.typography.bodySmall, color = DriverMuted)
            }
        }
    }
}
