package com.meloadryan.auditkm

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun DriverEmptyTripScreen(loading: Boolean, busy: Boolean, onRefresh: () -> Unit,
    onHome: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Surface(shape = RoundedCornerShape(12.dp), color = Color(0xFFE7F0EC), contentColor = DriverTeal) {
                    Text("Viagem", Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                }
                Text(if (loading) "Consultando sua viagem" else "Nenhuma viagem em andamento",
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = DriverNavy)
                Text(if (loading) "Aguarde enquanto conferimos os dados disponíveis." else
                    "Consulte as próximas viagens no Início. Se você já iniciou uma, atualize para conferir a situação.",
                    style = MaterialTheme.typography.bodyLarge, color = DriverMuted)
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                Button(enabled = !loading && !busy, onClick = onHome, shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Ver próximas viagens") }
                OutlinedButton(enabled = !loading && !busy, onClick = onRefresh, shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Atualizar situação") }
            }
        }
        Text("Novos pontos do percurso são registrados quando a coleta está ativa em uma viagem.",
            style = MaterialTheme.typography.bodyMedium, color = DriverMuted)
    }
}
