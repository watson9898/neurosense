package br.com.neurosense.ui

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import br.com.neurosense.data.BodyLevel
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import br.com.neurosense.health.Sample
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// ---------- paleta calma: azul-petróleo, verde-água e coral suave sobre fundo claro (10/11/2026) ----------
val Blue = Color(0xFF2274A5)
val BlueDeep = Color(0xFF1B4965)
val BlueSoft = Color(0xFFE3F1F4)
val Red = Color(0xFFC8473F)
val RedDeep = Color(0xFF9E2F2A)
val RedSoft = Color(0xFFFBECEA)
val Ink = Color(0xFF16324A)
val Muted = Color(0xFF5A6B7D)
val Hairline = Color(0xFFDCE8EA)
val Paper = Color(0xFFF1F6F6)

// cores de estado (sempre acompanhadas de texto: a cor nunca é a única informação)
val Sky = Color(0xFF6FA8C9)
// azul, coral, âmbar e verde-água validados juntos para daltonismo (skill dataviz, 10/11/2026)
val Amber = Color(0xFFC99700)
val AmberSoft = Color(0xFFFFF4D6)
val Teal = Color(0xFF1F9485)

fun levelColor(level: BodyLevel): Color = when (level) {
    BodyLevel.CALM -> Blue
    BodyLevel.BALANCED -> Sky
    BodyLevel.ACTIVATED -> Amber
    BodyLevel.HIGH -> Red
    BodyLevel.MOVING -> Teal
    BodyLevel.NO_DATA -> Muted
}

/** Tensão 0–100 em um só matiz, do claro ao escuro (magnitude). */
fun stressShade(stress: Double): Color = lerp(Color(0xFFCFE3EC), BlueDeep, (stress / 100).toFloat().coerceIn(0f, 1f))

private val Scheme = lightColorScheme(
    primary = Blue,
    onPrimary = Color.White,
    secondary = Red,
    onSecondary = Color.White,
    background = Paper,
    onBackground = Ink,
    surface = Color.White,
    onSurface = Ink,
    surfaceVariant = Paper,
    onSurfaceVariant = Muted,
    outline = Hairline,
    error = Red,
)

// Títulos grandes com tracking negativo; corpo perto de 0 (tipografia estilo Apple).
private val Type = Typography(
    displaySmall = TextStyle(fontSize = 34.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.02).em),
    headlineMedium = TextStyle(fontSize = 28.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.02).em),
    headlineSmall = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.01).em),
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.01).em),
    titleMedium = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 21.sp),
    labelLarge = TextStyle(fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.02.em),
)

@Composable
fun NeuroTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, typography = Type, content = content)
}

/** true quando o usuário desligou as animações do sistema (acessibilidade). */
@Composable
fun rememberReduceMotion(): Boolean {
    val ctx = LocalContext.current
    return remember {
        Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
}

/** Resposta imediata ao toque: encolhe para 0,97 ao encostar e volta com mola sem quique. */
fun Modifier.pressable(enabled: Boolean = true, onClick: () -> Unit): Modifier = composed {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, spring(dampingRatio = 1f, stiffness = 700f), label = "press")
    this
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .clickable(interactionSource = src, indication = LocalIndication.current, enabled = enabled, onClick = onClick)
}

// ---------- datas ----------
val zone: ZoneId get() = ZoneId.systemDefault()
private val ptBr = Locale.forLanguageTag("pt-BR")
private val fmtDateTime = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
private val fmtTime = DateTimeFormatter.ofPattern("HH:mm")
private val fmtDay = DateTimeFormatter.ofPattern("yyyy-MM-dd")
private val fmtLongDate = DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM", ptBr)

fun dateTime(ms: Long): String = fmtDateTime.format(Instant.ofEpochMilli(ms).atZone(zone))
fun time(i: Instant): String = fmtTime.format(i.atZone(zone))
fun dayKey(date: LocalDate = LocalDate.now()): String = fmtDay.format(date)
fun dayKeyOf(ms: Long): String = fmtDay.format(Instant.ofEpochMilli(ms).atZone(zone))
fun longToday(): String = fmtLongDate.format(LocalDate.now()).replaceFirstChar { it.titlecase(ptBr) }

fun shareText(context: Context, subject: String, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(send, "Compartilhar"))
}

// ---------- componentes ----------
private val CardShape = RoundedCornerShape(28.dp)

/** Cartão branco com sombra suave azulada. */
@Composable
fun Panel(modifier: Modifier = Modifier, padding: Dp = 20.dp, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .shadow(18.dp, CardShape, ambientColor = Blue.copy(alpha = 0.10f), spotColor = Blue.copy(alpha = 0.14f)),
        shape = CardShape,
        color = Color.White,
        border = BorderStroke(1.dp, Hairline.copy(alpha = 0.6f)),
    ) {
        Column(Modifier.padding(padding), content = content)
    }
}

@Composable
fun PrimaryButton(text: String, color: Color, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(56.dp)
            .pressable(onClick = onClick)
            .clip(RoundedCornerShape(18.dp))
            .background(Brush.verticalGradient(listOf(color.copy(alpha = 0.92f), color)))
            .semantics { role = Role.Button },
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Color.White, style = MaterialTheme.typography.labelLarge) }
}

/** Etiqueta de toque único (lugares, comida, hábitos, filtros). */
@Composable
fun Chip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = Blue) {
    val bg by animateColorAsState(if (selected) color else Paper, spring(dampingRatio = 1f, stiffness = 500f), label = "chip")
    Box(
        modifier
            .pressable(onClick = onClick)
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(1.dp, if (selected) color else Hairline, RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .semantics { role = Role.Button; this.selected = selected },
    ) {
        // âmbar e verde-água são claros: texto escuro para manter o contraste
        val onColor = if (color == Amber || color == Teal) Ink else Color.White
        Text(text, style = MaterialTheme.typography.bodyMedium, color = if (selected) onColor else Ink, maxLines = 1)
    }
}

/** Número em pt-BR com uma casa (vírgula decimal). */
fun dec1(v: Double): String = String.format(ptBr, "%.1f", v)

/** Rótulo pequeno em caixa alta acima de cada seção. */
@Composable
fun SectionLabel(text: String, color: Color = Muted) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, color = color)
}

/** Cartão simples (título + conteúdo), usado na tela de detalhe. */
@Composable
fun InfoCard(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Panel(modifier) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = Ink)
        androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
        content()
    }
}

@Composable
fun Disclaimer() {
    Text(
        "O NeuroSense registra e mostra seus dados. Não faz diagnóstico e não substitui seu médico. " +
            "Continue tomando seus remédios como prescrito.",
        style = MaterialTheme.typography.bodyMedium,
        color = Muted,
    )
}

/** Gráfico de linha (batimentos de um período). [marker] = linha vertical vermelha. */
@Composable
fun LineChart(
    samples: List<Sample>,
    from: Instant,
    to: Instant,
    modifier: Modifier = Modifier,
    marker: Instant? = null,
    unit: String = "bpm",
) {
    val textColor = Muted.toArgb()
    Canvas(modifier.fillMaxWidth().height(180.dp)) {
        val paint = android.graphics.Paint().apply { color = textColor; textSize = 30f; isAntiAlias = true }
        val left = 70f
        val bottom = size.height - 40f
        val top = 10f
        val w = size.width - left - 10f
        val h = bottom - top
        val span = (to.toEpochMilli() - from.toEpochMilli()).coerceAtLeast(1).toFloat()
        fun x(t: Instant) = left + (t.toEpochMilli() - from.toEpochMilli()) / span * w

        drawLine(Hairline, Offset(left, bottom), Offset(left + w, bottom), 2f)
        drawContext.canvas.nativeCanvas.drawText(time(from), left, size.height - 5f, paint)
        val endLabel = time(to)
        drawContext.canvas.nativeCanvas.drawText(endLabel, left + w - paint.measureText(endLabel), size.height - 5f, paint)

        if (samples.isEmpty()) {
            drawContext.canvas.nativeCanvas.drawText("Sem dados neste período", left + 20f, top + h / 2, paint)
            return@Canvas
        }
        val minV = samples.minOf { it.value }
        val maxV = samples.maxOf { it.value }
        val pad = ((maxV - minV) * 0.1).coerceAtLeast(2.0)
        val lo = minV - pad
        val hi = maxV + pad
        fun y(v: Double) = (bottom - (v - lo) / (hi - lo) * h).toFloat()

        val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 8f))
        drawContext.canvas.nativeCanvas.drawText("${maxV.toInt()}", 5f, y(maxV) + 10f, paint)
        drawContext.canvas.nativeCanvas.drawText("${minV.toInt()}", 5f, y(minV) + 10f, paint)
        drawLine(Hairline, Offset(left, y(maxV)), Offset(left + w, y(maxV)), 2f, pathEffect = dash)
        drawLine(Hairline, Offset(left, y(minV)), Offset(left + w, y(minV)), 2f, pathEffect = dash)

        if (marker != null && !marker.isBefore(from) && !marker.isAfter(to)) {
            val mx = x(marker)
            drawLine(Red, Offset(mx, top), Offset(mx, bottom), 4f, cap = StrokeCap.Round)
        }

        val path = Path()
        samples.forEachIndexed { i, s ->
            val px = x(s.time); val py = y(s.value)
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        drawPath(path, Brush.horizontalGradient(listOf(Blue, BlueDeep)),
            style = Stroke(width = 5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        if (samples.size == 1) drawCircle(Blue, 7f, Offset(x(samples[0].time), y(samples[0].value)))
        drawContext.canvas.nativeCanvas.drawText(unit, left + 8f, top + 26f, paint)
    }
}
