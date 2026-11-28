package br.com.neurosense.live

import android.content.Context
import br.com.neurosense.data.AuraConfig
import br.com.neurosense.data.AuraEngine
import br.com.neurosense.data.AuraState
import br.com.neurosense.data.AuraTracker
import br.com.neurosense.data.Store
import br.com.neurosense.data.Baseline
import br.com.neurosense.data.BodyConfig
import br.com.neurosense.data.BodyEngine
import br.com.neurosense.data.BodyState
import br.com.neurosense.data.LivePoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Ponto central das leituras ao vivo. Recebe do Galaxy Watch (app Wear OS), do relógio BLE antigo
 * ou da simulação; calcula o estado do corpo; publica para a tela e grava no histórico.
 * Leituras simuladas nunca são gravadas.
 */
object LiveBus {
    private const val KEEP_MS = 10 * 60_000L
    private const val BASELINE_EVERY_MS = 30 * 60_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _points = MutableStateFlow<List<LivePoint>>(emptyList())
    private val _body = MutableStateFlow(BodyState())
    private val _spo2 = MutableStateFlow<Int?>(null)
    private val _source = MutableStateFlow<String?>(null)
    private val _simulated = MutableStateFlow(false)
    private val _baseline = MutableStateFlow(Baseline())

    /** Últimos 10 min de leituras. */
    val points: StateFlow<List<LivePoint>> = _points
    val body: StateFlow<BodyState> = _body
    val spo2: StateFlow<Int?> = _spo2
    val source: StateFlow<String?> = _source
    val simulated: StateFlow<Boolean> = _simulated
    val baseline: StateFlow<Baseline> = _baseline

    /** Batimento de repouso vindo do Health Connect (a tela informa quando lê). */
    @Volatile var hcResting: Double? = null
    private var lastBaselineAt = 0L
    private var demoJob: Job? = null

    private val _aura = MutableStateFlow(AuraState())
    /** Suor, temperatura da pele, tremor e tensão comparados com os minutos anteriores. */
    val aura: StateFlow<AuraState> = _aura
    private val tracker = AuraTracker()
    private var app: Context? = null

    fun init(context: Context) {
        app = context.applicationContext
        refreshBaseline()
    }

    @Synchronized
    fun push(
        hr: Int,
        motion: Int? = null,
        rmssd: Int? = null,
        source: String,
        t: Long = System.currentTimeMillis(),
        simulated: Boolean = false,
        tremor: Int? = null,
        eda: Double? = null,
        skin: Double? = null,
    ) {
        if (hr !in 25..250) return
        val p = LivePoint(
            t, hr, motion?.coerceIn(0, 100), rmssd?.takeIf { it in 1..300 },
            tremor?.takeIf { it >= 0 }?.coerceAtMost(100),
            eda?.takeIf { it > 0.0 && it < 1000.0 }, skin?.takeIf { it in 15.0..45.0 },
        )
        if (simulated != _simulated.value) {
            // leitura real durante a simulação: só grava no histórico, sem mexer na tela
            if (!simulated) SensorLog.add(p, BodyEngine.stress(hr.toDouble(), p.motion?.toDouble(), _baseline.value).roundToInt())
            return
        }
        val window = (_points.value + p).filter { t - it.t in 0..KEEP_MS }
        val state = BodyEngine.evaluate(window, t, _baseline.value)
        val aura = AuraEngine.evaluate(window, state, t)
        _points.value = window
        _body.value = state
        _aura.value = aura
        _source.value = source
        if (!simulated) {
            SensorLog.add(p, state.stress)
            if (t - lastBaselineAt > BASELINE_EVERY_MS) refreshBaseline()
            // os sinais ficaram juntos tempo suficiente: apita no celular e no relógio
            if (tracker.step(aura.coinciding, t)) app?.let { AuraAlert.fire(it, aura.active.map { s -> s.short }, t) }
        }
    }

    /** Sinais alterados em torno de [t] (para anexar a um episódio). */
    fun signsAt(t: Long): List<String> {
        val a = _aura.value
        if (!_simulated.value && a.active.isNotEmpty() && kotlin.math.abs(a.at - t) < 60_000) return a.active.map { it.short }
        return Store.alerts.value.lastOrNull { it.at in (t - AuraConfig.CONFIRM_AFTER_MS)..(t + AuraConfig.CONFIRM_BEFORE_MS) }
            ?.signs.orEmpty()
    }

    fun pushSpo2(value: Int) {
        if (value in 70..100 && !_simulated.value) _spo2.value = value
    }

    /** Leituras que o relógio guardou enquanto estava sem o celular. */
    fun backfill(points: List<LivePoint>) {
        val b = _baseline.value
        SensorLog.addAll(points.filter { it.hr in 25..250 }.map {
            SensorLog.rowOf(it, BodyEngine.stress(it.hr.toDouble(), it.motion?.toDouble(), b).roundToInt())
        })
    }

    /** Batimento e tensão em torno de [t] (para anexar a um episódio). */
    fun snapshotAt(t: Long): Pair<Int?, Int?> {
        val s = _body.value
        if (!_simulated.value && s.hr > 0 && kotlin.math.abs(s.at - t) < 60_000) return s.hr to s.stress
        val rows = SensorLog.rows(t - 120_000, t + 120_000)
        if (rows.isEmpty()) return null to null
        val stress = rows.filter { it.stress >= 0 }
        return rows.map { it.hr }.average().roundToInt() to stress.takeIf { it.isNotEmpty() }?.map { it.stress }?.average()?.roundToInt()
    }

    /** Recalcula o "seu normal" com os últimos 7 dias de leituras em repouso. */
    fun refreshBaseline() {
        lastBaselineAt = System.currentTimeMillis()
        scope.launch {
            val now = System.currentTimeMillis()
            val rows = SensorLog.rows(now - 7 * 86_400_000L, now)
            val resting = SensorLog.toMinutes(rows, _baseline.value)
                .filter { it.motion == null || it.motion < BodyConfig.MOTION_STILL }.map { it.hr }
            val rmssd = rows.filter { it.rmssd > 0 }.map { it.rmssd.toDouble() }
            _baseline.value = BodyEngine.baseline(resting, hcResting, rmssd)
        }
    }

    // ---------- simulação (para ver a tela se mexendo sem o relógio) ----------
    fun setDemo(on: Boolean) {
        if (on == _simulated.value) return
        demoJob?.cancel()
        synchronized(this) {
            _simulated.value = on
            _points.value = emptyList()
            _body.value = BodyState()
            _aura.value = AuraState()
            _source.value = null
            tracker.reset()
        }
        if (on) demoJob = scope.launch {
            // 5 min de calma já passados, para os sinais terem com o que comparar desde o início
            val start = System.currentTimeMillis()
            for (i in 150 downTo 1) {
                push((66 + 2.5 * sin(i / 3.0)).roundToInt(), 3, source = "Simulação", t = start - i * 2_000L,
                    simulated = true, tremor = 3, eda = 1.2, skin = 33.1)
            }
            var s = 0
            while (isActive) {
                val c = s % 180
                // ciclo de 3 min: calmo → subida parado → recuperação → caminhada → recuperação
                val (hr, motion) = when {
                    c < 50 -> 66.0 to 3
                    c < 90 -> 66.0 + (c - 50) * 1.05 to 4
                    c < 125 -> 108.0 - (c - 90) * 1.2 to 3
                    c < 160 -> 66.0 + minOf(c - 125, 20) * 1.8 to 65
                    else -> 102.0 - (c - 160) * 1.8 to 8
                }
                val wobble = 2.5 * sin(s / 3.0) + 1.5 * sin(s / 1.3)
                // na subida parado, a pele também reage: suor sobe, pele esquenta, pulso treme
                val up = if (c in 50..125) minOf(c - 50, 125 - c, 30) / 30.0 else 0.0
                push(
                    (hr + wobble).roundToInt(), motion, source = "Simulação", simulated = true,
                    tremor = (3 + 26 * up + sin(s / 2.0)).roundToInt().coerceAtLeast(0),
                    eda = 1.2 + 1.1 * up + 0.03 * sin(s / 4.0),
                    skin = 33.1 + 0.9 * up,
                )
                s++
                delay(1000)
            }
        }
    }
}
