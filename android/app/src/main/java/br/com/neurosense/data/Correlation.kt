package br.com.neurosense.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Média de um minuto de leituras. [minute] = epoch em minutos. */
data class MinutePoint(val minute: Long, val hr: Double, val stress: Double, val motion: Double? = null)

/** Série por minuto, ordenada, com buscas rápidas por intervalo. */
class Series(points: List<MinutePoint>) {
    val points: List<MinutePoint> = points.sortedBy { it.minute }

    private fun lowerBound(minute: Long): Int {
        var lo = 0
        var hi = points.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (points[mid].minute < minute) lo = mid + 1 else hi = mid
        }
        return lo
    }

    fun slice(fromMs: Long, toMs: Long): List<MinutePoint> {
        val a = lowerBound(fromMs / 60_000)
        val b = lowerBound(toMs / 60_000)
        return if (a >= b) emptyList() else points.subList(a, b)
    }

    /** Média de [sel] em [fromMs, toMs); null se houver menos de [minMinutes] minutos de dados. */
    fun mean(fromMs: Long, toMs: Long, minMinutes: Int = 5, sel: (MinutePoint) -> Double): Double? {
        val s = slice(fromMs, toMs)
        return if (s.size < minMinutes) null else s.sumOf(sel) / s.size
    }

    /** Tensão média por hora (epoch em horas); só horas com 10+ minutos de leitura. */
    fun hourlyStress(): Map<Long, Double> =
        points.groupBy { it.minute / 60 }.filterValues { it.size >= 10 }.mapValues { (_, v) -> v.sumOf { it.stress } / v.size }

    fun daily(zone: ZoneId, minMinutes: Int = 30, sel: (MinutePoint) -> Double): Map<LocalDate, Double> =
        points.groupBy { Instant.ofEpochSecond(it.minute * 60).atZone(zone).toLocalDate() }
            .filterValues { it.size >= minMinutes }
            .mapValues { (_, v) -> v.sumOf(sel) / v.size }
}

object CorrelationConfig {
    const val MAX_DAYS = 60L
    /** Mínimo de episódios para começar a procurar padrões. */
    const val MIN_EPISODES = 3
    /** Janela, em horas, em que um alimento "conta" depois de ingerido. */
    const val FOOD_WINDOW_H = 6
    const val HABIT_WINDOW_H = 24
    /** Um lugar marcado vale até o próximo, no máximo estas horas. */
    const val PLACE_MAX_H = 12
    const val SHORT_SLEEP_H = 6.0
    /** Tensão média da hora anterior considerada alta. */
    const val HIGH_STRESS = 50.0
    const val P_STRONG = 0.05
    const val P_POSSIBLE = 0.20
    /** Reação do corpo a um alimento: antes = 60 min; depois = de 15 a 120 min. */
    const val FOOD_BEFORE_MIN = 60L
    const val FOOD_AFTER_FROM_MIN = 15L
    const val FOOD_AFTER_TO_MIN = 120L
    const val FOOD_MIN_ENTRIES = 3
    const val FOOD_DELTA = 8.0
    const val SIGNATURE_MIN = 30L
}

enum class FactorKind { FOOD, HABIT, PLACE, TIME, SLEEP, MEDS, STRESS }
enum class Evidence { STRONG, POSSIBLE, WEAK }
enum class Direction { MORE, FEWER }

/** Em quais horas um fator esteve presente. [observed] = horas em que dava para saber (null = todas). */
class Exposure(
    val kind: FactorKind,
    val label: String,
    val exposed: Set<Long>,
    val observed: Set<Long>? = null,
    val occasions: Int = 0,
)

/**
 * Uma hipótese: episódios aconteceram mais (ou menos) vezes que o esperado nas horas com o fator.
 * [ratio] = observado / esperado. [p] = chance de ver isso por acaso (binomial).
 */
data class Finding(
    val kind: FactorKind,
    val label: String,
    val episodesExposed: Int,
    val episodesTotal: Int,
    val exposedHours: Int,
    val observedHours: Int,
    val occasions: Int,
    val ratio: Double,
    val p: Double,
    val evidence: Evidence,
    val direction: Direction,
) {
    /** Fração do tempo com o fator = fração de episódios esperada se não houvesse relação. */
    val expectedShare: Double get() = exposedHours.toDouble() / observedHours
    val observedShare: Double get() = if (episodesTotal == 0) 0.0 else episodesExposed.toDouble() / episodesTotal
}

class CorrelationInput(
    val fromMs: Long,
    val toMs: Long,
    val episodes: List<Episode>,
    val entries: List<ContextEntry>,
    val hourlyStress: Map<Long, Double>,
    val sleepHoursByDay: Map<LocalDate, Double>,
    /** Dias em que havia remédio cadastrado, e os dias (dentre esses) com dose esquecida. */
    val medDays: Set<LocalDate>,
    val missedDoseDays: Set<LocalDate>,
    val zone: ZoneId,
)

/** Reação do corpo a um alimento: variação média da tensão depois de ingerir. */
data class FoodEffect(val label: String, val n: Int, val delta: Double)

/** Como o corpo estava nos 30 min antes dos episódios, comparado ao habitual. */
data class Signature(val n: Int, val preStress: Double, val usualStress: Double, val preHr: Double, val usualHr: Double)

/**
 * Procura padrões entre episódios e contexto (comida, hábitos, lugar, horário, sono, remédio, tensão).
 * Método: divide o período em horas; para cada fator compara a fração de episódios que caiu nas horas
 * "com o fator" com a fração do tempo que essas horas representam. São hipóteses, não causas.
 */
object CorrelationEngine {
    private const val HOUR = 3_600_000L
    val TIME_BUCKETS = listOf("Madrugada (0h–6h)", "Manhã (6h–12h)", "Tarde (12h–18h)", "Noite (18h–24h)")

    /** P(X >= k) para X ~ Binomial(n, p). */
    fun binomialUpper(k: Int, n: Int, p: Double): Double {
        if (k <= 0) return 1.0
        if (k > n) return 0.0
        if (p <= 0.0) return 0.0
        if (p >= 1.0) return 1.0
        var pmf = Math.pow(1 - p, n.toDouble())
        var below = 0.0
        for (i in 0 until k) {
            below += pmf
            pmf = pmf * (n - i) / (i + 1) * p / (1 - p)
        }
        return (1 - below).coerceIn(0.0, 1.0)
    }

    /** P(X <= k). */
    fun binomialLower(k: Int, n: Int, p: Double): Double = (1 - binomialUpper(k + 1, n, p)).coerceIn(0.0, 1.0)

    private fun dayHours(day: LocalDate, zone: ZoneId): LongRange {
        val start = day.atStartOfDay(zone).toEpochSecond() / 3600
        return start until start + 24
    }

    fun exposures(i: CorrelationInput): List<Exposure> {
        val c = CorrelationConfig
        val h0 = i.fromMs / HOUR
        val h1 = i.toMs / HOUR
        val out = mutableListOf<Exposure>()

        // comida e hábitos: valem por uma janela depois do registro
        for (kind in listOf(EntryKind.FOOD, EntryKind.HABIT)) {
            val list = i.entries.filter { it.kind == kind && it.at in i.fromMs..i.toMs }
            if (list.isEmpty()) continue
            val observed = (list.minOf { it.at } / HOUR..h1).toSet()
            val window = if (kind == EntryKind.FOOD) c.FOOD_WINDOW_H else c.HABIT_WINDOW_H
            list.groupBy { it.label }.forEach { (label, es) ->
                val exposed = HashSet<Long>()
                es.forEach { e ->
                    val h = e.at / HOUR
                    for (x in h until h + window) if (x <= h1) exposed += x
                }
                out += Exposure(if (kind == EntryKind.FOOD) FactorKind.FOOD else FactorKind.HABIT, label, exposed, observed, es.size)
            }
        }

        // lugares: valem até o próximo lugar marcado
        val places = i.entries.filter { it.kind == EntryKind.PLACE && it.at in i.fromMs..i.toMs }.sortedBy { it.at }
        if (places.isNotEmpty()) {
            val observed = HashSet<Long>()
            val byLabel = HashMap<String, HashSet<Long>>()
            val count = HashMap<String, Int>()
            places.forEachIndexed { idx, e ->
                val start = e.at / HOUR
                val next = places.getOrNull(idx + 1)?.at?.div(HOUR) ?: (h1 + 1)
                val end = minOf(maxOf(next, start + 1), start + c.PLACE_MAX_H, h1 + 1)
                val set = byLabel.getOrPut(e.label) { HashSet() }
                for (x in start until end) { set += x; observed += x }
                count[e.label] = (count[e.label] ?: 0) + 1
            }
            byLabel.forEach { (label, set) -> out += Exposure(FactorKind.PLACE, label, set, observed, count[label] ?: 0) }
        }

        // horário do dia
        val buckets = List(4) { HashSet<Long>() }
        for (h in h0..h1) buckets[Instant.ofEpochSecond(h * 3600).atZone(i.zone).hour / 6] += h
        buckets.forEachIndexed { idx, set -> out += Exposure(FactorKind.TIME, TIME_BUCKETS[idx], set) }

        // sono curto na noite anterior
        if (i.sleepHoursByDay.isNotEmpty()) {
            val observed = HashSet<Long>()
            val exposed = HashSet<Long>()
            var nights = 0
            i.sleepHoursByDay.forEach { (day, hours) ->
                val range = dayHours(day, i.zone).filter { it in h0..h1 }
                observed += range
                if (hours < c.SHORT_SLEEP_H) { exposed += range; nights++ }
            }
            out += Exposure(FactorKind.SLEEP, "Dormiu menos de ${c.SHORT_SLEEP_H.toInt()} h", exposed, observed, nights)
        }

        // dose de remédio esquecida no dia
        if (i.medDays.isNotEmpty()) {
            val observed = HashSet<Long>()
            val exposed = HashSet<Long>()
            i.medDays.forEach { day ->
                val range = dayHours(day, i.zone).filter { it in h0..h1 }
                observed += range
                if (day in i.missedDoseDays) exposed += range
            }
            out += Exposure(FactorKind.MEDS, "Dia com remédio esquecido", exposed, observed, i.missedDoseDays.size)
        }

        // tensão alta na hora ANTERIOR (para não confundir com o efeito do próprio episódio)
        if (i.hourlyStress.isNotEmpty()) {
            val observed = HashSet<Long>()
            val exposed = HashSet<Long>()
            i.hourlyStress.forEach { (h, s) ->
                val target = h + 1
                if (target in h0..h1) {
                    observed += target
                    if (s >= c.HIGH_STRESS) exposed += target
                }
            }
            out += Exposure(FactorKind.STRESS, "Tensão alta na hora anterior", exposed, observed, exposed.size)
        }
        return out
    }

    /** [symptom] = null analisa todos os episódios; senão, só os que têm esse sintoma. */
    fun analyze(i: CorrelationInput, symptom: String? = null, exposures: List<Exposure> = exposures(i)): List<Finding> {
        val c = CorrelationConfig
        val eps = i.episodes.filter { it.startedAt in i.fromMs..i.toMs && (symptom == null || symptom in it.symptoms) }
        if (eps.size < c.MIN_EPISODES) return emptyList()
        val epHours = eps.map { it.startedAt / HOUR }
        val allHours = (i.toMs / HOUR - i.fromMs / HOUR + 1).toInt()

        return exposures.mapNotNull { x ->
            val observedHours = x.observed?.size ?: allHours
            val exposedHours = x.exposed.size
            if (exposedHours == 0 || exposedHours >= observedHours) return@mapNotNull null
            val inObserved = if (x.observed == null) epHours else epHours.filter { it in x.observed }
            val n = inObserved.size
            if (n < c.MIN_EPISODES) return@mapNotNull null
            val k = inObserved.count { it in x.exposed }
            val share = exposedHours.toDouble() / observedHours
            val expected = n * share
            val ratio = k / expected
            if (ratio >= 1.0) {
                val p = binomialUpper(k, n, share)
                val ev = when {
                    k >= 3 && p < c.P_STRONG -> Evidence.STRONG
                    k >= 2 && p < c.P_POSSIBLE -> Evidence.POSSIBLE
                    else -> Evidence.WEAK
                }
                Finding(x.kind, x.label, k, n, exposedHours, observedHours, x.occasions, ratio, p, ev, Direction.MORE)
            } else {
                val p = binomialLower(k, n, share)
                val ev = when {
                    expected >= 3 && p < c.P_STRONG -> Evidence.STRONG
                    expected >= 2 && p < c.P_POSSIBLE -> Evidence.POSSIBLE
                    else -> Evidence.WEAK
                }
                Finding(x.kind, x.label, k, n, exposedHours, observedHours, x.occasions, ratio, p, ev, Direction.FEWER)
            }
        }.sortedWith(compareBy({ it.evidence.ordinal }, { it.p }))
    }

    /** Variação média da tensão depois de cada alimento (só alimentos com registros e leitura suficientes). */
    fun foodEffects(entries: List<ContextEntry>, series: Series): List<FoodEffect> {
        val c = CorrelationConfig
        return entries.filter { it.kind == EntryKind.FOOD }.groupBy { it.label }.mapNotNull { (label, es) ->
            val deltas = es.mapNotNull { e ->
                val before = series.mean(e.at - c.FOOD_BEFORE_MIN * 60_000, e.at, 10) { it.stress }
                val after = series.mean(e.at + c.FOOD_AFTER_FROM_MIN * 60_000, e.at + c.FOOD_AFTER_TO_MIN * 60_000, 10) { it.stress }
                if (before != null && after != null) after - before else null
            }
            if (deltas.size < c.FOOD_MIN_ENTRIES) null else FoodEffect(label, deltas.size, deltas.average())
        }.sortedByDescending { kotlin.math.abs(it.delta) }
    }

    /** Estado do corpo nos 30 min antes dos episódios vs. a média geral. */
    fun signature(episodes: List<Episode>, series: Series, symptom: String? = null): Signature? {
        if (series.points.size < 60) return null
        val w = CorrelationConfig.SIGNATURE_MIN * 60_000
        val pre = episodes.filter { symptom == null || symptom in it.symptoms }.mapNotNull { e ->
            val s = series.mean(e.startedAt - w, e.startedAt, 5) { it.stress }
            val h = series.mean(e.startedAt - w, e.startedAt, 5) { it.hr }
            if (s != null && h != null) s to h else null
        }
        if (pre.size < CorrelationConfig.MIN_EPISODES) return null
        return Signature(
            n = pre.size,
            preStress = pre.map { it.first }.average(),
            usualStress = series.points.sumOf { it.stress } / series.points.size,
            preHr = pre.map { it.second }.average(),
            usualHr = series.points.sumOf { it.hr } / series.points.size,
        )
    }

    /** true quando a tensão dos últimos 30 min está perto do padrão que antecedeu os episódios. */
    fun resembles(currentStress: Double, s: Signature): Boolean {
        val gap = s.preStress - s.usualStress
        return gap >= 10 && currentStress >= s.usualStress + 0.7 * gap
    }
}
