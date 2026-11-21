package com.meloadryan.auditkm

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private data class AdminField(
    val key: String, val label: String, val required: Boolean = true,
    val choices: List<String> = emptyList(), val boolean: Boolean = false,
    val secret: Boolean = false, val default: String = ""
)

@Composable
internal fun AdminEntityForm(
    session: DriverSession, kind: String, record: JSONObject,
    onBack: () -> Unit, onSaved: () -> Unit
) {
    val editing = record.has("id")
    val fields = remember(kind, editing) {
        when (kind) {
            "places" -> listOf(
                AdminField("name", "Nome do local"), AdminField("address", "Endereço", required = false),
                AdminField("latitude", "Latitude, por exemplo -9.974"),
                AdminField("longitude", "Longitude, por exemplo -67.807"),
                AdminField("radius_m", "Raio da área em metros", default = "100"),
                AdminField("is_active", "Local ativo", boolean = true, default = "true")
            )
            "vehicles" -> listOf(
                AdminField("plate", "Placa"), AdminField("brand", "Marca"), AdminField("model", "Modelo"),
                AdminField("year", "Ano"), AdminField("color", "Cor", required = false),
                AdminField("status", "Estado do veículo", choices = listOf("ACTIVE", "MAINTENANCE", "INACTIVE"), default = "ACTIVE")
            ) + if (editing) emptyList() else listOf(AdminField("current_km", "Quilometragem atual"))
            else -> listOf(
                AdminField("username", "Usuário"), AdminField("first_name", "Nome", required = false),
                AdminField("last_name", "Sobrenome", required = false), AdminField("email", "E-mail", required = false),
                AdminField("password", if (editing) "Nova senha (opcional)" else "Senha", required = !editing, secret = true),
                AdminField("is_active", "Motorista ativo", boolean = true, default = "true")
            )
        }
    }
    val values = remember(kind, record) {
        mutableStateMapOf<String, String>().apply {
            fields.forEach { put(it.key, if (record.has(it.key) && !record.isNull(it.key)) record.get(it.key).toString() else it.default) }
        }
    }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            TextButton(enabled = !busy, onClick = onBack) { Text("‹ Voltar") }
            Text(if (editing) "Editar cadastro" else "Novo cadastro", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        }
        fields.forEach { field -> item(key = field.key) {
            if (field.boolean) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(field.label, modifier = Modifier.weight(1f))
                    Switch(values[field.key] == "true", onCheckedChange = { values[field.key] = it.toString() }, enabled = !busy)
                }
            } else if (field.choices.isNotEmpty()) {
                var expanded by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(enabled = !busy, onClick = { expanded = true }) { Text("${field.label} · ${vehicleStateLabel(values[field.key].orEmpty())}") }
                    DropdownMenu(expanded, { expanded = false }) {
                        field.choices.forEach { choice -> DropdownMenuItem(text = { Text(vehicleStateLabel(choice)) }, onClick = { values[field.key] = choice; expanded = false }) }
                    }
                }
            } else {
                OutlinedTextField(
                    value = values[field.key].orEmpty(), onValueChange = { values[field.key] = it },
                    enabled = !busy, label = { Text(field.label) }, singleLine = true,
                    shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth(),
                    visualTransformation = if (field.secret) PasswordVisualTransformation() else VisualTransformation.None
                )
            }
        } }
        if (error.isNotBlank()) item { Text(error, color = MaterialTheme.colorScheme.error) }
        item {
            Button(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                if (busy) return@Button
                val missing = fields.firstOrNull { it.required && values[it.key].isNullOrBlank() }
                if (missing != null) { error = "Preencha ${missing.label}."; return@Button }
                busy = true; error = ""
                scope.launch {
                    try {
                        val data = JSONObject()
                        fields.forEach { field ->
                            val value = values[field.key].orEmpty()
                            if (field.secret && editing && value.isBlank()) return@forEach
                            data.put(field.key, if (field.boolean) value == "true" else value)
                        }
                        withContext(Dispatchers.IO) { synchronized(session) {
                            val base = if (kind == "drivers") "/api/auth/drivers/" else "/api/$kind/"
                            val path = if (editing) "$base${record.getInt("id")}/" else base
                            session.authenticatedRequest(path, body = { data }, method = if (editing) "PATCH" else "POST")
                        } }
                        onSaved()
                    } catch (cancelled: CancellationException) { throw cancelled
                    } catch (failure: Exception) { error = failure.message ?: "Não foi possível salvar."
                    } finally { busy = false }
                }
            }) { Text(if (busy) "Salvando…" else "Salvar") }
        }
    }
}

@Composable
internal fun AdminPlanningForm(session: DriverSession, onBack: () -> Unit, onSaved: () -> Unit) {
    var driver by rememberSaveable { mutableStateOf<Int?>(null) }
    var vehicle by rememberSaveable { mutableStateOf<Int?>(null) }
    var origin by rememberSaveable { mutableStateOf<Int?>(null) }
    var destination by rememberSaveable { mutableStateOf<Int?>(null) }
    var notes by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { TextButton(enabled = !busy, onClick = onBack) { Text("‹ Voltar às viagens") }; Text("Planejar viagem", fontSize = 26.sp, fontWeight = FontWeight.Bold) }
        item { PlanningPicker(session, "drivers", "Motorista", busy) { driver = it } }
        item { PlanningPicker(session, "vehicles", "Veículo", busy) { vehicle = it } }
        item { PlanningPicker(session, "places", "Origem", busy) { origin = it } }
        item { PlanningPicker(session, "places", "Destino", busy) { destination = it } }
        item { OutlinedTextField(notes, { notes = it }, enabled = !busy, label = { Text("Observações") }, modifier = Modifier.fillMaxWidth()) }
        if (error.isNotBlank()) item { Text(error, color = MaterialTheme.colorScheme.error) }
        item {
            Button(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                if (busy) return@Button
                if (listOf(driver, vehicle, origin, destination).any { it == null }) { error = "Selecione os quatro cadastros nos resultados da busca."; return@Button }
                if (origin == destination) { error = "Origem e destino precisam ser diferentes."; return@Button }
                busy = true; error = ""
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { synchronized(session) {
                            session.authenticatedRequest("/api/trips/") {
                                JSONObject().put("driver", driver).put("vehicle", vehicle)
                                    .put("origin_place", origin).put("destination_place", destination).put("notes", notes)
                            }
                        } }
                        onSaved()
                    } catch (cancelled: CancellationException) { throw cancelled
                    } catch (failure: Exception) { error = failure.message ?: "Não foi possível planejar a viagem."
                    } finally { busy = false }
                }
            }) { Text(if (busy) "Criando…" else "Criar viagem") }
        }
    }
}

@Composable
private fun PlanningPicker(session: DriverSession, kind: String, label: String, busy: Boolean, onSelect: (Int?) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var selectedLabel by rememberSaveable { mutableStateOf("") }
    var choices by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var error by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    LaunchedEffect(session, query) {
        choices = emptyList(); error = ""; loading = false
        if (query == selectedLabel && selectedLabel.isNotBlank()) return@LaunchedEffect
        delay(300)
        loading = true
        try {
            choices = withContext(Dispatchers.IO) { synchronized(session) {
                val encoded = java.net.URLEncoder.encode(query.trim(), "UTF-8")
                session.authenticatedRequest("/api/trips/planning-options/?kind=$kind&q=$encoded").getJSONArray("results").auditObjects()
            } }
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (failure: Exception) { error = failure.message ?: "Não foi possível buscar."
        } finally { loading = false }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(query, { query = it; selectedLabel = ""; onSelect(null) }, label = { Text(label) },
            enabled = !busy, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp))
        if (loading) Text("Buscando…")
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        choices.forEach { choice -> OutlinedButton(enabled = !busy, onClick = {
            selectedLabel = choice.getString("label"); query = selectedLabel; choices = emptyList(); onSelect(choice.getInt("id"))
        }) { Text(choice.getString("label")) } }
        if (query.isNotBlank() && query == selectedLabel) Text("Selecionado", color = AdminTeal)
    }
}

private fun vehicleStateLabel(value: String): String = when (value) {
    "ACTIVE" -> "Ativo"
    "MAINTENANCE" -> "Em manutenção"
    "INACTIVE" -> "Inativo"
    else -> value
}