package br.com.neurosense.wear

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.IBinder
import br.com.neurosense.data.AuraEngine
import br.com.neurosense.data.AuraTracker
import br.com.neurosense.data.Baseline
import br.com.neurosense.data.BodyConfig
import br.com.neurosense.data.BodyEngine
import br.com.neurosense.data.HrvConfig
import br.com.neurosense.data.HrvEngine
import br.com.neurosense.data.LivePoint
import br.com.neurosense.data.OFF_WRIST_INFO
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Lê os sensores do relógio e envia ao celular, mesmo com a tela apagada (serviço em primeiro plano).
 *  - batimento: sensor de frequência cardíaca (~1 leitura por segundo)
 *  - movimento: acelerômetro, resumido em 0–100 (0 = parado)
 *  - HRV (RMSSD): intervalo entre batidas, se o relógio expuser o sensor TYPE_HEART_BEAT
 * Todo o trabalho acontece dentro do retorno do sensor (sem temporizadores), para funcionar com o
 * relógio em repouso. Sem celular por perto, guarda um resumo a cada 10 s (até 12 h) e descarrega depois.
 */
class SensorService : Service(), SensorEventListener {

    companion object {
        private const val CHANNEL = "monitor"
        private const val ACTION_STOP = "stop"
        private const val SEND_EVERY_MS = 2_000L
        private const val SUMMARY_EVERY_MS = 10_000L
        private const val MAX_BACKLOG = 4_320 // 12 h de resumos de 10 s
        private const val BATCH_LINES = 300
        private const val ACC_PERIOD_US = 20_000 // 50 Hz
        private const val MOTION_TAU_S = 2.4
        private const val TREMOR_LOW_HZ = 3.0
        private const val TREMOR_HIGH_HZ = 12.0
        private const val TREMOR_WINDOW_S = 2.0
        private const val FLUSH_EVERY_MS = 5_000L
        private const val INFO_EVERY_MS = 60_000L
        private const val WINDOW_MS = 10 * 60_000L

        fun start(context: Context) {
            context.startForegroundService(Intent(context, SensorService::class.java))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, SensorService::class.java).setAction(ACTION_STOP))
        }
    }

    private lateinit var sensors: SensorManager
    private var registered = false

    private var motionEma = 0.0
    private var accPrevNs = 0L
    private var lpFast = 0.0
    private var lpSlow = 0.0
    private var bandSumSq = 0.0
    private var bandN = 0
    private var crossings = 0
    private var bandPositive = false
    private var tremorWinStart = 0L
    private var tremorEma = -1.0
    private var lastInfo = ""
    private var lastInfoAt = 0L
    private var lastFlushAt = 0L
    private var lastBpm = 0
    private var lastBpmAt = 0L
    private var lastPipelineAt = 0L
    // detecção no próprio relógio (para quando o celular está longe)
    private val window = ArrayDeque<LivePoint>()
    private val restMinutes = ArrayDeque<Double>()
    private var minuteSum = 0
    private var minuteN = 0
    private var minuteStart = 0L
    private var lastEvalAt = 0L
    private var baseline = Baseline()
    private val tracker = AuraTracker()
    private val rr = ArrayDeque<Double>()   // últimos intervalos entre batidas (ms)
    private var lastBeatNs = 0L
    @Volatile private var beatSensorAt = 0L
    private var lastSendAt = 0L

    // resumo de 10 s para a fila sem conexão
    private var sumHr = 0
    private var sumMotion = 0
    private var sumN = 0
    private var summaryStart = 0L
    private val backlog = ArrayDeque<String>()
    private var flushing = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        sensors = getSystemService(SensorManager::class.java)
        baseline = WatchPrefs.baseline(this) ?: Baseline()
        WatchState.mode.value = WatchPrefs.mode(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= 34) startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH)
            else startForeground(1, notification())
        }.isSuccess
        if (!started) { // sem a permissão de batimentos o sistema recusa o serviço
            stopSelf()
            return START_NOT_STICKY
        }
        register()
        return START_STICKY
    }

    private fun register() {
        if (registered) return
        val hr = sensors.getDefaultSensor(Sensor.TYPE_HEART_RATE)
        if (hr == null) { stopSelf(); return }
        sensors.registerListener(this, hr, SensorManager.SENSOR_DELAY_NORMAL)
        // acelerômetro a 50 Hz (necessário para enxergar tremor de 3–12 Hz), entregue em lotes de 2 s para poupar bateria
        sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
            sensors.registerListener(this, it, ACC_PERIOD_US, 2_000_000)
        }
        // suor (EDA) e temperatura da pele, se a biblioteca da Samsung estiver instalada
        // o SDK da Samsung também entrega o intervalo entre batidas; só entra se o sensor do sistema não entregar
        SamsungSensors.onIbi = { ms -> if (System.currentTimeMillis() - beatSensorAt > 30_000) addInterval(ms.toDouble()) }
        SamsungSensors.start(this)
        sensors.getDefaultSensor(Sensor.TYPE_HEART_BEAT)?.let {
            sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_FASTEST)
        }
        // relógio no pulso ou fora dele (sensor de despertar: avisa na hora, mesmo com a tela apagada)
        (sensors.getDefaultSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT, true)
            ?: sensors.getDefaultSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT))?.let {
            sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
        registered = true
        WatchState.running.value = true
        Link.retryMarks(this)
    }

    override fun onDestroy() {
        sensors.unregisterListener(this)
        SamsungSensors.onIbi = null
        SamsungSensors.stop()
        registered = false
        WatchState.offBody.value = false
        WatchState.tremor.value = -1
        WatchState.running.value = false
        WatchState.hr.value = 0
        super.onDestroy()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                val (x, y, z) = event.values
                // quanto a aceleração foge da gravidade: ~0 parado, ~2+ m/s² andando
                val mag = sqrt(x * x + y * y + z * z).toDouble()
                val dt = if (accPrevNs == 0L) 0.02 else ((event.timestamp - accPrevNs) / 1e9).coerceIn(0.001, 0.5)
                accPrevNs = event.timestamp
                val dev = abs(mag - SensorManager.GRAVITY_EARTH)
                motionEma += (1 - exp(-dt / MOTION_TAU_S)) * (dev - motionEma)
                WatchState.motion.value = (motionEma * 30).roundToInt().coerceIn(0, 100)
                tremorSample(mag, dt, event.timestamp)
            }
            Sensor.TYPE_HEART_BEAT -> {
                beatSensorAt = System.currentTimeMillis()
                if (lastBeatNs != 0L) addInterval((event.timestamp - lastBeatNs) / 1e6)
                lastBeatNs = event.timestamp
            }
            Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT -> setOffBody(event.values[0] < 0.5f)
            Sensor.TYPE_HEART_RATE -> {
                val bpm = event.values[0].roundToInt()
                // 0 ou sem contato = relógio fora do pulso
                if (WatchState.offBody.value || bpm !in 25..250 || event.accuracy == SensorManager.SENSOR_STATUS_NO_CONTACT) return
                WatchState.hr.value = bpm
                lastBpm = bpm
                lastBpmAt = System.currentTimeMillis()
                onHeartRate(bpm)
            }
        }
    }

    /**
     * Tremor: energia da aceleração na faixa de 3 a 12 Hz (dois filtros passa-baixa subtraídos), em janelas
     * de 2 s. Só conta como tremor se a oscilação for ritmada nessa faixa (contagem de cruzamentos por zero);
     * um tranco isolado vale bem menos. Resultado 0–100 (1 m/s² eficaz = 100); -1 se a taxa do sensor não basta.
     */
    private fun tremorSample(mag: Double, dt: Double, ts: Long) {
        if (tremorWinStart == 0L) { tremorWinStart = ts; lpFast = mag; lpSlow = mag }
        lpFast += (1 - exp(-2 * PI * TREMOR_HIGH_HZ * dt)) * (mag - lpFast)
        lpSlow += (1 - exp(-2 * PI * TREMOR_LOW_HZ * dt)) * (mag - lpSlow)
        val band = lpFast - lpSlow
        bandSumSq += band * band
        bandN++
        if (abs(band) > 0.02) {
            val positive = band > 0
            if (bandN > 1 && positive != bandPositive) crossings++
            bandPositive = positive
        }
        val secs = (ts - tremorWinStart) / 1e9
        if (secs < TREMOR_WINDOW_S) return
        val rate = bandN / secs
        val rms = sqrt(bandSumSq / bandN)
        val freq = crossings / 2.0 / secs
        val value = when {
            rate < 20 -> -1 // o relógio reduziu a taxa do acelerômetro: não dá para medir tremor
            freq in TREMOR_LOW_HZ..(TREMOR_HIGH_HZ + 1) -> (rms * 100).roundToInt().coerceIn(0, 100)
            else -> (rms * 30).roundToInt().coerceIn(0, 100)
        }
        // suaviza entre janelas para um tranco isolado não virar "tremor"
        tremorEma = if (value < 0) -1.0 else if (tremorEma < 0) value.toDouble() else tremorEma * 0.5 + value * 0.5
        WatchState.tremor.value = tremorEma.roundToInt()
        tremorWinStart = ts; bandSumSq = 0.0; bandN = 0; crossings = 0
        // o sensor de batimento só avisa quando o valor muda: com o batimento estável, quem mantém o envio
        // e a vigilância andando é o acelerômetro, repetindo a última leitura (se tiver menos de 1 min)
        val now = System.currentTimeMillis()
        if (lastBpm > 0 && now - lastPipelineAt >= SEND_EVERY_MS - 100 && now - lastBpmAt < 60_000) onHeartRate(lastBpm)
    }

    /** Guarda um intervalo entre batidas (ms). Chega do sensor do sistema ou do SDK da Samsung (outra thread). */
    private fun addInterval(ms: Double) {
        if (!HrvEngine.valid(ms)) return
        synchronized(rr) {
            rr.addLast(ms)
            while (rr.size > HrvConfig.KEEP) rr.removeFirst()
        }
    }

    /** RMSSD dos últimos intervalos; -1 se o relógio não fornece intervalo entre batidas. */
    private fun rmssd(): Int = HrvEngine.rmssd(synchronized(rr) { rr.toList() })

    /**
     * Relógio tirado do pulso (ou recolocado). Fora do pulso nada é medido nem enviado: sem isso o último
     * batimento continuaria sendo repetido e um relógio sobre a mesa poderia virar "tremor" ou aviso.
     */
    private fun setOffBody(off: Boolean) {
        if (off == WatchState.offBody.value) return
        WatchState.offBody.value = off
        if (off) {
            lastBpm = 0
            lastBeatNs = 0L
            WatchState.hr.value = 0
            synchronized(rr) { rr.clear() }
            window.clear()
            minuteSum = 0; minuteN = 0
            tracker.reset()
        }
        lastInfo = info(); lastInfoAt = System.currentTimeMillis()
        Link.send(this, Link.PATH_INFO, lastInfo)
    }

    private fun info() = if (WatchState.offBody.value) OFF_WRIST_INFO else SamsungSensors.status()

    private fun onHeartRate(bpm: Int) {
        val now = System.currentTimeMillis()
        lastPipelineAt = now
        val motion = WatchState.motion.value
        val hrv = rmssd()
        // pele: tremor (0–100), suor em µS e temperatura em °C; -1 = sem leitura
        if (now - lastFlushAt >= FLUSH_EVERY_MS) { lastFlushAt = now; SamsungSensors.flush() }
        val eda = SamsungSensors.eda(now)
        val skin = SamsungSensors.skin(now)
        WatchState.eda.value = eda
        WatchState.skin.value = skin
        val extra = "${WatchState.tremor.value}," +
            (if (eda.isNaN()) "-1" else String.format(Locale.US, "%.3f", eda)) + "," +
            (if (skin.isNaN()) "-1" else String.format(Locale.US, "%.2f", skin))

        detectLocally(now, LivePoint(
            now, bpm, motion, hrv.takeIf { it > 0 }, WatchState.tremor.value.takeIf { it >= 0 },
            eda.takeIf { !it.isNaN() }?.toDouble(), skin.takeIf { !it.isNaN() }?.toDouble(),
        ))

        if (summaryStart == 0L) summaryStart = now
        sumHr += bpm; sumMotion += motion; sumN++
        val summaryDue = now - summaryStart >= SUMMARY_EVERY_MS
        val summary = if (summaryDue) "$now,${sumHr / sumN},${sumMotion / sumN},$hrv,$extra" else null
        if (summaryDue) { sumHr = 0; sumMotion = 0; sumN = 0; summaryStart = now }

        if (now - lastSendAt < SEND_EVERY_MS) {
            if (summary != null && !WatchState.phoneOk.value) enqueue(summary)
            return
        }
        lastSendAt = now
        Link.send(this, Link.PATH_LIVE, "$now,$bpm,$motion,$hrv,$extra") { ok ->
            if (ok) flush() else if (summary != null) enqueue(summary)
        }
        // conta ao celular como estão os sensores de pele (quando muda, e a cada minuto)
        val info = info()
        if (info != lastInfo || now - lastInfoAt >= INFO_EVERY_MS) {
            lastInfo = info; lastInfoAt = now
            Link.send(this, Link.PATH_INFO, info)
        }
        if (now % 30_000 < SEND_EVERY_MS) Link.retryMarks(this)
    }

    /**
     * Mesmos motores do celular rodando no relógio. Com o celular por perto quem decide o aviso é o celular;
     * sem ele, o relógio calcula o estado do corpo, avisa sozinho e guarda o aviso para o celular registrar depois.
     */
    private fun detectLocally(now: Long, p: LivePoint) {
        window.addLast(p)
        while (window.isNotEmpty() && now - window.first().t > WINDOW_MS) window.removeFirst()
        // minutos parados alimentam um "seu normal" próprio, usado se o celular nunca enviou o dele
        if (p.motion != null && p.motion < BodyConfig.MOTION_STILL) { minuteSum += p.hr; minuteN++ }
        if (now - minuteStart >= 60_000) {
            if (minuteN >= 20) { restMinutes.addLast(minuteSum / minuteN.toDouble()); while (restMinutes.size > 1440) restMinutes.removeFirst() }
            minuteSum = 0; minuteN = 0; minuteStart = now
            baseline = WatchPrefs.baseline(this) ?: BodyEngine.baseline(restMinutes.toList())
        }
        if (now - lastEvalAt < SEND_EVERY_MS) return
        lastEvalAt = now
        if (WatchState.phoneOk.value) { tracker.reset(); return }

        val points = window.toList()
        val body = BodyEngine.evaluate(points, now, baseline)
        val aura = AuraEngine.evaluate(points, body, now)
        WatchState.level.value = body.level.name
        WatchState.label.value = body.level.label
        WatchState.stress.value = body.stress
        if (tracker.step(aura.coinciding, now)) {
            val signs = aura.active.joinToString(", ") { it.short }
            Alerter.fire(this, signs)
            Link.logAlert(this, now, signs)
        }
    }

    @Synchronized
    private fun enqueue(line: String) {
        backlog.addLast(line)
        while (backlog.size > MAX_BACKLOG) backlog.removeFirst()
        WatchState.backlog.value = backlog.size
    }

    /** Celular voltou: descarrega a fila em blocos; só remove o bloco depois de entregue. */
    @Synchronized
    private fun flush() {
        if (flushing || backlog.isEmpty()) return
        flushing = true
        val chunk = backlog.take(BATCH_LINES)
        Link.send(this, Link.PATH_BATCH, chunk.joinToString("\n")) { ok ->
            synchronized(this) {
                if (ok) repeat(chunk.size) { backlog.removeFirstOrNull() }
                flushing = false
                WatchState.backlog.value = backlog.size
            }
        }
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Monitoramento", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_heart)
            .setContentTitle("NeuroSense monitorando")
            .setContentText("Lendo batimentos, movimento e pele")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }
}
