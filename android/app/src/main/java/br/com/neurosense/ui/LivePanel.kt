package br.com.neurosense.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import br.com.neurosense.ble.WatchBle
import br.com.neurosense.data.Baseline
import br.com.neurosense.data.BodyLevel
import br.com.neurosense.data.BodyState
import br.com.neurosense.data.LivePoint
import br.com.neurosense.health.Sample
import br.com.neurosense.live.LiveBus
import br.com.neurosense.live.WearLink
import kotlinx.coroutines.delay
import kotlin.math.sin

/** Leitura considerada "ao vivo" se chegou há menos que isto. */
private const val LIVE_MS = 20_000L
private const val WAVE_MS = 5 * 60_000L

/**
 * Painel principal: o corpo agora, lido pelo relógio. Tudo aqui se mexe conforme as leituras chegam
 * (coração no ritmo do bpm, número, barra de tensão e o traçado dos últimos 5 min).
 */
@Composable
fun LivePanel(
    hcConnected: Boolean,
    anyGranted: Boolean,
    hcLast: Sample?,
    hcHrv: Sample?,
    hcSpo2: Sample?,
    resemblesEpisodes: Int,
    onConnect: () -> Unit,
    onRegister: () -> Unit,
) {
    val points by LiveBus.points.collectAsState()
    val body by LiveBus.body.collectAsState()
    val aura by LiveBus.aura.collectAsState()
    val liveSpo2 by LiveBus.spo2.collectAsState()
    val source by LiveBus.source.collectAsState()
    val simulated by LiveBus.simulated.collectAsState()
    val baseline by LiveBus.baseline.collectAsState()
    val watchName by WearLink.watchName.collectAsState()
    val bleStatus by WatchBle.status.collectAsState()
    val reduceMotion = rememberReduceMotion()

    val now by produceState(System.currentTimeMillis()) {
        while (true) { delay(1000); value = System.currentTimeMillis() }
    }
    val last = points.lastOrNull()
    val live = last != null && now - last.t < LIVE_MS
    val state = if (live) body else BodyState()
    val bpm = if (live) body.hr else hcLast?.value?.toInt()
    val color by animateColorAsState(levelColor(state.level), tween(600), label = "level")

    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { SectionLabel("Seu corpo agora", Red) }
            StatusPill(
                text = when {
                    simulated -> "Simulação"
                    live -> "Ao vivo · ${source ?: "relógio"}"
                    last != null -> "Sem sinal há ${ago(now - last.t)}"
                    watchName != null -> "$watchName conectado"
                    else -> "Relógio sem sinal"
                },
                color = if (simulated) Amber else if (live) Blue else Muted,
                pulsing = live && !reduceMotion,
            )
        }
        Spacer(Modifier.height(6.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            BeatingHeart(bpm ?: 64, still = reduceMotion || !live, size = 108.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                val shown by animateIntAsState(bpm ?: 0, tween(500), label = "bpm")
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        if (bpm == null) "--" else shown.toString(),
                        fontSize = 56.sp, lineHeight = 56.sp, fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.03).em, color = Ink,
                    )
                    Text(" bpm", style = MaterialTheme.typography.titleMedium, color = Muted,
                        modifier = Modifier.padding(bottom = 8.dp))
                }
                if (live) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp).clip(CircleShape).background(color))
                        Spacer(Modifier.width(8.dp))
                        Text(state.level.label, style = MaterialTheme.typography.titleLarge, color = Ink)
                    }
                    Text(
                        "repouso ${baseline.rest.toInt()} bpm · " + signed(state.restDelta),
                        style = MaterialTheme.typography.bodyMedium, color = Muted,
                    )
                } else {
                    Text(
                        when {
                            hcLast != null -> "Medido às ${time(hcLast.time)} (Health Connect)"
                            anyGranted -> "Sem leituras nas últimas 24 h"
                            else -> "Aguardando o relógio"
                        },
                        style = MaterialTheme.typography.bodyMedium, color = Muted,
                    )
                }
            }
        }

        if (live) {
            Spacer(Modifier.height(14.dp))
            StressMeter(state.stress, color)
            Spacer(Modifier.height(14.dp))
            LiveWave(points, baseline, color, animate = !reduceMotion, Modifier.fillMaxWidth().height(96.dp))
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth()) {
                Mini("Movimento", state.motion?.let { if (it < 10) "Parado" else if (it < 40) "Leve" else "Intenso" } ?: "--", Modifier.weight(1.2f))
                Mini("Em 5 min", state.trend?.let { (if (it > 2) "↑ " else if (it < -2) "↓ " else "→ ") + signed(it) } ?: "--", Modifier.weight(1f))
                Mini("SpO₂", (liveSpo2 ?: hcSpo2?.value?.toInt())?.let { "$it%" } ?: "--", Modifier.weight(0.9f))
                Mini("HRV", (state.rmssd ?: hcHrv?.value?.toInt())?.let { "$it ms" } ?: "--", Modifier.weight(0.9f))
            }
            Spacer(Modifier.height(10.dp))
            state.reasons.forEach { r ->
                Row(Modifier.padding(vertical = 2.dp)) {
                    Text("•", color = Muted, modifier = Modifier.width(16.dp))
                    Text(r, style = MaterialTheme.typography.bodyMedium, color = Ink)
                }
            }
            Spacer(Modifier.height(12.dp))
            SignsBlock(aura, state.stress, simulated, now)
            if (resemblesEpisodes > 0 && !simulated) {
                Spacer(Modifier.height(10.dp))
                Notice(AmberSoft, "Seus sinais dos últimos 30 min se parecem com os que vieram antes de " +
                    "$resemblesEpisodes episódios seus. É um padrão observado, não uma previsão certa: se puder, faça uma pausa e observe.")
            }
        }

        if (simulated) {
            Spacer(Modifier.height(10.dp))
            Notice(AmberSoft, "Simulação: estes números não são seus e não são gravados.")
            TextButton(onClick = { LiveBus.setDemo(false) }) { Text("Parar simulação", color = Blue) }
        } else if (!live) {
            Spacer(Modifier.height(12.dp))
            Text(
                if (watchName != null) "Abra o NeuroSense no relógio e toque em Iniciar para ver as leituras ao vivo."
                else "Instale e abra o NeuroSense no Galaxy Watch para ver as leituras ao vivo.",
                style = MaterialTheme.typography.bodyMedium, color = Ink,
            )
            if (!hcConnected) {
                Spacer(Modifier.height(12.dp))
                PrimaryButton(if (anyGranted) "Liberar dados que faltam" else "Conectar Health Connect", Blue, onConnect)
                Spacer(Modifier.height(6.dp))
                Text("Lê o que o Samsung Health grava no Health Connect (batimentos, sono, passos, oxigenação). Nada sai do celular.",
                    style = MaterialTheme.typography.bodyMedium, color = Muted)
            }
            TextButton(onClick = { LiveBus.setDemo(true) }) { Text("Ver simulação da tela ao vivo", color = Blue) }
        }
        if (bleStatus.isNotBlank()) {
            Text("Relógio Bluetooth: $bleStatus", style = MaterialTheme.typography.labelMedium, color = Muted)
        }


        Spacer(Modifier.height(14.dp))
        PrimaryButton("Estou sentindo algo", Red, onRegister)
        Spacer(Modifier.height(6.dp))
        Text("Déjà vu, suor frio, calafrio, tremor, salivação… registre na hora: a leitura do relógio vai junto.",
            style = MaterialTheme.typography.bodyMedium, color = Muted)
    }
}

private fun signed(v: Int) = (if (v > 0) "+" else if (v < 0) "−" else "") + kotlin.math.abs(v) + " bpm"

private fun ago(ms: Long): String {
    val s = ms / 1000
    return when {
        s < 90 -> "$s s"
        s < 5400 -> "${s / 60} min"
        else -> "${s / 3600} h"
    }
}

@Composable
private fun StatusPill(text: String, color: Color, pulsing: Boolean) {
    val alpha = if (pulsing) {
        val t = rememberInfiniteTransition(label = "pill")
        val a by t.animateFloat(1f, 0.25f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "dot")
        a
    } else 1f
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(Paper).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).graphicsLayer { this.alpha = alpha }.clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = Ink, maxLines = 1)
    }
}

@Composable
fun Notice(background: Color, text: String) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(background).padding(12.dp)) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Ink)
    }
}

@Composable
private fun Mini(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Muted, maxLines = 1)
        Text(value, style = MaterialTheme.typography.titleMedium, color = Ink, maxLines = 1)
    }
}

/** Barra de tensão 0–100 com as divisões entre os níveis. O preenchimento acompanha a leitura. */
@Composable
private fun StressMeter(stress: Int, color: Color) {
    val fraction by animateFloatAsState(stress / 100f, spring(dampingRatio = 0.9f, stiffness = 120f), label = "stress")
    Row(verticalAlignment = Alignment.Bottom) {
        Text("Tensão do corpo", style = MaterialTheme.typography.labelMedium, color = Muted, modifier = Modifier.weight(1f))
        Text("$stress", style = MaterialTheme.typography.titleMedium, color = Ink)
        Text(" / 100", style = MaterialTheme.typography.labelMedium, color = Muted)
    }
    Spacer(Modifier.height(6.dp))
    Canvas(
        Modifier.fillMaxWidth().height(12.dp).semantics { contentDescription = "Tensão do corpo: $stress de 100" }
    ) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(Hairline, cornerRadius = r)
        if (fraction > 0.01f) drawRoundRect(color, size = Size(maxOf(size.width * fraction, size.height), size.height), cornerRadius = r)
        // divisões: equilibrado 20, ativado 45, muito ativado 70
        listOf(0.20f, 0.45f, 0.70f).forEach { f ->
            drawLine(Color.White, Offset(size.width * f, 0f), Offset(size.width * f, size.height), 2.dp.toPx())
        }
    }
    Spacer(Modifier.height(4.dp))
    Row {
        Text("calmo", style = MaterialTheme.typography.labelMedium, color = Muted, modifier = Modifier.weight(1f))
        Text("muito ativado", style = MaterialTheme.typography.labelMedium, color = Muted)
    }
}

/**
 * Traçado do batimento nos últimos 5 min, deslizando em tempo real.
 * Linha tracejada = seu repouso. Só o desenho é refeito a cada quadro (sem recomposição).
 */
@Composable
private fun LiveWave(points: List<LivePoint>, baseline: Baseline, color: Color, animate: Boolean, modifier: Modifier) {
    var frame by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(animate) {
        if (animate) while (true) withFrameMillis { frame = System.currentTimeMillis() }
    }
    val labelColor = Muted.toArgb()
    Canvas(modifier.semantics { contentDescription = "Batimentos dos últimos 5 minutos" }) {
        val t = if (animate) frame else (points.lastOrNull()?.t ?: frame)
        val shown = points.filter { t - it.t in 0..WAVE_MS }
        val paint = android.graphics.Paint().apply { this.color = labelColor; textSize = 12.sp.toPx(); isAntiAlias = true }
        val bottom = size.height - 16.sp.toPx()
        val right = size.width - 8.dp.toPx()
        drawContext.canvas.nativeCanvas.drawText("5 min atrás", 0f, size.height - 2f, paint)
        drawContext.canvas.nativeCanvas.drawText("agora", size.width - paint.measureText("agora"), size.height - 2f, paint)
        if (shown.size < 2) {
            drawContext.canvas.nativeCanvas.drawText("Recebendo leituras…", 0f, bottom / 2, paint)
            return@Canvas
        }
        val lo = minOf(shown.minOf { it.hr }.toDouble(), baseline.rest) - 4
        val hi = maxOf(shown.maxOf { it.hr }.toDouble(), baseline.rest + 20) + 4
        fun x(ms: Long) = right * (1f - (t - ms).toFloat() / WAVE_MS)
        fun y(v: Double) = (bottom - (v - lo) / (hi - lo) * (bottom - 4f)).toFloat()

        // seu repouso
        val restY = y(baseline.rest)
        drawLine(Hairline, Offset(0f, restY), Offset(right, restY), 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
        drawContext.canvas.nativeCanvas.drawText("repouso ${baseline.rest.toInt()}", 0f, restY - 6f, paint)

        val line = Path()
        val fill = Path()
        var segStart = 0f
        var prev: LivePoint? = null
        fun closeFill(endX: Float) { fill.lineTo(endX, bottom); fill.lineTo(segStart, bottom); fill.close() }
        shown.forEach { p ->
            val px = x(p.t); val py = y(p.hr.toDouble())
            val pr = prev
            if (pr == null || p.t - pr.t > 15_000) {
                if (pr != null) closeFill(x(pr.t))
                line.moveTo(px, py); fill.moveTo(px, py); segStart = px
            } else { line.lineTo(px, py); fill.lineTo(px, py) }
            prev = p
        }
        val end = shown.last()
        closeFill(x(end.t))
        drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.20f), Color.Transparent), 0f, bottom))
        drawPath(line, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

        // ponto atual, com halo que pulsa
        val c = Offset(x(end.t), y(end.hr.toDouble()))
        val pulse = if (animate) (0.5f + 0.5f * sin(t / 220.0).toFloat()) else 0.5f
        drawCircle(color.copy(alpha = 0.10f + 0.15f * pulse), (7 + 4 * pulse).dp.toPx(), c)
        drawCircle(Color.White, 6.dp.toPx(), c)
        drawCircle(color, 4.dp.toPx(), c)
        val top = "${shown.maxOf { it.hr }} máx"
        drawContext.canvas.nativeCanvas.drawText(top, right - paint.measureText(top) - 12.dp.toPx(), 12.sp.toPx(), paint)
    }
}
