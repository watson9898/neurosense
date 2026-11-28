package br.com.neurosense.data

import kotlin.math.roundToInt

/**
 * Uma leitura do relógio. [motion] 0–100 (0 = parado), [rmssd] em ms, [tremor] 0–100 (vibração rápida
 * do pulso, 3–12 Hz), [eda] condutância da pele (suor) em µS, [skin] temperatura da pele em °C.
 * null = o relógio não enviou.
 */
data class LivePoint(
    val t: Long,
    val hr: Int,
    val motion: Int? = null,
    val rmssd: Int? = null,
    val tremor: Int? = null,
    val eda: Double? = null,
    val skin: Double? = null,
)

/** Limiares do "estado do corpo". Tudo em um lugar só; mudou aqui, atualize os testes. */
object BodyConfig {
    const val DEFAULT_REST = 65.0
    /** Quantos bpm acima do repouso equivalem a ativação 100. */
    const val DEFAULT_SPAN = 40.0
    const val MIN_SPAN = 30.0
    const val MAX_SPAN = 60.0
    /** Minutos de leitura para considerar o "seu normal" aprendido. */
    const val MIN_BASELINE_MINUTES = 120
    const val REST_PERCENTILE = 0.10
    const val TOP_PERCENTILE = 0.95

    /** Movimento (0–100): abaixo de STILL = parado; acima de MOVING = em movimento. */
    const val MOTION_STILL = 10.0
    const val MOTION_MOVING = 40.0
    /** Quanto da subida de batimento o movimento "explica" quando está em MOVING. */
    const val MOTION_DISCOUNT = 0.8

    const val SMOOTH_MS = 30_000L
    const val TREND_FROM_MS = 240_000L
    const val TREND_TO_MS = 330_000L
    /** Subida de bpm em ~5 min, parado, que conta como "subida rápida". */
    const val RAPID_RISE_BPM = 15
    const val RAPID_RISE_BONUS = 15
    /** Queda de HRV (RMSSD) em relação ao habitual, em %. */
    const val HRV_DROP_PCT = 30.0
    const val HRV_BONUS = 10

    const val BALANCED = 20
    const val ACTIVATED = 45
    const val HIGH = 70
}

/** O "normal" da pessoa: batimento de repouso e a faixa até o topo habitual. */
data class Baseline(
    val rest: Double = BodyConfig.DEFAULT_REST,
    val span: Double = BodyConfig.DEFAULT_SPAN,
    /** false = referência provisória (poucos dados). */
    val learned: Boolean = false,
    val rmssd: Double? = null,
)

enum class BodyLevel(val label: String) {
    NO_DATA("Sem leitura"),
    CALM("Calmo"),
    BALANCED("Equilibrado"),
    ACTIVATED("Ativado"),
    HIGH("Muito ativado"),
    MOVING("Em movimento"),
}

/**
 * Leitura do corpo em um instante.
 * [activation] = quanto o batimento está acima do repouso (0–100).
 * [stress] = "tensão do corpo": a ativação que o movimento NÃO explica (0–100).
 */
data class BodyState(
    val level: BodyLevel = BodyLevel.NO_DATA,
    val stress: Int = 0,
    val activation: Int = 0,
    val hr: Int = 0,
    val restDelta: Int = 0,
    val trend: Int? = null,
    val motion: Int? = null,
    val rmssd: Int? = null,
    val reasons: List<String> = emptyList(),
    val at: Long = 0L,
)

/** Transforma as leituras do relógio em um estado legível. Não diagnostica: só compara com o seu normal. */
object BodyEngine {

    fun percentile(sorted: List<Double>, p: Double): Double {
        if (sorted.isEmpty()) return Double.NaN
        val idx = (p * (sorted.size - 1)).roundToInt().coerceIn(0, sorted.size - 1)
        return sorted[idx]
    }

    /**
     * [restingMinutes] = batimento médio por minuto, só de minutos parados (ou sem dado de movimento).
     * [hcResting] = batimento de repouso informado pelo Health Connect, se houver.
     */
    fun baseline(restingMinutes: List<Double>, hcResting: Double? = null, rmssd: List<Double> = emptyList()): Baseline {
        val c = BodyConfig
        val hrv = if (rmssd.size >= 10) rmssd.sorted()[rmssd.size / 2] else null
        val sorted = restingMinutes.sorted()
        return when {
            sorted.size >= c.MIN_BASELINE_MINUTES -> {
                val rest = percentile(sorted, c.REST_PERCENTILE)
                val span = (percentile(sorted, c.TOP_PERCENTILE) - rest).coerceIn(c.MIN_SPAN, c.MAX_SPAN)
                Baseline(rest, span, learned = true, rmssd = hrv)
            }
            hcResting != null && hcResting in 35.0..120.0 -> Baseline(hcResting, c.DEFAULT_SPAN, learned = true, rmssd = hrv)
            sorted.size >= 5 -> Baseline(percentile(sorted, c.REST_PERCENTILE), c.DEFAULT_SPAN, learned = false, rmssd = hrv)
            else -> Baseline(rmssd = hrv)
        }
    }

    fun activation(hr: Double, b: Baseline): Double = ((hr - b.rest) / b.span * 100).coerceIn(0.0, 100.0)

    /** 0 = parado, 1 = claramente em movimento. */
    fun motionFactor(motion: Double?): Double {
        if (motion == null) return 0.0
        val c = BodyConfig
        return ((motion - c.MOTION_STILL) / (c.MOTION_MOVING - c.MOTION_STILL)).coerceIn(0.0, 1.0)
    }

    /** Tensão de um ponto isolado (usada no histórico, sem tendência). */
    fun stress(hr: Double, motion: Double?, b: Baseline): Double =
        activation(hr, b) * (1 - BodyConfig.MOTION_DISCOUNT * motionFactor(motion))

    /** [window] = leituras dos últimos ~6 min (qualquer ordem). */
    fun evaluate(window: List<LivePoint>, now: Long, b: Baseline): BodyState {
        val c = BodyConfig
        val recent = window.filter { now - it.t in 0..c.SMOOTH_MS }
        if (recent.isEmpty()) return BodyState(at = now)

        val hr = recent.map { it.hr }.average()
        val motion = window.filter { now - it.t in 0..60_000L }.mapNotNull { it.motion }.takeIf { it.isNotEmpty() }?.average()
        val old = window.filter { now - it.t in c.TREND_FROM_MS..c.TREND_TO_MS }
        val trend = if (old.size >= 3) (hr - old.map { it.hr }.average()).roundToInt() else null
        val rmssd = recent.lastOrNull { it.rmssd != null }?.rmssd

        val mf = motionFactor(motion)
        val activation = activation(hr, b)
        var stress = activation * (1 - c.MOTION_DISCOUNT * mf)
        val reasons = mutableListOf<String>()
        val delta = (hr - b.rest).roundToInt()

        reasons += if (delta >= 8) "Batimento $delta bpm acima do seu repouso (${b.rest.roundToInt()} bpm)"
        else "Batimento perto do seu repouso (${b.rest.roundToInt()} bpm)"

        if (motion != null) {
            reasons += when {
                mf >= 0.6 -> "Você está em movimento: a subida vem do esforço"
                mf > 0.0 -> "Movimento leve: parte da subida vem do esforço"
                else -> "Corpo parado"
            }
        }
        if (trend != null && trend >= c.RAPID_RISE_BPM && mf < 0.3) {
            stress += c.RAPID_RISE_BONUS
            reasons += "Subida rápida: +$trend bpm em 5 min sem movimento"
        }
        val base = b.rmssd
        if (rmssd != null && base != null && base > 0 && (base - rmssd) / base * 100 >= c.HRV_DROP_PCT) {
            stress += c.HRV_BONUS
            reasons += "Variabilidade (HRV) abaixo do seu habitual: $rmssd ms vs ${base.roundToInt()} ms"
        }
        if (!b.learned) reasons += "Referência provisória: ainda aprendendo o seu normal"

        val s = stress.coerceIn(0.0, 100.0).roundToInt()
        val level = when {
            mf >= 0.6 -> BodyLevel.MOVING
            s >= c.HIGH -> BodyLevel.HIGH
            s >= c.ACTIVATED -> BodyLevel.ACTIVATED
            s >= c.BALANCED -> BodyLevel.BALANCED
            else -> BodyLevel.CALM
        }
        return BodyState(level, s, activation.roundToInt(), hr.roundToInt(), delta, trend, motion?.roundToInt(), rmssd, reasons, now)
    }
}
