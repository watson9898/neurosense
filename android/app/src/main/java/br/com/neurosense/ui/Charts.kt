package br.com.neurosense.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import br.com.neurosense.data.ContextEntry
import br.com.neurosense.data.EntryKind
import br.com.neurosense.data.Episode
import br.com.neurosense.data.MinutePoint
import java.time.Instant
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun Legend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = Muted)
    }
}

/**
 * O dia de hoje em uma linha do tempo (0h–24h): batimento por minuto, faixa de tensão do corpo,
 * episódios (vermelho) e o que você comeu / fez (pontos na base). Toque ou arraste para ler um horário.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TodayTimeline(minutes: List<MinutePoint>, episodes: List<Episode>, entries: List<ContextEntry>, rest: Double) {
    val midnightMs = remember(LocalDate.now()) { LocalDate.now().atStartOfDay(zone).toInstant().toEpochMilli() }
    val dayMs = 86_400_000f
    val todayEpisodes = episodes.filter { it.startedAt >= midnightMs && it.startedAt < midnightMs + 86_400_000L }
    val todayEntries = entries.filter { it.kind != EntryKind.PLACE && it.at >= midnightMs && it.at < midnightMs + 86_400_000L }
    var touch by remember { mutableStateOf<Float?>(null) }
    var width by remember { mutableStateOf(1f) }

    // leitura do ponto tocado (ou resumo do dia)
    val selected = touch?.let { tx ->
        val ms = midnightMs + (tx / width * dayMs).toLong()
        minutes.minByOrNull { abs(it.minute * 60_000 - ms) }?.takeIf { abs(it.minute * 60_000 - ms) < 20 * 60_000 }
    }
    val readout = when {
        selected != null -> {
            val ms = selected.minute * 60_000
            val near = (todayEpisodes.filter { abs(it.startedAt - ms) < 15 * 60_000 }.map { it.symptoms.joinToString(", ") } +
                todayEntries.filter { abs(it.at - ms) < 15 * 60_000 }.map { it.label }).joinToString(" · ")
            "${time(Instant.ofEpochMilli(ms))} · ${selected.hr.roundToInt()} bpm · tensão ${selected.stress.roundToInt()}" +
                if (near.isEmpty()) "" else " · $near"
        }
        minutes.isEmpty() -> "Sem leituras do relógio hoje"
        else -> "mín ${minutes.minOf { it.hr }.roundToInt()} · máx ${minutes.maxOf { it.hr }.roundToInt()} bpm · " +
            "tensão média ${(minutes.sumOf { it.stress } / minutes.size).roundToInt()}"
    }
    Text(readout, style = MaterialTheme.typography.bodyMedium, color = Ink, maxLines = 2)
    Spacer(Modifier.height(8.dp))

    val labelColor = Muted.toArgb()
    Canvas(
        Modifier.fillMaxWidth().height(170.dp)
            .semantics { contentDescription = "Linha do tempo de hoje. $readout" }
            .pointerInput(Unit) { detectTapGestures(onPress = { touch = it.x; tryAwaitRelease() }, onTap = { touch = it.x }) }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(onDragStart = { touch = it.x }) { change, _ -> touch = change.position.x }
            }
    ) {
        width = size.width
        val paint = android.graphics.Paint().apply { color = labelColor; textSize = 12.sp.toPx(); isAntiAlias = true }
        val labelsH = 16.sp.toPx()
        val laneH = 14.dp.toPx()
        val stripH = 8.dp.toPx()
        val top = 14.sp.toPx()
        val plotBottom = size.height - labelsH - laneH - stripH - 8.dp.toPx()
        fun x(ms: Long) = (ms - midnightMs) / dayMs * size.width

        // grade de horas (discreta)
        listOf(0, 6, 12, 18, 24).forEach { h ->
            val gx = size.width * h / 24f
            drawLine(Hairline, Offset(gx, top), Offset(gx, plotBottom), 1.dp.toPx())
            val label = "${h}h"
            val lx = (gx - paint.measureText(label) / 2).coerceIn(0f, size.width - paint.measureText(label))
            drawContext.canvas.nativeCanvas.drawText(label, lx, size.height - 2f, paint)
        }

        if (minutes.isNotEmpty()) {
            val lo = minOf(minutes.minOf { it.hr }, rest) - 4
            val hi = maxOf(minutes.maxOf { it.hr }, rest + 20) + 4
            fun y(v: Double) = (plotBottom - (v - lo) / (hi - lo) * (plotBottom - top)).toFloat()

            val restY = y(rest)
            drawLine(Hairline, Offset(0f, restY), Offset(size.width, restY), 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
            drawContext.canvas.nativeCanvas.drawText("${hi.roundToInt()} bpm", 4f, top - 2f, paint)

            val path = Path()
            var prev: MinutePoint? = null
            minutes.forEach { p ->
                val px = x(p.minute * 60_000); val py = y(p.hr)
                val pr = prev
                if (pr == null || p.minute - pr.minute > 5) path.moveTo(px, py) else path.lineTo(px, py)
                // minuto isolado: marca um ponto para não sumir
                if ((pr == null || p.minute - pr.minute > 5)) drawCircle(Blue, 1.dp.toPx(), Offset(px, py))
                prev = p
            }
            drawPath(path, Blue, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

            // faixa de tensão em blocos de 10 min (mesmo matiz, mais escuro = mais tensão)
            val stripTop = plotBottom + 6.dp.toPx()
            val cell = size.width / 144f
            minutes.groupBy { ((it.minute * 60_000 - midnightMs) / 600_000).toInt() }.forEach { (i, list) ->
                if (i in 0..143) drawRect(stressShade(list.sumOf { it.stress } / list.size), Offset(i * cell, stripTop), Size(cell + 0.5f, stripH))
            }

            selected?.let { s ->
                val sx = x(s.minute * 60_000)
                drawLine(Ink.copy(alpha = 0.5f), Offset(sx, top), Offset(sx, plotBottom + 6.dp.toPx() + stripH), 1.dp.toPx())
                drawCircle(Color.White, 6.dp.toPx(), Offset(sx, y(s.hr)))
                drawCircle(Blue, 4.dp.toPx(), Offset(sx, y(s.hr)))
            }
        } else {
            drawContext.canvas.nativeCanvas.drawText("As leituras aparecem aqui quando o relógio enviar.", 0f, plotBottom / 2, paint)
        }

        // episódios: linha vermelha na altura toda
        todayEpisodes.forEach { e ->
            val ex = x(e.startedAt).coerceIn(5.dp.toPx(), size.width - 5.dp.toPx())
            drawLine(Red, Offset(ex, top), Offset(ex, plotBottom), 2.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(Color.White, 6.dp.toPx(), Offset(ex, top))
            drawCircle(Red, 4.dp.toPx(), Offset(ex, top))
        }

        // comida e hábitos: pontos na base
        val laneY = size.height - labelsH - laneH / 2 - 2.dp.toPx()
        todayEntries.forEach { e ->
            val ex = x(e.at).coerceIn(4.dp.toPx(), size.width - 4.dp.toPx())
            drawCircle(Color.White, 5.dp.toPx(), Offset(ex, laneY))
            drawCircle(if (e.kind == EntryKind.FOOD) Amber else Teal, 4.dp.toPx(), Offset(ex, laneY))
        }
    }
    Spacer(Modifier.height(8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Legend(Blue, "batimento")
        Legend(Red, "episódio")
        Legend(Amber, "comida / bebida")
        Legend(Teal, "hábito")
        Legend(stressShade(70.0), "faixa: tensão (mais escuro = maior)")
    }
}

/**
 * 14 dias: linha azul = média diária de batimentos; faixa azul clara = seu normal (±10%);
 * pontos vermelhos = episódios; faixa de baixo = tensão média do corpo no dia.
 */
@Composable
fun StabilityChart(daily: Map<LocalDate, Double>, dailyStress: Map<LocalDate, Double>, episodes: List<Episode>) {
    val today = LocalDate.now()
    val days = (13 downTo 0).map { today.minusDays(it.toLong()) }
    val epByDay = episodes.groupBy { Instant.ofEpochMilli(it.startedAt).atZone(zone).toLocalDate() }.mapValues { it.value.size }
    val labelColor = Muted.toArgb()

    Canvas(Modifier.fillMaxWidth().height(190.dp).semantics { contentDescription = "Batimento médio, tensão e episódios dos últimos 14 dias" }) {
        val paint = android.graphics.Paint().apply { color = labelColor; textSize = 12.sp.toPx(); isAntiAlias = true }
        val stripH = 14f
        val labelsH = 34f
        val top = 18f
        val chartBottom = size.height - labelsH - stripH - 14f
        val step = size.width / (days.size - 1)
        fun x(i: Int) = i * step

        val values = days.mapNotNull { daily[it] }
        if (values.isNotEmpty()) {
            val sorted = values.sorted()
            val median = sorted[sorted.size / 2]
            val lo = minOf(values.min(), median * 0.9) - 3
            val hi = maxOf(values.max(), median * 1.1) + 3
            fun y(v: Double) = (chartBottom - (v - lo) / (hi - lo) * (chartBottom - top)).toFloat()

            if (values.size >= 4) {
                drawRoundRect(BlueSoft, Offset(0f, y(median * 1.1)), Size(size.width, y(median * 0.9) - y(median * 1.1)), CornerRadius(12f))
            }
            val pts = days.mapIndexedNotNull { i, d -> daily[d]?.let { Offset(x(i), y(it)) } }
            val path = Path()
            pts.forEachIndexed { i, p -> if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y) }
            drawPath(path, Blue, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            pts.forEach { drawCircle(Color.White, 6.dp.toPx() / 1.5f, it); drawCircle(Blue, 4.dp.toPx() / 1.5f, it) }
            drawContext.canvas.nativeCanvas.drawText("${hi.toInt()} bpm", 0f, top + 6f, paint)
        } else {
            drawContext.canvas.nativeCanvas.drawText("Sem batimentos do relógio ainda", 0f, chartBottom / 2, paint)
        }

        days.forEachIndexed { i, d ->
            val n = epByDay[d] ?: 0
            if (n > 0) {
                val cx = x(i).coerceIn(10f, size.width - 10f)
                drawCircle(Red.copy(alpha = 0.18f), 14f + n * 2f, Offset(cx, chartBottom - 4f))
                drawCircle(Red, 7f, Offset(cx, chartBottom - 4f))
            }
        }

        val stripTop = chartBottom + 14f
        val cellW = size.width / days.size
        days.forEachIndexed { i, d ->
            val c = dailyStress[d]?.let { stressShade(it) } ?: Hairline
            drawRoundRect(c, Offset(i * cellW + 2f, stripTop), Size(cellW - 4f, stripH), CornerRadius(stripH / 2))
        }

        val y = size.height - 4f
        drawContext.canvas.nativeCanvas.drawText("${days.first().dayOfMonth}/${days.first().monthValue}", 0f, y, paint)
        val mid = days[7]
        val midLabel = "${mid.dayOfMonth}/${mid.monthValue}"
        drawContext.canvas.nativeCanvas.drawText(midLabel, x(7) - paint.measureText(midLabel) / 2, y, paint)
        drawContext.canvas.nativeCanvas.drawText("hoje", size.width - paint.measureText("hoje"), y, paint)
    }
}
