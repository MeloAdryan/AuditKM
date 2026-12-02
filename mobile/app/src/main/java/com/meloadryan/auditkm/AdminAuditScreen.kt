package com.meloadryan.auditkm

import androidx.activity.compose.BackHandler
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.TextStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal val AdminNavy = Color(0xFF102B49)
internal val AdminTeal = Color(0xFF087A72)
private val AdminMuted = Color(0xFF526278)
private val AdminAmber = Color(0xFFA4560C)
private val AdminRed = Color(0xFFAB2626)

private enum class AdminPage(val label: String) {
    HOME("Painel"), TRIPS("Viagens"), REPORTS("Relatórios de Auditoria"),
    REFERENCES("Rotas de referência"), PLACES("Locais"), VEHICLES("Veículos"), DRIVERS("Motoristas")
}

internal fun JSONArray.auditObjects(): List<JSONObject> = List(length()) { getJSONObject(it) }
internal fun JSONObject.auditText(key: String): String =
    if (isNull(key)) "Não informado" else optString(key).ifBlank { "Não informado" }
internal fun JSONObject.auditNumber(key: String): Double? =
    if (isNull(key)) null else optDouble(key).takeIf { it.isFinite() }
internal fun auditKm(value: Double?): String = value?.let {
    String.format(Locale.forLanguageTag("pt-BR"), "%,.1f km", it)
} ?: "Não disponível"
internal fun auditTime(value: String?): String = runCatching {
    Instant.parse(value).atZone(ZoneId.of("America/Sao_Paulo"))
        .format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))
}.getOrDefault("Não registrado")
internal fun auditDuration(seconds: Long): String {
    val minutes = seconds.coerceAtLeast(0) / 60
    return if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"
}

private fun comparisonLabel(report: JSONObject?): String {
    val comparison = report?.optJSONObject("snapshot")?.optJSONObject("comparison")
        ?: return "Sem relatório"
    if (comparison.optString("status") != "COMPARED") return "Sem comparação"
    val points = comparison.optJSONArray("outbound_points")?.auditObjects().orEmpty()
    return when {
        points.any { it.optString("assessment") == "POSSIBLE_DEVIATION" } -> "Possível divergência"
        points.isEmpty() || points.any { it.optString("assessment") == "INDETERMINATE" } -> "Dados parciais"
        else -> "Dentro da tolerância"
    }
}

@Composable
internal fun AdminAuditScreen(session: DriverSession, onLogout: (String) -> Unit) {
    MaterialTheme(colorScheme = lightColorScheme(
        primary = AdminNavy,
        secondary = AdminTeal,
        background = Color(0xFFF3F6FA),
        surface = Color.White,
        onPrimary = Color.White,
        onSurface = AdminNavy,
        onBackground = AdminNavy
    ), shapes = Shapes(
        small = RoundedCornerShape(12.dp),
        medium = RoundedCornerShape(16.dp),
        large = RoundedCornerShape(22.dp)
    ), typography = Typography(
        bodyLarge = TextStyle(fontSize = 17.sp, lineHeight = 25.sp),
        bodyMedium = TextStyle(fontSize = 16.sp, lineHeight = 23.sp),
        bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 19.sp),
        labelLarge = TextStyle(fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold)
    )) {
        AdminAuditContent(session, onLogout)
    }
}

@Composable
private fun AdminAuditContent(session: DriverSession, onLogout: (String) -> Unit) {
    val activity = LocalContext.current as? ComponentActivity
    DisposableEffect(activity) {
        activity?.enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(0xFFF3F6FA.toInt(), 0xFF102B49.toInt()),
            navigationBarStyle = SystemBarStyle.light(0xFFF3F6FA.toInt(), 0xFF102B49.toInt())
        )
        onDispose {
            activity?.enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(0xFF102B49.toInt()),
                navigationBarStyle = SystemBarStyle.light(0xFFF3F6FA.toInt(), 0xFF102B49.toInt())
            )
        }
    }
    var page by rememberSaveable { mutableStateOf(AdminPage.REPORTS.name) }
    var tripId by rememberSaveable { mutableStateOf<Int?>(null) }
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    var compact by rememberSaveable { mutableStateOf(false) }
    var signingOut by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val current = AdminPage.valueOf(page)
    fun navigate(destination: AdminPage) { page = destination.name; tripId = null; menuOpen = false }
    fun logout() {
        if (signingOut) return
        signingOut = true
        scope.launch {
            val message = withContext(Dispatchers.IO) {
                synchronized(session) {
                    var notice = ""
                    try {
                        session.authenticatedRequest("/api/auth/logout/") { JSONObject().put("refresh", session.refreshToken) }
                    } catch (_: Exception) {
                        notice = "Sessão encerrada no aparelho. O servidor não confirmou a saída."
                    } finally {
                        session.closed = true
                        activity?.let { FinishSyncJobService.cancel(it) }
                        session.sessionStore?.clear()
                    }
                    notice
                }
            }
            onLogout(message)
        }
    }
    BackHandler(enabled = menuOpen || tripId != null) { if (menuOpen) menuOpen = false else tripId = null }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFFF3F6FA)).safeDrawingPadding()) {
        val wide = maxWidth >= 900.dp
        Row(Modifier.fillMaxSize()) {
            if (wide) AdminMenu(session, current, compact, signingOut, { compact = !compact }, ::navigate, ::logout)
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Row(Modifier.fillMaxWidth().background(AdminNavy).padding(horizontal = 8.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (!wide) TextButton(onClick = { menuOpen = true }) { Text("☰ Menu", color = Color(0xFF57DDC9)) }
                    Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                        Text("AuditKm", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Text(session.username, color = Color(0xFFBED0E1), fontSize = 12.sp)
                    }
                }
                val selectedTrip = tripId
                if (selectedTrip != null) {
                    key(selectedTrip) { AdminReport(session, selectedTrip) { tripId = null } }
                } else {
                    key(current) { AdminRecords(session, current) { tripId = it } }
                }
            }
        }
        if (!wide && menuOpen) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .45f))) {
                TextButton(onClick = { menuOpen = false }, modifier = Modifier.align(Alignment.TopEnd)) {
                    Text("Fechar", color = Color.White)
                }
                AdminMenu(session, current, false, signingOut, { menuOpen = false }, ::navigate, ::logout, overlay = true)
            }
        }
    }
}

@Composable
private fun AdminMenu(
    session: DriverSession, selected: AdminPage, compact: Boolean, signingOut: Boolean,
    onToggle: () -> Unit, onNavigate: (AdminPage) -> Unit, onLogout: () -> Unit,
    overlay: Boolean = false
) {
    Surface(Modifier.width(if (compact) 116.dp else 286.dp).fillMaxHeight(), color = AdminNavy, contentColor = Color.White) {
        LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                Text(if (compact) "AKm" else "AuditKm", fontSize = 27.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 18.dp))
                TextButton(onClick = onToggle) { Text(if (overlay) "Fechar menu" else if (compact) "Expandir" else "Recolher menu", color = Color(0xFF57DDC9)) }
            }
            items(AdminPage.entries) { page ->
                TextButton(
                    onClick = { onNavigate(page) }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.textButtonColors(
                        containerColor = if (selected == page) Color(0xFF17485D) else Color.Transparent, contentColor = Color.White
                    )
                ) {
                    Text(if (compact && page == AdminPage.REPORTS) "Auditoria" else if (compact && page == AdminPage.REFERENCES) "Rotas" else page.label,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), fontSize = 16.sp, fontWeight = if (selected == page) FontWeight.Bold else FontWeight.Normal)
                }
            }
            item {
                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp), color = Color(0xFF35516A))
                if (!compact) { Text(session.username); Text(if (session.role == "MANAGER") "Gestor" else "Administrador", fontSize = 12.sp) }
                TextButton(enabled = !signingOut, onClick = onLogout) { Text(if (signingOut) "Saindo…" else "Sair", color = Color.White) }
            }
        }
    }
}

@Composable
internal fun AdminCard(content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White, contentColor = AdminNavy),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFDCE5EF))) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

private data class AdminRow(val record: JSONObject, val report: JSONObject?, val reference: JSONObject? = null)

@Composable
private fun AdminRecords(session: DriverSession, destination: AdminPage, onSelect: (Int) -> Unit) {
    var rows by remember { mutableStateOf<List<AdminRow>>(emptyList()) }
    var page by rememberSaveable { mutableIntStateOf(1) }
    var revision by remember { mutableIntStateOf(0) }
    var next by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("Todas") }
    var vehicleFilter by rememberSaveable { mutableStateOf("Todos os veículos") }
    var driverFilter by rememberSaveable { mutableStateOf("Todos os motoristas") }
    var period by rememberSaveable { mutableStateOf("Todo o período") }
    var filtersOpen by rememberSaveable { mutableStateOf(false) }
    var editor by remember { mutableStateOf<JSONObject?>(null) }
    var planning by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    val entity = when (destination) {
        AdminPage.PLACES -> "places"
        AdminPage.VEHICLES -> "vehicles"
        AdminPage.DRIVERS -> "drivers"
        else -> null
    }
    val mayEdit = entity != null && (entity != "drivers" || session.role == "ADMIN")
    val editing = editor
    if (editing != null && entity != null) {
        AdminEntityForm(session, entity, editing, onBack = { editor = null }, onSaved = { editor = null; query = ""; page = 1; notice = "Cadastro salvo."; revision += 1 })
        return
    }
    if (planning) {
        AdminPlanningForm(session, onBack = { planning = false }, onSaved = { planning = false; query = ""; page = 1; notice = "Viagem planejada."; revision += 1 })
        return
    }
    val isReport = destination == AdminPage.REPORTS
    val isTrip = destination in setOf(AdminPage.HOME, AdminPage.TRIPS, AdminPage.REFERENCES, AdminPage.REPORTS)
    LaunchedEffect(session, destination, page, revision, if (destination == AdminPage.DRIVERS) query else "") {
        rows = emptyList(); next = false; error = ""; loading = true
        if (destination == AdminPage.DRIVERS && session.role != "ADMIN" && query.trim().length < 2) { loading = false; return@LaunchedEffect }
        try {
            if (destination == AdminPage.DRIVERS) delay(300)
            val result = withContext(Dispatchers.IO) {
                synchronized(session) {
                    val path = when (destination) {
                        AdminPage.PLACES -> "/api/places/?page=$page"
                        AdminPage.VEHICLES -> "/api/vehicles/?page=$page"
                        AdminPage.DRIVERS -> if (session.role == "ADMIN") {
                            "/api/auth/drivers/?page=$page&search=" + java.net.URLEncoder.encode(query.trim(), "UTF-8")
                        } else "/api/trips/planning-options/?kind=drivers&q=" + java.net.URLEncoder.encode(query.trim(), "UTF-8")
                        else -> "/api/trips/?page=$page"
                    }
                    val data = session.authenticatedRequest(path)
                    val records = data.getJSONArray("results").auditObjects().filter { !isReport || it.optString("status") == "COMPLETED" }
                    val loaded = records.mapNotNull { record ->
                        var report: JSONObject? = null
                        var reference: JSONObject? = null
                        if (isReport) {
                            val id = record.getInt("id")
                            val history = session.authenticatedRequest("/api/trips/$id/audit-reports/")
                            val latest = history.getJSONArray("results").optJSONObject(0)
                            if (latest != null) report = session.authenticatedRequest("/api/trips/$id/audit-reports/${latest.getInt("version")}/")
                        }
                        if (destination == AdminPage.REFERENCES) {
                            reference = try {
                                session.authenticatedRequest("/api/trips/${record.getInt("id")}/route-reference/")
                            } catch (failure: ApiFailure) {
                                if (failure.status != 404) throw failure
                                return@mapNotNull null
                            }
                        }
                        AdminRow(record, report, reference)
                    }
                    loaded to !data.isNull("next")
                }
            }
            rows = result.first; next = result.second
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (failure: Exception) { error = failure.message ?: "Não foi possível carregar os dados."
        } finally { loading = false }
    }
    val visible = rows.filter { row ->
        val record = row.record
        val text = listOf("id", "origin", "destination", "driver_username", "vehicle_plate", "name", "address", "plate", "label", "username", "first_name", "last_name", "email").joinToString(" ") { record.optString(it) }
        val finished = runCatching { Instant.parse(record.getString("ended_at")) }.getOrNull()
        val inPeriod = period == "Todo o período" || (finished != null &&
            !finished.isBefore(Instant.now().minus(Duration.ofDays(30))))
        text.contains(query, ignoreCase = true) && (!isReport || (
            (filter == "Todas" || comparisonLabel(row.report) == filter) &&
                (vehicleFilter == "Todos os veículos" || record.optString("vehicle_plate") == vehicleFilter) &&
                (driverFilter == "Todos os motoristas" || record.optString("driver_username") == driverFilter) && inPeriod
            ))
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text(destination.label, fontSize = 27.sp, fontWeight = FontWeight.Bold, color = AdminNavy)
            Text(when (destination) {
                AdminPage.HOME -> "Resumo das viagens carregadas."
                AdminPage.TRIPS -> "Planejamento, execução e histórico da frota."
                AdminPage.REPORTS -> "Percursos, evidências e comparação de rotas."
                AdminPage.REFERENCES -> "Referências aprovadas para os percursos cadastrados."
                AdminPage.PLACES -> "Origens e destinos disponíveis para planejamento."
                AdminPage.VEHICLES -> "Veículos cadastrados na frota."
                AdminPage.DRIVERS -> "Encontre um motorista pelo nome ou usuário."
            }, color = AdminMuted)
        }
        if (notice.isNotBlank()) item { Text(notice, color = AdminTeal) }
        if (mayEdit) item {
            Button(onClick = { editor = JSONObject() }, modifier = Modifier.fillMaxWidth()) { Text("Novo cadastro") }
        }
        if (destination == AdminPage.HOME || destination == AdminPage.TRIPS) item {
            Button(onClick = { planning = true }, modifier = Modifier.fillMaxWidth()) { Text("Planejar viagem") }
        }
        if (destination == AdminPage.HOME) item {
            val activeCount = rows.count { it.record.optString("status") == "IN_PROGRESS" }
            val completedCount = rows.count { it.record.optString("status") == "COMPLETED" }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(1f)) { AdminCard {
                    Text("Em andamento", color = AdminMuted, fontSize = 13.sp)
                    Text(activeCount.toString(), fontSize = 30.sp, fontWeight = FontWeight.Bold)
                } }
                Box(Modifier.weight(1f)) { AdminCard {
                    Text("Concluídas", color = AdminMuted, fontSize = 13.sp)
                    Text(completedCount.toString(), fontSize = 30.sp, fontWeight = FontWeight.Bold)
                } }
            }
            Text("Indicadores da página $page", color = AdminMuted, fontSize = 12.sp)
        }
        if (isReport) item {
            AdminCard {
                Text("Viagens concluídas nesta página", color = AdminMuted)
                Text(rows.size.toString(), fontSize = 30.sp, fontWeight = FontWeight.Bold)
                Text("${rows.count { comparisonLabel(it.report) == "Possível divergência" }} com possível divergência")
                Text("Página $page · indicadores dos registros carregados", fontSize = 12.sp, color = AdminMuted)
            }
        }
        item {
            OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                shape = RoundedCornerShape(14.dp),
                label = { Text(if (destination == AdminPage.DRIVERS) "Buscar motorista · mínimo de 2 letras" else "Buscar nesta página") })
            if (destination == AdminPage.DRIVERS) Text("Até 15 motoristas ativos por busca.", color = AdminMuted)
        }
        if (isReport) item {
            OutlinedButton(onClick = { filtersOpen = !filtersOpen }, modifier = Modifier.fillMaxWidth()) {
                Text(if (filtersOpen) "Recolher filtros ▴" else "Filtrar relatórios ▾")
            }
            if (filtersOpen) AdminCard {
            AdminSelection(period, listOf("Todo o período", "Últimos 30 dias")) { period = it }
            AdminSelection(vehicleFilter, listOf("Todos os veículos") + rows.map { it.record.auditText("vehicle_plate") }.distinct()) {
                vehicleFilter = it
            }
            AdminSelection(driverFilter, listOf("Todos os motoristas") + rows.map { it.record.auditText("driver_username") }.distinct()) {
                driverFilter = it
            }
            var expanded by remember { mutableStateOf(false) }
            Box {
                OutlinedButton(onClick = { expanded = true }) { Text("Classificação · $filter") }
                DropdownMenu(expanded, { expanded = false }) {
                    listOf("Todas", "Dentro da tolerância", "Possível divergência", "Dados parciais", "Sem comparação", "Sem relatório").forEach {
                        DropdownMenuItem(text = { Text(it) }, onClick = { filter = it; expanded = false })
                    }
                }
            }
            TextButton(onClick = {
                filter = "Todas"
                vehicleFilter = "Todos os veículos"
                driverFilter = "Todos os motoristas"
                period = "Todo o período"
            }) { Text("Limpar filtros") }
            }
            AdminCsvExport(visible.map { row ->
                listOf(row.record.getInt("id").toString(), row.record.auditText("origin"), row.record.auditText("destination"),
                    row.record.auditText("driver_username"), row.record.auditText("vehicle_plate"), comparisonLabel(row.report))
            }, enabled = !loading)
        }
        item { OutlinedButton(enabled = !loading, onClick = { revision += 1 }) { Text("Atualizar") } }
        if (loading) item { CircularProgressIndicator(color = AdminTeal) }
        if (error.isNotBlank()) item { Text(error, color = AdminRed) }
        if (!loading && visible.isEmpty() && error.isBlank()) item { AdminCard {
            Text(when (destination) {
                AdminPage.REFERENCES -> "Nenhuma referência aprovada nesta seleção"
                AdminPage.PLACES -> "Nenhum local cadastrado nesta página"
                AdminPage.DRIVERS -> if (query.trim().length < 2) "Busque um motorista" else "Nenhum motorista encontrado"
                else -> "Nenhum resultado nesta seleção"
            }, fontWeight = FontWeight.Bold)
            Text(when (destination) {
                AdminPage.REFERENCES -> "A comparação fica disponível depois da aprovação de uma rota com origem e destino cadastrados."
                AdminPage.PLACES -> "Os locais identificam a origem e o destino das novas viagens."
                AdminPage.DRIVERS -> "Digite pelo menos duas letras do nome ou usuário."
                else -> "Revise a busca e os filtros, atualize ou consulte a próxima página."
            }, color = AdminMuted)
        } }
        items(visible, key = { it.record.getInt("id") }) { row ->
            AdminCard {
                val record = row.record
                if (isTrip) {
                    Text("Viagem #${record.getInt("id")}", fontWeight = FontWeight.Bold)
                    if (!isReport) AdminBadge(when (record.optString("status")) {
                        "COMPLETED" -> "Concluída"
                        "IN_PROGRESS" -> "Em andamento"
                        "PLANNED" -> "Planejada"
                        else -> record.auditText("status")
                    })
                    Text("${record.auditText("origin")} → ${record.auditText("destination")}", fontWeight = FontWeight.SemiBold)
                    Text("${record.auditText("driver_username")} · ${record.auditText("vehicle_plate")}", color = AdminMuted)
                    Text(auditKm(record.auditNumber("traveled_km")))
                    row.reference?.let { Text("Referência aprovada #${it.optInt("id")}", color = AdminTeal) }
                    if (isReport) { AdminBadge(comparisonLabel(row.report)); Text(auditTime(record.optString("ended_at"))) }
                    if (record.optString("status") == "COMPLETED") OutlinedButton(onClick = { onSelect(record.getInt("id")) }) { Text("Abrir relatório") }
                } else when (destination) {
                    AdminPage.PLACES -> { Text(record.auditText("name"), fontWeight = FontWeight.Bold); Text(record.auditText("address")) }
                    AdminPage.VEHICLES -> { Text(record.auditText("plate"), fontWeight = FontWeight.Bold); Text("${record.auditText("brand")} ${record.auditText("model")}") }
                    else -> Text(record.optString("username").ifBlank { record.auditText("label") })
                }
                if (mayEdit) OutlinedButton(onClick = { editor = record }) { Text("Editar") }
            }
        }
        if (destination != AdminPage.DRIVERS || session.role == "ADMIN") item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(enabled = page > 1 && !loading, onClick = { page -= 1 }) { Text("Anterior") }
                Text("Página $page", modifier = Modifier.padding(top = 10.dp))
                TextButton(enabled = next && !loading && error.isBlank(), onClick = { page += 1 }) { Text("Próxima") }
            }
        }
    }
}

@Composable
private fun AdminSelection(selected: String, choices: List<String>, onChange: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }) { Text(selected) }
        DropdownMenu(expanded, { expanded = false }) {
            choices.forEach { choice ->
                DropdownMenuItem(text = { Text(choice) }, onClick = { expanded = false; onChange(choice) })
            }
        }
    }
}

@Composable
private fun AdminBadge(label: String) {
    val colors = when (label) {
        "Possível divergência" -> Color(0xFFFFE3E3) to AdminRed
        "Dados parciais", "Sem relatório" -> Color(0xFFFFF0CC) to AdminAmber
        "Sem comparação", "Planejada" -> Color(0xFFE8EDF3) to AdminMuted
        else -> Color(0xFFE1F3F0) to AdminTeal
    }
    Surface(color = colors.first, shape = RoundedCornerShape(20.dp)) {
        Text(label, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp), color = colors.second, fontSize = 13.sp)
    }
}

@Composable
private fun AdminReport(session: DriverSession, tripId: Int, onBack: () -> Unit) {
    var report by remember { mutableStateOf<JSONObject?>(null) }
    var versions by remember { mutableStateOf<List<Int>>(emptyList()) }
    var version by rememberSaveable { mutableStateOf<Int?>(null) }
    var historyPage by rememberSaveable { mutableIntStateOf(1) }
    var nextHistory by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var referenceNotice by rememberSaveable { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(session, tripId, historyPage, revision, version) {
        loading = true; error = ""; report = null
        try {
            val result = withContext(Dispatchers.IO) {
                synchronized(session) {
                    val history = session.authenticatedRequest("/api/trips/$tripId/audit-reports/?page=$historyPage")
                    val available = history.getJSONArray("results").auditObjects().map { it.getInt("version") }
                    val selected = version ?: available.firstOrNull()
                    val detail = selected?.let { session.authenticatedRequest("/api/trips/$tripId/audit-reports/$it/") }
                    Triple(available, !history.isNull("next"), detail)
                }
            }
            versions = result.first; nextHistory = result.second; report = result.third
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (failure: Exception) { error = failure.message ?: "Não foi possível abrir o relatório."
        } finally { loading = false }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { TextButton(onClick = onBack) { Text("‹ Relatórios de Auditoria", color = AdminTeal) } }
        item {
            var expanded by remember { mutableStateOf(false) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = !loading && !saving, onClick = { revision += 1 }) { Text("Atualizar") }
                Box {
                    OutlinedButton(enabled = versions.isNotEmpty() && !loading && !saving, onClick = { expanded = true }) {
                        Text("Versão ${report?.optInt("version") ?: "—"}")
                    }
                    DropdownMenu(expanded, { expanded = false }) {
                        versions.forEach { entry -> DropdownMenuItem(text = { Text("Versão $entry") }, onClick = { version = entry; expanded = false }) }
                    }
                }
            }
        }
        if (historyPage > 1 || nextHistory) item {
            Row {
                TextButton(enabled = historyPage > 1 && !loading, onClick = { version = null; historyPage -= 1 }) { Text("Versões recentes") }
                TextButton(enabled = nextHistory && !loading, onClick = { version = null; historyPage += 1 }) { Text("Versões anteriores") }
            }
        }
        if (loading || saving) item { CircularProgressIndicator(color = AdminTeal) }
        if (error.isNotBlank()) item { Text(error, color = AdminRed) }
        val current = report
        if (current != null) {
            val snapshot = current.getJSONObject("snapshot")
            val comparison = snapshot.optJSONObject("comparison") ?: JSONObject()
            val stops = snapshot.optJSONArray("stops")?.auditObjects().orEmpty()
            val gpsGaps = snapshot.optJSONArray("gps_gaps")?.auditObjects().orEmpty()
            item { AdminCard {
                Text("Viagem #$tripId", fontSize = 27.sp, fontWeight = FontWeight.Bold)
                AdminBadge(comparisonLabel(current))
                Text("${snapshot.auditText("origin")} → ${snapshot.auditText("destination")}", fontWeight = FontWeight.Bold)
                Text("Motorista · ${snapshot.auditText("driver")}")
                Text("Veículo · ${snapshot.auditText("vehicle_plate")}")
                Text("Concluída em ${auditTime(snapshot.optString("ended_at"))}")
                Text("Relatório gerado em ${auditTime(current.optString("generated_at"))}", color = AdminMuted)
                AdminPdfExport(session, current, tripId)
            } }
            if (current.optBoolean("has_new_points")) item { AdminCard { Text("Chegaram pontos novos. Gere outra versão para atualizar a análise.", color = AdminAmber) } }
            item { AdminMetrics(snapshot, comparison, stops) }
            item { AdminCard {
                Text("Mapa do percurso", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                if (snapshot.optBoolean("track_omitted")) Text("O percurso excede o limite desta versão do relatório.")
                Text("Pontos preservados nesta versão · ${snapshot.optJSONArray("track")?.length() ?: 0}", color = AdminMuted)
                AdminTrack(snapshot)
            } }
            item { AdminCard {
                Text("Linha do tempo", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                val progress = snapshot.optJSONObject("progress") ?: JSONObject()
                val events = listOf(
                    "Início da viagem" to snapshot.optString("started_at"), "Saída da origem" to progress.optString("departed_at"),
                    "Chegada ao destino" to progress.optString("arrived_at"), "Retorno à origem" to progress.optString("returned_at"),
                    "Viagem finalizada" to snapshot.optString("ended_at")
                ) + stops.map { "${stopLabel(it)} · ${auditDuration(it.optLong("duration_seconds"))}" to it.optString("started_at") } + gpsGaps.map { "Lacuna de registros GPS · ${auditDuration(it.optLong("duration_seconds"))}" to it.optString("started_at") }
                events.filter { runCatching { Instant.parse(it.second) }.isSuccess }.sortedBy { Instant.parse(it.second) }.forEach { (label, time) ->
                    Text(auditTime(time), color = AdminTeal); Text(label); HorizontalDivider()
                }
                Text("Horários de Brasília", color = AdminMuted, fontSize = 12.sp)
            } }
            item { AdminCard {
                Text("Comparação com a referência", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                if (comparison.optString("status") == "COMPARED") {
                    Text("Referência #${comparison.optInt("reference_id")} · comparação da ida")
                    Text("Tolerância · ${comparison.auditNumber("deviation_tolerance_m")?.toInt()} m")
                    Text("GPS menos hodômetro · ${auditKm(comparison.auditNumber("km_difference"))}")
                    val count = comparison.optJSONArray("outbound_points")?.auditObjects()?.count { it.optString("assessment") == "POSSIBLE_DEVIATION" } ?: 0
                    Text("$count pontos com possível divergência.")
                } else Text(comparisonExplanation(comparison.optString("status")))
            } }
            item { AdminCard {
                Text("Evidências do hodômetro", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                AdminPhoto(session, tripId, current.getInt("version"), "start", "Foto inicial")
                AdminPhoto(session, tripId, current.getInt("version"), "end", "Foto final")
            } }
            item { AdminCard {
                Text("Paradas e permanências", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text("Pelo menos 10 min, precisão até 40 m, raio de 40 m e intervalo máximo de 60 s entre amostras. A parada não encerra a viagem.", color = AdminMuted)
                if (stops.isEmpty()) Text("Nenhuma permanência registrada nesta versão.")
                stops.forEachIndexed { index, stop ->
                    Text("${index + 1} · ${stopLabel(stop)}", fontWeight = FontWeight.Bold)
                    Text("${auditTime(stop.optString("started_at"))} – ${auditTime(stop.optString("ended_at"))}")
                    Text(auditDuration(stop.optLong("duration_seconds")), color = AdminAmber)
                }
            } }
            item { AdminCard {
                Text("Lacunas de registros GPS", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text("Intervalos sem pontos recebidos. A causa não é determinada e esses intervalos não confirmam parada.", color = AdminMuted)
                if (!snapshot.has("gps_gaps")) Text("Versão anterior a esta análise. Gere uma nova versão do relatório.")
                else if (gpsGaps.isEmpty()) Text("Nenhum intervalo superior a 60 segundos nesta versão.")
                gpsGaps.forEachIndexed { index, gap ->
                    Text("${index + 1} · ${auditDuration(gap.optLong("duration_seconds"))}", fontWeight = FontWeight.Bold)
                    Text("${auditTime(gap.optString("started_at"))} – ${auditTime(gap.optString("ended_at"))}")
                    Text(when (gap.optString("kind")) {
                        "BEFORE_FIRST_POINT" -> "Antes do primeiro ponto"
                        "AFTER_LAST_POINT" -> "Depois do último ponto"
                        "NO_POINTS" -> "Viagem sem pontos recebidos"
                        else -> "Entre dois registros"
                    }, color = AdminMuted)
                }
            } }
            item { AdminCard {
                Text("Qualidade dos dados", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text("Pontos recebidos · ${current.optInt("received_points")}")
                val track = snapshot.optJSONArray("track")?.auditObjects().orEmpty()
                val accuracy = track.mapNotNull { it.auditNumber("accuracy_m") }.sorted()
                if (track.isNotEmpty()) Text("Pontos com precisão até 30 m · ${100 * accuracy.count { it <= 30 } / track.size}%")
                if (accuracy.isNotEmpty()) {
                    val middle = accuracy.size / 2
                    val median = if (accuracy.size % 2 == 0) (accuracy[middle - 1] + accuracy[middle]) / 2 else accuracy[middle]
                    Text("Precisão mediana · ${String.format(Locale.forLanguageTag("pt-BR"), "%.1f", median)} m")
                }
                if (snapshot.has("gps_gaps")) {
                    Text("Lacunas superiores a 60 s · ${gpsGaps.size}")
                    Text("Tempo nos intervalos sem registros · ${auditDuration(gpsGaps.sumOf { it.optLong("duration_seconds") })}")
                } else Text("Análise de lacunas disponível ao gerar nova versão.")
                Text("Pontos ainda no celular · desconhecido")
            } }
        } else if (!loading && error.isBlank()) item { Text("Nenhum relatório gerado. Gere a primeira versão abaixo.") }
        item { AdminCard {
            Text("Rota de referência", fontWeight = FontWeight.Bold)
            Text("A aprovação registra a ida observada como base para comparar novas viagens do mesmo percurso.")
            Button(enabled = !saving && !loading, onClick = {
                saving = true; error = ""
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { synchronized(session) {
                            session.authenticatedRequest("/api/trips/$tripId/route-reference/") { JSONObject() }
                        } }
                        revision += 1
                        referenceNotice = "Referência aprovada. Gere outra versão do relatório para atualizar a comparação."
                    } catch (cancelled: CancellationException) { throw cancelled
                    } catch (failure: Exception) { error = failure.message ?: "Não foi possível aprovar a referência."
                    } finally { saving = false }
                }
            }) { Text("Aprovar ida como referência") }
            if (referenceNotice.isNotBlank()) Text(referenceNotice, color = AdminTeal)
        } }
        item { AdminCard {
            Text("Justificativa do gestor", fontWeight = FontWeight.Bold)
            report?.optString("justification")?.takeIf { it.isNotBlank() }?.let { Text(it) }
            OutlinedTextField(note, { if (it.length <= 2000) note = it }, modifier = Modifier.fillMaxWidth(), enabled = !saving, label = { Text("Observação para uma nova versão") })
            Button(enabled = !saving && !loading, colors = ButtonDefaults.buttonColors(containerColor = AdminNavy), onClick = {
                saving = true; error = ""
                scope.launch {
                    try {
                        val result = withContext(Dispatchers.IO) { synchronized(session) {
                            session.authenticatedRequest("/api/trips/$tripId/audit-reports/") { JSONObject().put("justification", note) }
                        } }
                        note = ""; historyPage = 1; version = result.getInt("version"); revision += 1
                    } catch (cancelled: CancellationException) { throw cancelled
                    } catch (failure: Exception) { error = failure.message ?: "Não foi possível gerar o relatório."
                    } finally { saving = false }
                }
            }) { Text("Gerar versão do relatório") }
        } }
    }
}

private fun comparisonExplanation(status: String): String = when (status) {
    "NO_REFERENCE" -> "Nenhuma rota de referência aprovada para este percurso."
    "NO_PLACE_REFERENCE" -> "Esta versão precisa de origem e destino cadastrados para comparar o percurso."
    "NO_OBSERVED_OUTBOUND" -> "Os pontos disponíveis ainda não permitem comparar a ida."
    "INSUFFICIENT_REFERENCE" -> "A rota de referência ainda não tem pontos suficientes para a comparação."
    "TRACK_TOO_LARGE" -> "O percurso excede o limite de análise desta versão."
    else -> "Comparação indisponível nesta versão. Situação · $status"
}

private fun stopLabel(stop: JSONObject): String = when (stop.optString("place")) {
    "origin" -> "Permanência na origem"
    "destination" -> "Permanência no destino"
    else -> "Ponto de parada"
}

@Composable
private fun AdminMetrics(snapshot: JSONObject, comparison: JSONObject, stops: List<JSONObject>) {
    val duration = runCatching { Duration.between(Instant.parse(snapshot.getString("started_at")), Instant.parse(snapshot.getString("ended_at"))).seconds }.getOrNull()
    val metrics = listOf("Distância pelo hodômetro" to auditKm(snapshot.auditNumber("odometer_km")),
        "Distância GPS" to auditKm(comparison.auditNumber("gps_km")),
        "Duração registrada" to (duration?.let(::auditDuration) ?: "Não disponível"),
        "Paradas e permanências" to "${stops.size} · ${auditDuration(stops.sumOf { it.optLong("duration_seconds") })}")
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        metrics.chunked(2).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { (label, value) -> Box(Modifier.weight(1f)) { AdminCard {
                Text(label, color = AdminMuted, fontSize = 13.sp); Text(value, fontSize = 23.sp, fontWeight = FontWeight.Bold)
            } } }
        } }
        if (duration != null && duration >= 86_400) {
            Text("O intervalo entre início e finalização ultrapassa 24 horas. Consulte a linha do tempo e os intervalos sem pontos para revisar os registros.",
                color = AdminAmber, fontSize = 13.sp)
        }
    }
}

internal data class AuditPosition(val latitude: Double, val longitude: Double, val timestamp: Instant?)
internal fun JSONObject.position(): AuditPosition? {
    val lat = auditNumber("latitude") ?: return null
    val lon = auditNumber("longitude") ?: return null
    if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
    return AuditPosition(lat, lon, runCatching { Instant.parse(optString("recorded_at")) }.getOrNull())
}

@Composable
private fun AdminTrack(snapshot: JSONObject) {
    val comparison = snapshot.optJSONObject("comparison")
    val track = remember(snapshot) { snapshot.optJSONArray("track")?.auditObjects().orEmpty().mapNotNull { it.position() } }
    val stops = remember(snapshot) { snapshot.optJSONArray("stops")?.auditObjects().orEmpty().mapNotNull { it.position() } }
    val reference = remember(snapshot) {
        val segments = comparison?.optJSONArray("reference_segments") ?: JSONArray()
        List(segments.length()) { segments.getJSONArray(it).auditObjects().mapNotNull { point -> point.position() } }
    }
    val divergent = remember(snapshot) {
        comparison?.optJSONArray("outbound_points")?.auditObjects().orEmpty().filter { it.optString("assessment") == "POSSIBLE_DEVIATION" }.mapNotNull { it.position() }
    }
    var showStops by remember { mutableStateOf(true) }
    var showReference by remember { mutableStateOf(true) }
    var showDivergent by remember { mutableStateOf(true) }
    var playing by remember { mutableStateOf(false) }
    var cursor by remember(snapshot) { mutableIntStateOf(track.lastIndex.coerceAtLeast(0)) }
    LaunchedEffect(playing, snapshot) {
        if (playing) {
            if (cursor >= track.lastIndex) cursor = 0
            while (cursor < track.lastIndex) { delay(120); cursor = (cursor + (track.size / 180).coerceAtLeast(1)).coerceAtMost(track.lastIndex) }
            playing = false
        }
    }
    if (track.isEmpty()) { Text("Esta versão não possui coordenadas para exibir."); return }
    OutlinedButton(onClick = { playing = !playing }) { Text(if (playing) "Pausar percurso" else "Reproduzir percurso") }
    AdminLayer("Paradas e permanências", showStops) { showStops = it }
    if (reference.isNotEmpty()) AdminLayer("Rota de referência", showReference) { showReference = it }
    if (divergent.isNotEmpty()) AdminLayer("Pontos divergentes", showDivergent) { showDivergent = it }
    AdminStreetMap(
        track = track,
        stops = stops,
        reference = reference,
        divergent = divergent,
        cursor = cursor,
        showStops = showStops,
        showReference = showReference,
        showDivergent = showDivergent,
        stopLabels = snapshot.optJSONArray("stops")?.auditObjects().orEmpty().mapIndexed { index, stop ->
            "${index + 1} · ${stopLabel(stop)} · ${auditDuration(stop.optLong("duration_seconds"))}"
        }
    )
    if (track.size > 1) Slider(cursor.toFloat(), { playing = false; cursor = it.toInt() }, valueRange = 0f..track.lastIndex.toFloat())
    Text("Ponto ${cursor + 1} de ${track.size} · ${auditTime(track[cursor].timestamp?.toString())}", fontSize = 12.sp)
    Text("Verde · GPS. Azul tracejado · referência. Âmbar · paradas e possíveis divergências. O fundo do mapa precisa de internet. Intervalos acima de 60 s aparecem sem ligação.", fontSize = 12.sp, color = AdminMuted)
}

@Composable
private fun AdminLayer(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(checked, onChange); Text(label, fontSize = 13.sp) }
}
