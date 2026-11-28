package br.com.neurosense.wear

import android.content.Context
import android.os.Handler
import android.os.Looper
import br.com.neurosense.data.HrvEngine
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/**
 * Suor (EDA, condutância da pele) e temperatura da pele pelo Samsung Health Sensor SDK.
 *
 * A biblioteca da Samsung (samsung-health-sensor-api.aar) não pode ser distribuída junto com o app:
 * ela é baixada do site da Samsung e colocada em wear/libs. Por isso tudo aqui é chamado por reflexão:
 * sem a biblioteca o app compila e funciona igual (batimento, movimento e tremor), e [status] explica
 * o que falta. Nomes de classes e métodos seguem a documentação do SDK 1.4.x.
 *
 * NÃO TESTADO em relógio real: foi escrito pela documentação. Ver android/README.md.
 */
object SamsungSensors {
    private const val PKG = "com.samsung.android.service.health.tracking"
    private const val STALE_MS = 30_000L

    @Volatile private var edaValue = Float.NaN
    @Volatile private var edaAt = 0L
    @Volatile private var skinValue = Float.NaN
    @Volatile private var skinAt = 0L
    @Volatile private var edaState = "aguardando"
    @Volatile private var skinState = "aguardando"
    @Volatile private var ibiState = "aguardando"
    @Volatile private var libState = ""

    /** Recebe cada intervalo entre batidas (ms) lido pelo SDK. Chamado fora da thread principal. */
    @Volatile var onIbi: ((Int) -> Unit)? = null

    private var service: Any? = null
    private val trackers = mutableListOf<Any>()
    private val main = Handler(Looper.getMainLooper())

    /** Condutância da pele em µS; NaN se não há leitura recente. */
    fun eda(now: Long = System.currentTimeMillis()): Float = if (now - edaAt < STALE_MS) edaValue else Float.NaN

    /** Temperatura da pele em °C; NaN se não há leitura recente. */
    fun skin(now: Long = System.currentTimeMillis()): Float = if (now - skinAt < STALE_MS * 4) skinValue else Float.NaN

    /** Texto curto para a tela do celular. */
    fun status(): String = if (libState.isNotEmpty()) libState else "suor: $edaState · pele: $skinState · intervalo entre batidas: $ibiState"

    @Synchronized
    fun start(context: Context) {
        if (service != null) return
        try {
            val svcCls = Class.forName("$PKG.HealthTrackingService")
            val connCls = Class.forName("$PKG.ConnectionListener")
            val listener = proxy(connCls) { name, args ->
                when (name) {
                    "onConnectionSuccess" -> main.post { runCatching { onConnected() }.onFailure { libState = "erro ao ligar sensores: ${it.message}" } }
                    "onConnectionEnded" -> libState = "serviço de sensores da Samsung encerrado"
                    "onConnectionFailed" -> libState = "serviço de sensores da Samsung indisponível (${args?.firstOrNull()})"
                }
            }
            val svc = svcCls.getConstructor(connCls, Context::class.java).newInstance(listener, context.applicationContext)
            service = svc
            libState = "ligando aos sensores de pele…"
            svcCls.getMethod("connectService").invoke(svc)
        } catch (e: ClassNotFoundException) {
            libState = "biblioteca de sensores da Samsung não instalada (suor e temperatura da pele desligados)"
        } catch (e: Throwable) {
            service = null
            libState = "sensores de pele: ${e.cause?.message ?: e.message}"
        }
    }

    @Synchronized
    fun stop() {
        val trackerCls = runCatching { Class.forName("$PKG.HealthTracker") }.getOrNull()
        trackers.forEach { t -> runCatching { trackerCls?.getMethod("unsetEventListener")?.invoke(t) } }
        trackers.clear()
        service?.let { s -> runCatching { s.javaClass.getMethod("disconnectService").invoke(s) } }
        service = null
        edaAt = 0L; skinAt = 0L
    }

    /** Com a tela apagada o relógio entrega as leituras em lotes; isto pede o lote na hora. */
    fun flush() {
        val trackerCls = runCatching { Class.forName("$PKG.HealthTracker") }.getOrNull() ?: return
        synchronized(this) { trackers.toList() }.forEach { t -> runCatching { trackerCls.getMethod("flush").invoke(t) } }
    }

    private fun onConnected() {
        val svc = service ?: return
        libState = ""
        val typeCls = Class.forName("$PKG.data.HealthTrackerType")
        val cap = svc.javaClass.getMethod("getTrackingCapability").invoke(svc)
        val supported = (cap.javaClass.getMethod("getSupportHealthTrackerTypes").invoke(cap) as? List<*>).orEmpty()
            .map { (it as Enum<*>).name }.toSet()

        edaState = track(svc, typeCls, supported, "EDA_CONTINUOUS", "EdaSet", listOf("SKIN_CONDUCTANCE"), { edaState = it }) { v ->
            val x = (v[0] as? Number)?.toFloat() ?: return@track
            if (x.isFinite() && x > 0f) { edaValue = x; edaAt = System.currentTimeMillis(); edaState = "lendo" }
        }
        skinState = track(svc, typeCls, supported, "SKIN_TEMPERATURE_CONTINUOUS", "SkinTemperatureSet", listOf("OBJECT_TEMPERATURE"), { skinState = it }) { v ->
            val x = (v[0] as? Number)?.toFloat() ?: return@track
            if (x in 20f..45f) { skinValue = x; skinAt = System.currentTimeMillis(); skinState = "lendo" }
        }
        // intervalo entre batidas (ms) com o status de cada um (0 = normal, -1 = erro): base da variabilidade ao vivo.
        // Com a tela apagada os intervalos chegam em lote no primeiro ponto e os outros vêm nulos (tratado aqui).
        ibiState = track(svc, typeCls, supported, "HEART_RATE_CONTINUOUS", "HeartRateSet", listOf("IBI_LIST", "IBI_STATUS_LIST"), { ibiState = it }) { v ->
            val good = HrvEngine.validIntervals(v[0] as? List<*>, v[1] as? List<*>)
            if (good.isNotEmpty()) { ibiState = "lendo"; good.forEach { onIbi?.invoke(it) } }
        }
    }

    /** Liga um sensor contínuo e devolve o estado inicial em texto. [onValues] recebe os valores das chaves pedidas, na mesma ordem. */
    private fun track(
        svc: Any, typeCls: Class<*>, supported: Set<String>, typeName: String, setName: String, keyNames: List<String>,
        onError: (String) -> Unit, onValues: (List<Any?>) -> Unit,
    ): String {
        if (typeName !in supported) return "este relógio não tem"
        return try {
            val type = typeCls.enumConstants!!.first { (it as Enum<*>).name == typeName }
            val trackerCls = Class.forName("$PKG.HealthTracker")
            val listenerCls = Class.forName("$PKG.HealthTracker\$TrackerEventListener")
            val keyCls = Class.forName("$PKG.data.ValueKey")
            val keys = keyNames.map { Class.forName("$PKG.data.ValueKey\$$setName").getField(it).get(null) }
            val getValue = Class.forName("$PKG.data.DataPoint").getMethod("getValue", keyCls)
            val tracker = svc.javaClass.getMethod("getHealthTracker", typeCls).invoke(svc, type)!!
            val listener = proxy(listenerCls) { name, args ->
                when (name) {
                    "onDataReceived" -> (args?.firstOrNull() as? List<*>)?.forEach { dp ->
                        runCatching { onValues(keys.map { getValue.invoke(dp, it) }) }
                    }
                    "onError" -> onError("erro (${args?.firstOrNull()})")
                }
            }
            trackerCls.getMethod("setEventListener", listenerCls).invoke(tracker, listener)
            synchronized(this) { trackers += tracker }
            "ligado, aguardando leitura"
        } catch (e: Throwable) {
            "erro (${e.cause?.message ?: e.message})"
        }
    }

    private fun proxy(iface: Class<*>, onCall: (String, Array<out Any?>?) -> Unit): Any =
        Proxy.newProxyInstance(iface.classLoader, arrayOf(iface), object : InvocationHandler {
            override fun invoke(proxy: Any, method: Method, args: Array<out Any?>?): Any? = when (method.name) {
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.firstOrNull()
                "toString" -> "NeuroSense:${iface.simpleName}"
                else -> { runCatching { onCall(method.name, args) }; null }
            }
        })
}
