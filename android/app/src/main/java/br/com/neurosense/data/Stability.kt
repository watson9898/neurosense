package br.com.neurosense.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

enum class StabilityLevel { COLLECTING, STABLE, ATTENTION, UNSTABLE }

/** Um motivo exibido ao usuário. [ok] = dentro do normal. */
data class Reason(val ok: Boolean, val text: String)

data class Stability(val level: StabilityLevel, val reasons: List<Reason>)

/**
 * Compara os últimos 3 dias com o "normal" da própria pessoa (dias 4 a 14 atrás).
 * Não diagnostica: só aponta o que desviou do habitual. Limiares em [StabilityConfig].
 */
object StabilityConfig {
    const val RECENT_DAYS = 3L
    const val BASELINE_DAYS = 14L
    const val MIN_BASELINE_HR_DAYS = 4
    const val MIN_BASELINE_STRESS_DAYS = 3
    /** Batimento médio recente acima do normal, em %. */
    const val HR_DEVIATION_PCT = 10.0
    /** Subida da tensão média diária (escala 0–100) considerada relevante. */
    const val STRESS_RISE = 12.0
    /** Mínimo de episódios em 7 dias para contar como aumento. */
    const val MIN_EPISODES_WEEK = 2
}

object StabilityEngine {

    /** [dailyStress] = tensão média do corpo por dia (0–100), medida pelo relógio. */
    fun evaluate(
        today: LocalDate,
        dailyHr: Map<LocalDate, Double>,
        dailyStress: Map<LocalDate, Double>,
        episodes: List<Episode>,
        zone: ZoneId,
    ): Stability {
        val c = StabilityConfig
        val recent = (0 until c.RECENT_DAYS).map { today.minusDays(it) }.toSet()
        val base = (c.RECENT_DAYS until c.BASELINE_DAYS).map { today.minusDays(it) }.toSet()
        fun dayOf(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

        val reasons = mutableListOf<Reason>()
        var points = 0
        var hasBaseline = false

        // 1. batimentos
        val hrBase = dailyHr.filterKeys { it in base }.values.sorted()
        val hrRecent = dailyHr.filterKeys { it in recent }.values
        if (hrBase.size >= c.MIN_BASELINE_HR_DAYS && hrRecent.isNotEmpty()) {
            hasBaseline = true
            val median = hrBase[hrBase.size / 2]
            val avg = hrRecent.average()
            val pct = (avg - median) / median * 100
            if (pct >= c.HR_DEVIATION_PCT) {
                points++
                reasons += Reason(false, "Batimento médio ${pct.roundToInt()}% acima do seu normal (${avg.roundToInt()} vs ${median.roundToInt()} bpm)")
            } else {
                reasons += Reason(true, "Batimentos dentro do seu normal (${avg.roundToInt()} bpm)")
            }
        }

        // 2. tensão do corpo (medida pelo relógio)
        val stressBase = dailyStress.filterKeys { it in base }.values
        val stressRecent = dailyStress.filterKeys { it in recent }.values
        if (stressBase.size >= c.MIN_BASELINE_STRESS_DAYS && stressRecent.isNotEmpty()) {
            hasBaseline = true
            val rise = stressRecent.average() - stressBase.average()
            if (rise >= c.STRESS_RISE) {
                points++
                reasons += Reason(false, "Tensão do corpo acima do seu habitual (${stressRecent.average().roundToInt()} vs ${stressBase.average().roundToInt()})")
            } else {
                reasons += Reason(true, "Tensão do corpo dentro do seu habitual")
            }
        }

        // 3. episódios
        val week = (0L until 7L).map { today.minusDays(it) }.toSet()
        val prevWeek = (7L until 14L).map { today.minusDays(it) }.toSet()
        val epWeek = episodes.count { dayOf(it.startedAt) in week }
        val epPrev = episodes.count { dayOf(it.startedAt) in prevWeek }
        if (epWeek >= c.MIN_EPISODES_WEEK && epWeek > epPrev) {
            points++
            reasons += Reason(false, "$epWeek episódios nos últimos 7 dias (semana anterior: $epPrev)")
        } else if (episodes.isNotEmpty()) {
            reasons += Reason(true, "$epWeek episódio(s) nos últimos 7 dias")
        }

        // 4. evento intenso recente
        val severe = episodes.any { dayOf(it.startedAt) in recent && it.symptoms.any { s -> s in SEVERE_SYMPTOMS } }
        if (severe) {
            points += 2
            reasons += Reason(false, "Convulsão ou desmaio registrado nos últimos 3 dias")
        }

        val level = when {
            points >= 2 -> StabilityLevel.UNSTABLE
            points == 1 -> StabilityLevel.ATTENTION
            !hasBaseline -> StabilityLevel.COLLECTING
            else -> StabilityLevel.STABLE
        }
        return Stability(level, reasons)
    }
}
