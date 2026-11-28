package br.com.neurosense.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private fun heartPath(w: Float, h: Float) = Path().apply {
    moveTo(w * 0.5f, h * 0.92f)
    cubicTo(w * 0.12f, h * 0.66f, -w * 0.02f, h * 0.36f, w * 0.18f, h * 0.17f)
    cubicTo(w * 0.33f, h * 0.03f, w * 0.47f, h * 0.12f, w * 0.5f, h * 0.27f)
    cubicTo(w * 0.53f, h * 0.12f, w * 0.67f, h * 0.03f, w * 0.82f, h * 0.17f)
    cubicTo(w * 1.02f, h * 0.36f, w * 0.88f, h * 0.66f, w * 0.5f, h * 0.92f)
    close()
}

/**
 * Coração que bate no ritmo de [bpm] (batida dupla "tum-tum", como um coração real).
 * Com animações desligadas no sistema, fica parado.
 */
@Composable
fun BeatingHeart(bpm: Int, modifier: Modifier = Modifier, size: Dp = 132.dp, still: Boolean = false) {
    val period = 60_000 / bpm.coerceIn(40, 180)
    key(period, still) {
        val transition = rememberInfiniteTransition(label = "heart")
        val beat by transition.animateFloat(
            initialValue = 1f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                keyframes {
                    durationMillis = period
                    1f at 0
                    1.14f at (period * 0.10f).toInt()
                    0.97f at (period * 0.22f).toInt()
                    1.07f at (period * 0.32f).toInt()
                    1f at (period * 0.50f).toInt()
                }
            ),
            label = "beat",
        )
        val s = if (still) 1f else beat
        val glow = ((s - 1f) / 0.14f).coerceIn(0f, 1f)

        Canvas(modifier.size(size)) {
            val w = this.size.width
            val h = this.size.height
            // halo pulsante
            drawCircle(
                Brush.radialGradient(listOf(Red.copy(alpha = 0.22f * glow + 0.06f), Color.Transparent),
                    center = Offset(w / 2, h * 0.52f), radius = w * 0.62f),
                radius = w * 0.62f, center = Offset(w / 2, h * 0.52f),
            )
            scale(s, pivot = Offset(w / 2, h * 0.55f)) {
                val inset = w * 0.14f
                val hw = w - inset * 2
                val hh = h - inset * 2
                translateHeart(inset, inset) {
                    val p = heartPath(hw, hh)
                    drawPath(p, Brush.verticalGradient(listOf(Color(0xFFFF5A67), Red, RedDeep), 0f, hh))
                    clipPath(p) {
                        // brilho
                        drawOval(
                            Brush.radialGradient(listOf(Color.White.copy(alpha = 0.55f), Color.Transparent),
                                center = Offset(hw * 0.30f, hh * 0.25f), radius = hw * 0.28f),
                            topLeft = Offset(hw * 0.08f, hh * 0.08f), size = Size(hw * 0.44f, hh * 0.34f),
                        )
                    }
                    // linha de pulso branca
                    val ecg = Path().apply {
                        moveTo(hw * 0.14f, hh * 0.50f)
                        lineTo(hw * 0.36f, hh * 0.50f)
                        lineTo(hw * 0.43f, hh * 0.34f)
                        lineTo(hw * 0.52f, hh * 0.68f)
                        lineTo(hw * 0.60f, hh * 0.44f)
                        lineTo(hw * 0.65f, hh * 0.50f)
                        lineTo(hw * 0.86f, hh * 0.50f)
                    }
                    drawPath(ecg, Color.White, style = Stroke(width = hw * 0.045f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
        }
    }
}

private inline fun DrawScope.translateHeart(x: Float, y: Float, block: DrawScope.() -> Unit) {
    drawContext.transform.translate(x, y)
    block()
    drawContext.transform.translate(-x, -y)
}

/** Ícone de cápsula metade vermelha, metade azul. */
@Composable
fun PillIcon(modifier: Modifier = Modifier, size: Dp = 44.dp) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        drawCircle(BlueSoft, radius = w / 2)
        rotate(-45f) {
            val pw = w * 0.62f
            val ph = h * 0.28f
            val left = (w - pw) / 2
            val top = (h - ph) / 2
            val r = CornerRadius(ph / 2, ph / 2)
            drawRoundRect(Blue, Offset(left, top), Size(pw, ph), r)
            clipPath(Path().apply { addRect(androidx.compose.ui.geometry.Rect(left, top, left + pw / 2, top + ph)) }) {
                drawRoundRect(Red, Offset(left, top), Size(pw, ph), r)
            }
            drawRoundRect(Color.White.copy(alpha = 0.45f), Offset(left + ph * 0.35f, top + ph * 0.18f),
                Size(pw * 0.38f, ph * 0.18f), CornerRadius(ph * 0.09f))
        }
    }
}

/** Pequeno gráfico de linha (sem eixos) para o card do coração. */
@Composable
fun Sparkline(values: List<Double>, modifier: Modifier = Modifier, color: Color = Blue) {
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        val lo = values.min() - 2
        val hi = values.max() + 2
        val step = size.width / (values.size - 1)
        val p = Path()
        values.forEachIndexed { i, v ->
            val x = i * step
            val y = (size.height - (v - lo) / (hi - lo) * size.height).toFloat()
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        val fill = Path().apply { addPath(p); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
        drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.18f), Color.Transparent)))
        drawPath(p, color, style = Stroke(width = 4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
