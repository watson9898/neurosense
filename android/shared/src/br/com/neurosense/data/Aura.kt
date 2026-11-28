package br.com.neurosense.data

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Limiares do aviso de "sinais coincidindo". São pontos de partida de engenharia, NÃO valores clínicos:
 * cada sinal é comparado com os seus próprios minutos anteriores, e devem ser ajustados depois de
 * alguns episódios reais registrados. Mudou aqui, atualize os testes.
 */
object AuraConfig {
    /** Janela considerada "agora". */
    const val NOW_MS = 30_000L
    /** Referência: o que o corpo mostrava entre 1,5 e 10 min atrás. */
    const val REF_FROM_MS = 90_000L
    const val REF_TO_MS = 600_000L
    const val MIN_REF_POINTS = 10

    /** Suor: condutância da pele (EDA) subindo pelo menos isto em relação à referência. */
    const val EDA_RISE_PCT = 25.0
    const val EDA_MIN_RISE = 0.05
    /** Pele esquentando ou esfriando: variação em °C em relação à referência. */
    const val SKIN_DELTA_C = 0.4
    /** Tremor: índice 0–100 acima do mínimo E deste múltiplo da referência. */
    const val TREMOR_MIN = 12
    const val TREMOR_RATIO = 2.5
    /** Tensão do corpo (0–100) parado. */
    const val TENSION_MIN = BodyConfig.ACTIVATED

    /** Quantos sinais precisam aparecer juntos para avisar. */
    const val MIN_SIGNS = 2
    /** Por quanto tempo precisam continuar juntos antes de apitar. */
    const val HOLD_MS = 15_000L
    /** Intervalo mínimo entre dois avisos. */
    const val COOLDOWN_MS = 10 * 60_000L
    /** Um aviso conta como "confirmado" se houver episódio registrado nesta janela em volta dele. */
    const val CONFIRM_BEFORE_MS = 5 * 60_000L
    const val CONFIRM_AFTER_MS = 30 * 60_000L
}

/** Como o aviso se manifesta. Escolhido pela pessoa no celular ou no relógio. */
enum class AlarmMode(val label: String, val sound: Boolean, val vibrate: Boolean) {
    BOTH("Som e vibração", true, true),
    SOUND("Só som", true, false),
    VIBRATION("Só vibração", false, true),
    SILENT("Silencioso", false, false);

    companion object {
        fun of(name: String?): AlarmMode = entries.firstOrNull { it.name == name } ?: BOTH
    }
}

enum class Sign(val label: String, val short: String) {
    SWEAT("Suor", "suor"),
    HEAT("Pele esquentando", "pele quente"),
    COLD("Pele esfriando", "pele fria"),
    TREMOR("Tremor", "tremor"),
    TENSION("Tensão do corpo", "tensão"),
}

/**
 * Os sinais que a pessoa relata antes de um déjà vu, lidos agora.
 * [available] = sinais que o relógio está enviando e que já têm referência para comparar.
 */
data class AuraState(
    val active: List<Sign> = emptyList(),
    val reasons: List<String> = emptyList(),
    val available: Set<Sign> = emptySet(),
    val eda: Double? = null,
    val edaRisePct: Int? = null,
    val skin: Double? = null,
    val skinDelta: Double? = null,
    val tremor: Int? = null,
    val moving: Boolean = false,
    /** true = sinais suficientes juntos, com o corpo parado. */
    val coinciding: Boolean = false,
    val at: Long = 0L,
)

/** Um aviso disparado. [falseAlarm] = a pessoa marcou que não sentiu nada. */
data class AlertLog(val at: Long, val signs: List<String>, val falseAlarm: Boolean = false)

/** Compara suor, temperatura da pele, tremor e tensão com os minutos anteriores. Não diagnostica. */
object AuraEngine {

    private fun median(v: List<Double>): Double? = if (v.isEmpty()) null else v.sorted()[v.size / 2]

    /** [window] = leituras dos últimos ~10 min; [body] = estado calculado pelo [BodyEngine] no mesmo instante. */
    fun evaluate(window: List<LivePoint>, body: BodyState, now: Long): AuraState {
        val c = AuraConfig
        val recent = window.filter { now - it.t in 0..c.NOW_MS }
        if (recent.isEmpty()) return AuraState(at = now)
        val ref = window.filter { now - it.t in c.REF_FROM_MS..c.REF_TO_MS }

        fun refOf(pick: (LivePoint) -> Double?): Double? =
            ref.mapNotNull(pick).takeIf { it.size >= c.MIN_REF_POINTS }?.let(::median)
        fun nowOf(pick: (LivePoint) -> Double?): Double? = recent.mapNotNull(pick).takeIf { it.isNotEmpty() }?.average()

        val active = mutableListOf<Sign>()
        val reasons = mutableListOf<String>()
        val available = mutableSetOf<Sign>()
        val moving = body.level == BodyLevel.MOVING

        // suor: condutância da pele subindo
        val eda = nowOf { it.eda }
        val edaRef = refOf { it.eda }
        var edaRise: Int? = null
        if (eda != null && edaRef != null && edaRef > 0) {
            available += Sign.SWEAT
            val pct = (eda - edaRef) / edaRef * 100
            edaRise = pct.roundToInt()
            if (pct >= c.EDA_RISE_PCT && eda - edaRef >= c.EDA_MIN_RISE) {
                active += Sign.SWEAT
                reasons += "Suor: condutância da pele ${edaRise}% acima dos minutos anteriores"
            }
        }

        // temperatura da pele
        val skin = nowOf { it.skin }
        val skinRef = refOf { it.skin }
        var skinDelta: Double? = null
        if (skin != null && skinRef != null) {
            available += Sign.HEAT
            available += Sign.COLD
            val d = skin - skinRef
            skinDelta = d
            val txt = String.format(java.util.Locale("pt", "BR"), "%.1f", abs(d))
            if (d >= c.SKIN_DELTA_C) { active += Sign.HEAT; reasons += "Pele $txt °C mais quente que nos minutos anteriores" }
            if (d <= -c.SKIN_DELTA_C) { active += Sign.COLD; reasons += "Pele $txt °C mais fria que nos minutos anteriores" }
        }

        // tremor: vibração rápida do pulso sem movimento amplo
        val tremor = nowOf { it.tremor?.toDouble() }
        val tremorRef = refOf { it.tremor?.toDouble() }
        if (tremor != null && tremorRef != null) {
            available += Sign.TREMOR
            if (!moving && tremor >= c.TREMOR_MIN && tremor >= tremorRef * c.TREMOR_RATIO) {
                active += Sign.TREMOR
                reasons += "Tremor no pulso acima do seu habitual, sem movimento amplo"
            }
        }

        // tensão: batimento acima do repouso que o movimento não explica
        if (body.level != BodyLevel.NO_DATA) {
            available += Sign.TENSION
            if (!moving && body.stress >= c.TENSION_MIN) {
                active += Sign.TENSION
                reasons += "Tensão do corpo em ${body.stress} de 100, parado"
            }
        }

        return AuraState(
            active = active, reasons = reasons, available = available,
            eda = eda, edaRisePct = edaRise, skin = skin, skinDelta = skinDelta, tremor = tremor?.roundToInt(),
            moving = moving,
            // em exercício, suor + calor + batimento alto são esperados: não avisa
            coinciding = !moving && active.size >= c.MIN_SIGNS,
            at = now,
        )
    }

    /** Avisos que tiveram um episódio registrado por perto. */
    fun confirmed(alerts: List<AlertLog>, episodes: List<Episode>): Int = alerts.count { a ->
        !a.falseAlarm && episodes.any { it.startedAt in (a.at - AuraConfig.CONFIRM_BEFORE_MS)..(a.at + AuraConfig.CONFIRM_AFTER_MS) }
    }
}

/** Decide a hora de apitar: os sinais precisam ficar juntos por um tempo, e há um intervalo entre avisos. */
class AuraTracker {
    private var since = 0L
    private var lastAlert = 0L

    fun step(coinciding: Boolean, now: Long): Boolean {
        if (!coinciding) { since = 0L; return false }
        if (since == 0L) since = now
        if (now - since >= AuraConfig.HOLD_MS && (lastAlert == 0L || now - lastAlert >= AuraConfig.COOLDOWN_MS)) {
            lastAlert = now
            return true
        }
        return false
    }

    fun reset() { since = 0L }
}
