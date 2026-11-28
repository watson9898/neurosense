package br.com.neurosense.live

import br.com.neurosense.data.Baseline
import br.com.neurosense.data.BodyEngine
import br.com.neurosense.data.ContextEntry
import br.com.neurosense.data.CorrelationConfig
import br.com.neurosense.data.CorrelationEngine
import br.com.neurosense.data.CorrelationInput
import br.com.neurosense.data.DoseLog
import br.com.neurosense.data.Episode
import br.com.neurosense.data.Finding
import br.com.neurosense.data.FoodEffect
import br.com.neurosense.data.Medication
import br.com.neurosense.data.MinutePoint
import br.com.neurosense.data.Series
import br.com.neurosense.data.Signature
import br.com.neurosense.health.HealthRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Tudo o que a tela inicial mostra sobre padrões. A chave "" dos mapas = todos os sintomas. */
class Insights(
    val series: Series,
    val today: List<MinutePoint>,
    val dailyHr: Map<LocalDate, Double>,
    val dailyStress: Map<LocalDate, Double>,
    val findings: Map<String, List<Finding>>,
    val signatures: Map<String, Signature>,
    val foodEffects: List<FoodEffect>,
    /** Dias com leitura do relógio no período analisado. */
    val sensorDays: Int,
    val periodDays: Int,
)

/** Junta histórico do relógio, Health Connect e registros, e roda o motor de correlação. */
object InsightsRepo {
    private const val DAY = 86_400_000L
    private const val HC_DAYS = 14L
    private val dayFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    // os dias anteriores a hoje só mudam quando o dia vira (ou o relógio descarrega leituras atrasadas)
    private var pastKey = ""
    private var past: List<MinutePoint> = emptyList()

    fun invalidate() { pastKey = "" }

    /** [health] = null quando não há permissão de batimentos no Health Connect. */
    suspend fun load(
        health: HealthRepo?,
        readSleep: Boolean,
        baseline: Baseline,
        episodes: List<Episode>,
        entries: List<ContextEntry>,
        meds: List<Medication>,
        doses: List<DoseLog>,
    ): Insights = withContext(Dispatchers.IO) {
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val midnight = LocalDate.now().atStartOfDay(zone).toInstant().toEpochMilli()
        val horizon = now - CorrelationConfig.MAX_DAYS * DAY

        val key = "${LocalDate.now()}|${health != null}|${baseline.rest.toInt()}|${baseline.span.toInt()}"
        if (key != pastKey) {
            past = merged(SensorLog.minutes(horizon, midnight - 1, baseline), health, midnight - HC_DAYS * DAY, midnight - 1, baseline)
            pastKey = key
        }
        val today = merged(SensorLog.minutes(midnight, now, baseline), health, midnight, now, baseline)
        val series = Series(past + today)

        val first = listOfNotNull(
            series.points.firstOrNull()?.minute?.times(60_000),
            episodes.minOfOrNull { it.startedAt },
            entries.minOfOrNull { it.at },
        ).minOrNull() ?: now
        val from = maxOf(first, horizon)

        val sleep = if (health != null && readSleep) {
            runCatching {
                health.sleep(Instant.ofEpochMilli(from - DAY), Instant.ofEpochMilli(now))
                    .groupBy { it.end.atZone(zone).toLocalDate() }
                    .mapValues { (_, v) -> v.sumOf { it.duration.toMinutes() } / 60.0 }
            }.getOrElse { emptyMap() }
        } else emptyMap()

        // dias (até ontem) em que havia remédio cadastrado, e os que tiveram alguma dose não marcada
        val medDays = HashSet<LocalDate>()
        val missed = HashSet<LocalDate>()
        var day = Instant.ofEpochMilli(from).atZone(zone).toLocalDate()
        val yesterday = LocalDate.now().minusDays(1)
        while (!day.isAfter(yesterday)) {
            val active = meds.filter { Instant.ofEpochMilli(it.id).atZone(zone).toLocalDate().isBefore(day) }
            if (active.isNotEmpty()) {
                medDays += day
                val k = dayFmt.format(day)
                if (active.any { m -> m.times.any { t -> doses.none { it.medId == m.id && it.day == k && it.time == t } } }) missed += day
            }
            day = day.plusDays(1)
        }

        val input = CorrelationInput(from, now, episodes, entries, series.hourlyStress(), sleep, medDays, missed, zone)
        val exposures = CorrelationEngine.exposures(input)
        val inPeriod = episodes.filter { it.startedAt in from..now }
        val keys = listOf("") + inPeriod.flatMap { it.symptoms }.groupingBy { it }.eachCount()
            .filterValues { it >= CorrelationConfig.MIN_EPISODES }.keys
        val findings = keys.associateWith { k -> CorrelationEngine.analyze(input, k.ifEmpty { null }, exposures) }
        val signatures = keys.mapNotNull { k ->
            CorrelationEngine.signature(inPeriod, series, k.ifEmpty { null })?.let { k to it }
        }.toMap()

        Insights(
            series = series,
            today = today,
            dailyHr = series.daily(zone) { it.hr },
            dailyStress = series.daily(zone) { it.stress },
            findings = findings,
            signatures = signatures,
            foodEffects = CorrelationEngine.foodEffects(entries.filter { it.at >= from }, series),
            sensorDays = series.points.map { it.minute / 1440 }.distinct().size,
            periodDays = ((now - from) / DAY).toInt() + 1,
        )
    }

    /** Completa os minutos sem leitura direta do relógio com o que o Health Connect tiver. */
    private suspend fun merged(own: List<MinutePoint>, health: HealthRepo?, fromMs: Long, toMs: Long, b: Baseline): List<MinutePoint> {
        if (health == null) return own
        val hc = runCatching { health.heartRate(Instant.ofEpochMilli(fromMs), Instant.ofEpochMilli(toMs)) }.getOrElse { emptyList() }
        if (hc.isEmpty()) return own
        val have = own.mapTo(HashSet()) { it.minute }
        val extra = hc.groupBy { it.time.toEpochMilli() / 60_000 }.filterKeys { it !in have }.map { (minute, list) ->
            val hr = list.sumOf { it.value } / list.size
            MinutePoint(minute, hr, BodyEngine.stress(hr, null, b))
        }
        return (own + extra).sortedBy { it.minute }
    }
}
