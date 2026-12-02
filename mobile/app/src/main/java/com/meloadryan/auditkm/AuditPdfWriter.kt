package com.meloadryan.auditkm

import android.graphics.*
import android.graphics.pdf.PdfDocument
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Duration
import java.time.Instant
import java.util.Locale
import kotlin.math.*

internal object AuditPdfWriter {
    fun write(report: JSONObject, tripId: Int, images: Map<String, Bitmap>, photoErrors: Map<String, String>, target: File): Int {
        val document = PdfDocument()
        var pages: Pages? = null
        try {
            val writer = Pages(document, tripId, report.optInt("version"))
            pages = writer
            val snapshot = report.getJSONObject("snapshot")
            val comparison = snapshot.optJSONObject("comparison") ?: JSONObject()
            val gps = snapshot.optJSONObject("gps_audit") ?: JSONObject()
            writer.section("Identificação da viagem")
            writer.text("${snapshot.auditText("origin")} -> ${snapshot.auditText("destination")}", bold = true)
            writer.text("Motorista: ${snapshot.auditText("driver")} | Veículo: ${snapshot.auditText("vehicle_plate")}")
            writer.text("Início: ${auditTime(snapshot.optString("started_at"))} | Fim: ${auditTime(snapshot.optString("ended_at"))}")
            writer.text("Relatório gerado: ${auditTime(report.optString("generated_at"))} | Por: ${report.auditText("generated_by")}")
            writer.text("Horários de Brasília. Exportação da versão selecionada, sem recalcular a auditoria.", size = 9f)
            if (report.optBoolean("has_new_points")) writer.text("ATENÇÃO: chegaram pontos depois desta versão. Gere outra versão para incluir esses dados.", color = AMBER)
            if (photoErrors.isNotEmpty()) writer.text("EXPORTAÇÃO COM AVISOS: ${photoErrors.size} foto(s) indisponível(is). Consulte as evidências neste documento.", color = AMBER)

            writer.section("Quilometragem e cobertura")
            writer.text("Hodômetro: ${auditKm(snapshot.auditNumber("odometer_km"))} | GPS estimado: ${auditKm(gps.auditNumber("gps_km") ?: comparison.auditNumber("gps_km"))}", bold = true)
            writer.text("Leituras: ${snapshot.auditText("start_km")} -> ${snapshot.auditText("end_km")} km")
            writer.text("Cobertura temporal qualificada: ${percent(gps.auditNumber("coverage_percent"))}")
            writer.text("Pontos qualificados: ${gps.auditText("qualified_points")} de ${gps.auditText("received_points")} | Pontos recebidos nesta versão: ${report.optInt("received_points")}")
            writer.text(gpsStatus(gps.optString("comparison_status")))
            if (gps.optString("comparison_status") == "AVAILABLE") {
                writer.text("GPS menos hodômetro: ${auditKm(gps.auditNumber("difference_km"))} | ${percent(gps.auditNumber("difference_percent"))}")
            }
            writer.text("Cobertura é a fração do tempo sustentada por intervalos GPS válidos. A distância é uma estimativa, não uma medição exata do caminho.", size = 9f)

            writer.map(snapshot)
            writer.section("Referência utilizada e comparação")
            writer.text(routeStatus(comparison.optString("status")), bold = true)
            if (comparison.optString("status") == "COMPARED") {
                writer.text("Referência #${comparison.auditText("reference_id")} | Viagem de origem #${comparison.auditText("reference_trip_id")}")
                writer.text("Aprovação: ${auditTime(comparison.optString("reference_approved_at"))} | Por: ${comparison.auditText("reference_approved_by")}")
                writer.text("Tolerância de desvio: ${comparison.auditText("deviation_tolerance_m")} m | Precisão máxima da análise: ${comparison.auditText("max_accuracy_m")} m")
                val assessed = objects(comparison.optJSONArray("outbound_points"))
                writer.text("Pontos da ida: ${assessed.size} | Possível divergência: ${assessed.count { it.optString("assessment") == "POSSIBLE_DEVIATION" }} | Indeterminados: ${assessed.count { it.optString("assessment") == "INDETERMINATE" }}")
                writer.text("Uma diferença de rota exige revisão. Estes dados não determinam o motivo de um desvio.", size = 9f)
            }

            writer.section("Linha do tempo")
            val progress = snapshot.optJSONObject("progress") ?: JSONObject()
            val events = listOf(
                "Início da viagem" to snapshot.optString("started_at"),
                "Saída da origem" to progress.optString("departed_at"),
                "Chegada ao destino" to progress.optString("arrived_at"),
                "Retorno à origem" to progress.optString("returned_at"),
                "Viagem finalizada" to snapshot.optString("ended_at")
            ).filter { instant(it.second) != null }.sortedBy { instant(it.second) }
            events.forEach { (label, time) -> writer.text("${auditTime(time)} - $label") }
            if (events.isEmpty()) writer.text("Horários não disponíveis nesta versão.")

            val stops = objects(snapshot.optJSONArray("stops"))
            writer.section("Paradas e permanências (${stops.size})")
            if (stops.isEmpty()) writer.text("Nenhuma parada sustentada pelos registros desta versão.")
            stops.forEachIndexed { index, stop ->
                writer.ensure(80f)
                val place = when (stop.optString("place")) { "origin" -> "Permanência na origem"; "destination" -> "Permanência no destino"; else -> "Ponto de parada" }
                writer.text("${index + 1}. $place - ${duration(stop.optLong("duration_seconds"))}", bold = true)
                writer.text("${auditTime(stop.optString("started_at"))} até ${auditTime(stop.optString("ended_at"))}")
                writer.text("Coordenadas: ${stop.auditText("latitude")}, ${stop.auditText("longitude")} | Amostras: ${stop.auditText("sample_count")} | Pior precisão: ${stop.auditText("max_accuracy_m")} m", size = 9f)
            }
            val gaps = objects(snapshot.optJSONArray("gps_gaps"))
            writer.section("Lacunas de registros GPS (${gaps.size})")
            if (!snapshot.has("gps_gaps")) writer.text("Esta versão antiga não possui a análise de lacunas. Gere nova versão para incluí-la.")
            else if (gaps.isEmpty()) writer.text("Nenhuma lacuna superior ao intervalo de análise nesta versão.")
            gaps.forEachIndexed { index, gap ->
                writer.ensure(65f)
                writer.text("${index + 1}. ${duration(gap.optLong("duration_seconds"))} sem registros", bold = true)
                writer.text("${auditTime(gap.optString("started_at"))} até ${auditTime(gap.optString("ended_at"))}")
            }
            writer.text("Uma lacuna não confirma parada. Pode haver dados ainda não enviados; a causa não é determinada pelo relatório.", size = 9f)

            for (stage in listOf("start", "end")) {
                writer.ensure(290f)
                writer.section(if (stage == "start") "Evidência inicial do hodômetro" else "Evidência final do hodômetro")
                writer.text("Leitura informada: ${snapshot.auditText(if (stage == "start") "start_km" else "end_km")} km")
                val bitmap = images[stage]
                if (bitmap != null) writer.photo(bitmap)
                else writer.text(photoErrors[stage] ?: "Foto indisponível nesta exportação.", color = AMBER)
                writer.text("Imagem obtida no endpoint protegido da versão ${report.optInt("version")}. A leitura digitada deve ser conferida visualmente com a foto.", size = 9f)
            }

            writer.section("Qualidade, parâmetros e observações")
            writer.text("Precisão alvo da distância GPS: ${gps.auditText("max_accuracy_m")} m | Intervalo máximo: ${gps.auditText("max_gap_seconds")} s")
            writer.text("Intervalos excluídos por velocidade: ${gps.auditText("speed_rejected_intervals")} | Limite de análise: ${gps.auditText("max_speed_kmh")} km/h")
            val stopRules = snapshot.optJSONObject("stop_detection") ?: JSONObject()
            writer.text("Paradas: duração mínima ${stopRules.auditText("minimum_seconds")} s, raio ${stopRules.auditText("radius_m")} m, precisão até ${stopRules.auditText("maximum_accuracy_m")} m")
            writer.text("Algoritmo do resumo GPS: ${gps.auditText("algorithm_version")} | Regras de parada: ${stopRules.auditText("version")}")
            writer.text("Pendências nos celulares: ${if (snapshot.optString("pending_status") == "UNKNOWN") "desconhecidas nesta versão" else snapshot.auditText("pending_status")}")
            writer.text("Justificativa do gestor: ${report.auditText("justification")}")
            writer.text("O documento preserva os resultados da versão selecionada. Pontos atrasados e novas justificativas devem constar em outra versão.", size = 9f)
            writer.finish()
            target.outputStream().use(document::writeTo)
            return writer.pageCount
        } finally {
            try { pages?.finish() } finally { document.close() }
        }
    }

    private const val NAVY = -15717559 // #102b49
    private const val TEAL = -16221582 // #087a72
    private val AMBER = Color.rgb(164, 86, 12)
    private fun objects(array: JSONArray?): List<JSONObject> = if (array == null) emptyList() else (0 until array.length()).mapNotNull { array.optJSONObject(it) }
    private fun instant(value: String): Instant? = runCatching { Instant.parse(value) }.getOrNull()
    private fun percent(value: Double?) = value?.let { String.format(Locale.forLanguageTag("pt-BR"), "%.2f%%", it) } ?: "Não disponível"
    private fun duration(seconds: Long) = "${seconds / 3600} h ${(seconds % 3600) / 60} min ${seconds % 60} s"
    private fun gpsStatus(status: String) = when (status) {
        "AVAILABLE" -> "Dados suficientes para conferir a quilometragem estimada."
        "PARTIAL_DATA" -> "Dados parciais: a diferença para o hodômetro não foi calculada."
        "NO_GPS_DISTANCE" -> "Sem segmentos GPS válidos para estimar a distância."
        "NO_ODOMETER" -> "Hodômetro indisponível para a conferência."
        else -> "Conferência indisponível nesta versão."
    }
    private fun routeStatus(status: String) = when (status) {
        "COMPARED" -> "Ida comparada com a referência aprovada."
        "NO_REFERENCE" -> "Sem referência aprovada para este par de locais."
        "NO_PLACE_REFERENCE" -> "Origem e destino sem referência geográfica suficiente."
        "NO_OBSERVED_OUTBOUND" -> "A ida não pôde ser identificada com os dados disponíveis."
        else -> "Comparação indisponível nesta versão: $status"
    }
    private data class Geo(val lat: Double, val lon: Double, val time: Instant?)
    private fun geo(value: JSONObject): Geo? {
        val lat = value.optDouble("latitude", Double.NaN)
        val lon = value.optDouble("longitude", Double.NaN)
        return if (lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0) Geo(lat, lon, instant(value.optString("recorded_at"))) else null
    }
    private fun geos(array: JSONArray?): List<Geo?> = if (array == null) emptyList() else
        (0 until array.length()).map { array.optJSONObject(it)?.let(::geo) }

    private class Pages(private val document: PdfDocument, private val trip: Int, private val version: Int) {
        var pageCount = 0
            private set
        private var page: PdfDocument.Page? = null
        private val canvas get() = requireNotNull(page).canvas
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var y = 0f
        init { newPage() }
        private fun newPage() {
            pageCount += 1
            page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, pageCount).create())
            paint.color = NAVY; paint.style = Paint.Style.FILL
            canvas.drawRect(0f, 0f, 595f, 70f, paint)
            paint.color = Color.WHITE; paint.textSize = 21f; paint.typeface = Typeface.DEFAULT_BOLD
            canvas.drawText("AuditKM | Relatório de Auditoria", 36f, 34f, paint)
            paint.textSize = 10f; paint.typeface = Typeface.DEFAULT
            canvas.drawText("Viagem #$trip - Versão $version", 36f, 54f, paint)
            y = 92f
        }
        private fun endPage() {
            paint.style = Paint.Style.FILL; paint.color = Color.GRAY; paint.textSize = 8f; paint.typeface = Typeface.DEFAULT
            canvas.drawText("AuditKM | Viagem #$trip | Versão $version | Página $pageCount", 36f, 817f, paint)
            document.finishPage(requireNotNull(page)); page = null
        }
        fun ensure(height: Float) { if (y + height > 790f) { endPage(); newPage() } }
        fun section(title: String) {
            ensure(70f)
            paint.color = Color.rgb(231, 239, 246); paint.style = Paint.Style.FILL
            canvas.drawRoundRect(RectF(36f, y - 4f, 559f, y + 23f), 5f, 5f, paint)
            paint.color = NAVY; paint.textSize = 13f; paint.typeface = Typeface.DEFAULT_BOLD
            canvas.drawText(title, 44f, y + 14f, paint); y += 36f
        }
        fun text(value: String, size: Float = 10.5f, bold: Boolean = false, color: Int = NAVY) {
            for (raw in value.replace('\u2013','-').replace('\u2014','-').replace('\u2011','-').split('\n')) {
                var remaining = raw.trim()
                if (remaining.isEmpty()) { ensure(size * 1.4f); y += size * 1.4f }
                while (remaining.isNotEmpty()) {
                    paint.textSize = size; paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    var count = paint.breakText(remaining, true, 523f, null).coerceAtLeast(1)
                    if (count < remaining.length) {
                        val boundary = remaining.lastIndexOf(' ', count - 1)
                        if (boundary > 0) count = boundary
                    }
                    ensure(size * 1.45f)
                    paint.textSize = size; paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    paint.color = color; paint.style = Paint.Style.FILL
                    canvas.drawText(remaining.take(count), 36f, y + size, paint)
                    y += size * 1.45f
                    remaining = remaining.drop(count).trimStart()
                }
            }
            y += 5f
        }
        fun photo(bitmap: Bitmap) {
            ensure(215f)
            val box = RectF(36f, y, 559f, y + 205f)
            paint.color = Color.rgb(239, 243, 247); canvas.drawRect(box, paint)
            val scale = min(box.width() / bitmap.width, box.height() / bitmap.height)
            val width = bitmap.width * scale; val height = bitmap.height * scale
            paint.color = Color.WHITE
            canvas.drawBitmap(bitmap, null, RectF(box.centerX() - width / 2, box.centerY() - height / 2, box.centerX() + width / 2, box.centerY() + height / 2), paint)
            y += 215f
        }
        fun map(snapshot: JSONObject) {
            ensure(375f); section("Croqui georreferenciado do percurso")
            val track = geos(snapshot.optJSONArray("track"))
            val comparison = snapshot.optJSONObject("comparison") ?: JSONObject()
            val refs = comparison.optJSONArray("reference_segments")
            val references = if (refs == null) emptyList() else (0 until refs.length()).map { geos(refs.optJSONArray(it)) }
            val stops = objects(snapshot.optJSONArray("stops")).map(::geo)
            val all = track.filterNotNull() + references.flatten().filterNotNull() + stops.filterNotNull()
            if (all.isEmpty()) { text("Sem coordenadas disponíveis nesta versão."); return }
            val box = RectF(36f, y, 559f, y + 250f)
            paint.color = Color.rgb(242, 246, 249); paint.style = Paint.Style.FILL; canvas.drawRect(box, paint)
            val latitude = all.map { it.lat }.average() * PI / 180
            val anchor = all.first().lon
            fun x(p: Geo) = 6371000 * (((p.lon - anchor + 540) % 360) - 180) * PI / 180 * cos(latitude)
            fun z(p: Geo) = 6371000 * p.lat * PI / 180
            val left = all.minOf(::x); val right = all.maxOf(::x)
            val bottom = all.minOf(::z); val top = all.maxOf(::z)
            val scale = min((box.width() - 56) / max(20.0, right - left), (box.height() - 84) / max(20.0, top - bottom))
            fun screen(p: Geo) = PointF((box.centerX() + (x(p) - (left + right) / 2) * scale).toFloat(), (box.centerY() - 12 - (z(p) - (bottom + top) / 2) * scale).toFloat())
            fun draw(points: List<Geo?>, color: Int, dashed: Boolean, checkTime: Boolean) {
                val path = Path(); var previous: Geo? = null
                for (point in points) {
                    if (point == null) { previous = null; continue }
                    val current = screen(point)
                    val before = previous
                    val seconds = if (before?.time != null && point.time != null) Duration.between(before.time, point.time).toMillis() else -1
                    if (before != null && (!checkTime || seconds in 1L..60_000L)) path.lineTo(current.x, current.y)
                    else path.moveTo(current.x, current.y)
                    previous = point
                }
                paint.color = color; paint.style = Paint.Style.STROKE; paint.strokeWidth = 2f
                paint.pathEffect = if (dashed) DashPathEffect(floatArrayOf(6f, 4f), 0f) else null
                canvas.drawPath(path, paint); paint.pathEffect = null; paint.style = Paint.Style.FILL
            }
            canvas.save(); canvas.clipRect(box)
            references.forEach { draw(it, Color.rgb(82,107,141), true, false) }
            draw(track, TEAL, false, true)
            objects(comparison.optJSONArray("outbound_points")).filter { it.optString("assessment") == "POSSIBLE_DEVIATION" }.mapNotNull(::geo).forEach {
                val point = screen(it); paint.color = AMBER; canvas.drawCircle(point.x, point.y, 3f, paint)
            }
            val valid = track.filterNotNull()
            listOfNotNull(valid.firstOrNull(), valid.lastOrNull()).forEachIndexed { index, point ->
                val p = screen(point); paint.color = if (index == 0) TEAL else NAVY; canvas.drawCircle(p.x, p.y, 5f, paint)
            }
            stops.forEachIndexed { index, point -> if (point != null) {
                val p = screen(point); paint.color = AMBER; canvas.drawCircle(p.x,p.y,8f,paint)
                paint.color = Color.WHITE; paint.textSize = 8f; paint.typeface = Typeface.DEFAULT_BOLD
                val label = "${index + 1}"; canvas.drawText(label,p.x-paint.measureText(label)/2,p.y+3,paint)
            } }
            paint.color = NAVY; paint.textSize = 10f; paint.typeface = Typeface.DEFAULT_BOLD
            canvas.drawText("N",box.right-22,box.top+20,paint)
            paint.strokeWidth = 1.5f; canvas.drawLine(box.right-18,box.top+45,box.right-18,box.top+25,paint)
            val raw = 90 / scale; val unit = 10.0.pow(floor(log10(raw)))
            val meters = listOf(1.0,2.0,5.0,10.0).lastOrNull { it * unit <= raw }?.times(unit) ?: unit
            val length = (meters * scale).toFloat()
            canvas.drawLine(box.left+14,box.bottom-17,box.left+14+length,box.bottom-17,paint)
            paint.textSize = 8f; paint.typeface = Typeface.DEFAULT
            val label = if (meters >= 1000) String.format(Locale.forLanguageTag("pt-BR"),"%.1f km",meters/1000) else "${meters.roundToInt()} m"
            canvas.drawText("Escala aproximada: $label",box.left+14,box.bottom-5,paint)
            canvas.restore(); y += 260f
            text("Verde: GPS | Azul tracejado: referência | Âmbar: paradas numeradas e pontos com possível divergência.",size=9f)
            text("Sem fundo de ruas. Linhas ligam registros; não comprovam o caminho entre eles. Lacunas acima de 60 s ficam sem ligação.",size=9f)
        }
        fun finish() { if (page != null) endPage() }
    }
}
