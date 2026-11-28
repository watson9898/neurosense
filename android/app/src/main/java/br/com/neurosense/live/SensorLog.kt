package br.com.neurosense.live

import android.content.Context
import br.com.neurosense.data.Baseline
import br.com.neurosense.data.BodyEngine
import br.com.neurosense.data.LivePoint
import br.com.neurosense.data.MinutePoint
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Histórico das leituras do relógio, guardado só no celular.
 * Um arquivo por dia em filesDir/sensor ("epochMs,bpm,movimento,tensão,rmssd,tremor,eda×100,pele×10"; -1 = sem dado),
 * no máximo 1 linha a cada 10 s. Dias com mais de [KEEP_DAYS] são apagados.
 */
object SensorLog {
    /** [eda] em centésimos de µS e [skin] em décimos de °C, para caber em inteiros. */
    data class Row(
        val t: Long, val hr: Int, val motion: Int, val stress: Int, val rmssd: Int,
        val tremor: Int = -1, val eda: Int = -1, val skin: Int = -1,
    )

    fun rowOf(p: LivePoint, stress: Int) = Row(
        p.t, p.hr, p.motion ?: -1, stress, p.rmssd ?: -1, p.tremor ?: -1,
        p.eda?.let { (it * 100).toInt() } ?: -1, p.skin?.let { (it * 10).toInt() } ?: -1,
    )

    private const val KEEP_DAYS = 120L
    private const val MIN_GAP_MS = 10_000L
    private val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private var dir: File? = null
    private var lastSaved = 0L

    @Synchronized
    fun init(context: Context) {
        if (dir != null) return
        val files = context.applicationContext.filesDir
        dir = File(files, "sensor").apply { mkdirs() }
        runCatching { migrateLegacy(File(files, "hr_watch.csv")) }
        runCatching { prune() }
    }

    private fun dayOf(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
    private fun fileFor(day: LocalDate) = File(dir, "${fmt.format(day)}.csv")
    private fun line(r: Row) = "${r.t},${r.hr},${r.motion},${r.stress},${r.rmssd},${r.tremor},${r.eda},${r.skin}\n"

    /** Leitura ao vivo: grava no máximo uma a cada 10 s. */
    @Synchronized
    fun add(p: LivePoint, stress: Int) {
        if (dir == null || p.t - lastSaved in 0 until MIN_GAP_MS) return
        lastSaved = p.t
        runCatching { fileFor(dayOf(p.t)).appendText(line(rowOf(p, stress))) }
    }

    /** Leituras atrasadas (o relógio guardou enquanto estava longe do celular). */
    @Synchronized
    fun addAll(rows: List<Row>) {
        if (dir == null) return
        rows.groupBy { dayOf(it.t) }.forEach { (day, list) ->
            runCatching { fileFor(day).appendText(list.joinToString("") { line(it) }) }
        }
    }

    fun rows(fromMs: Long, toMs: Long): List<Row> {
        if (dir == null || toMs < fromMs) return emptyList()
        val out = ArrayList<Row>()
        var day = dayOf(fromMs)
        val last = dayOf(toMs)
        while (!day.isAfter(last)) {
            val f = fileFor(day)
            if (f.exists()) {
                runCatching {
                    f.forEachLine { l ->
                        val p = l.split(',')
                        val t = p.getOrNull(0)?.toLongOrNull() ?: return@forEachLine
                        if (t < fromMs || t > toMs) return@forEachLine
                        val hr = p.getOrNull(1)?.toIntOrNull() ?: return@forEachLine
                        out += Row(t, hr, p.getOrNull(2)?.toIntOrNull() ?: -1, p.getOrNull(3)?.toIntOrNull() ?: -1,
                            p.getOrNull(4)?.toIntOrNull() ?: -1, p.getOrNull(5)?.toIntOrNull() ?: -1,
                            p.getOrNull(6)?.toIntOrNull() ?: -1, p.getOrNull(7)?.toIntOrNull() ?: -1)
                    }
                }
            }
            day = day.plusDays(1)
        }
        out.sortBy { it.t }
        return out
    }

    /** Médias por minuto. Linhas sem tensão gravada (histórico antigo) são calculadas com [b]. */
    fun minutes(fromMs: Long, toMs: Long, b: Baseline): List<MinutePoint> = toMinutes(rows(fromMs, toMs), b)

    fun toMinutes(rows: List<Row>, b: Baseline): List<MinutePoint> =
        rows.groupBy { it.t / 60_000 }.map { (minute, list) ->
            val hr = list.sumOf { it.hr } / list.size.toDouble()
            val motion = list.filter { it.motion >= 0 }.takeIf { it.isNotEmpty() }?.let { m -> m.sumOf { it.motion } / m.size.toDouble() }
            val logged = list.filter { it.stress >= 0 }
            val stress = if (logged.isNotEmpty()) logged.sumOf { it.stress } / logged.size.toDouble() else BodyEngine.stress(hr, motion, b)
            MinutePoint(minute, hr, stress, motion)
        }.sortedBy { it.minute }

    /** Versões antigas guardavam tudo em um único hr_watch.csv ("epochMs,bpm"). */
    private fun migrateLegacy(old: File) {
        if (!old.exists()) return
        val rows = old.readLines().mapNotNull { l ->
            val p = l.split(',')
            val t = p.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
            val v = p.getOrNull(1)?.toDoubleOrNull() ?: return@mapNotNull null
            Row(t, v.toInt(), -1, -1, -1)
        }
        addAll(rows)
        old.renameTo(File(old.parentFile, "hr_watch.csv.migrado"))
    }

    private fun prune() {
        val limit = fmt.format(LocalDate.now().minusDays(KEEP_DAYS))
        dir?.listFiles()?.forEach { f -> if (f.name.endsWith(".csv") && f.name.removeSuffix(".csv") < limit) f.delete() }
    }
}
