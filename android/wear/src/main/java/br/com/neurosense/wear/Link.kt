package br.com.neurosense.wear

import android.content.Context
import br.com.neurosense.data.AlarmMode
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.flow.MutableStateFlow

/** O que a tela do relógio mostra. Atualizado pelo serviço de sensores e pelas mensagens do celular. */
object WatchState {
    val running = MutableStateFlow(false)
    val hr = MutableStateFlow(0)
    val motion = MutableStateFlow(0)
    /** true = o sensor de pulso diz que o relógio foi tirado do braço (leitura pausada). */
    val offBody = MutableStateFlow(false)
    /** Tremor 0–100; -1 = sem leitura. */
    val tremor = MutableStateFlow(-1)
    /** Suor (condutância da pele, µS) e temperatura da pele (°C); NaN = sem leitura. */
    val eda = MutableStateFlow(Float.NaN)
    val skin = MutableStateFlow(Float.NaN)
    /** Aviso de sinais coincidindo (vindo do celular ou detectado pelo próprio relógio). */
    val alertAt = MutableStateFlow(0L)
    val alertText = MutableStateFlow("")
    val mode = MutableStateFlow(AlarmMode.BOTH)
    /** true = a última mensagem chegou ao celular. */
    val phoneOk = MutableStateFlow(false)
    /** Leituras guardadas esperando o celular voltar. */
    val backlog = MutableStateFlow(0)
    // vindos do celular (/ns/state) ou calculados no relógio quando o celular está longe
    val level = MutableStateFlow("")
    val label = MutableStateFlow("")
    val stress = MutableStateFlow(-1)
    val nextMed = MutableStateFlow("")
    val lastMarkAt = MutableStateFlow(0L)
}

/**
 * Envio de mensagens ao celular pela Data Layer. Mesmos caminhos do app do celular (WearLink):
 * /ns/live, /ns/batch, /ns/mark, /ns/info, /ns/mode, /ns/alertlog (relógio → celular) e
 * /ns/state, /ns/alert (celular → relógio).
 */
object Link {
    const val PATH_LIVE = "/ns/live"
    const val PATH_BATCH = "/ns/batch"
    const val PATH_MARK = "/ns/mark"
    const val PATH_INFO = "/ns/info"
    const val PATH_MODE = "/ns/mode"
    const val PATH_ALERTLOG = "/ns/alertlog"
    private const val PREFS = "neurosense"
    private const val KEY_MARKS = "pendingMarks"
    private const val KEY_ALERTS = "pendingAlerts"

    @Volatile private var nodeId: String? = null
    private var nodeCheckedAt = 0L

    /** Procura o celular conectado (no máximo uma vez a cada 15 s enquanto não achar). */
    private fun withNode(context: Context, block: (String?) -> Unit) {
        val cached = nodeId
        val now = System.currentTimeMillis()
        if (cached != null) return block(cached)
        if (now - nodeCheckedAt < 15_000) return block(null)
        nodeCheckedAt = now
        Wearable.getNodeClient(context).connectedNodes
            .addOnSuccessListener { nodes ->
                nodeId = (nodes.firstOrNull { it.isNearby } ?: nodes.firstOrNull())?.id
                block(nodeId)
            }
            .addOnFailureListener { block(null) }
    }

    fun send(context: Context, path: String, text: String, onResult: (Boolean) -> Unit = {}) {
        val app = context.applicationContext
        withNode(app) { id ->
            if (id == null) {
                WatchState.phoneOk.value = false
                onResult(false)
                return@withNode
            }
            Wearable.getMessageClient(app).sendMessage(id, path, text.toByteArray())
                .addOnSuccessListener { WatchState.phoneOk.value = true; onResult(true) }
                .addOnFailureListener {
                    nodeId = null // o celular pode ter saído de perto: procura de novo na próxima
                    WatchState.phoneOk.value = false
                    onResult(false)
                }
        }
    }

    // ---------- o que nunca pode se perder: "Senti algo" e avisos dados sem o celular ----------
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    private fun pending(context: Context, key: String): Set<String> = prefs(context).getStringSet(key, emptySet()).orEmpty().toSet()

    @Synchronized
    private fun setPending(context: Context, key: String, items: Set<String>) = prefs(context).edit().putStringSet(key, items).apply()

    /** Grava o momento e tenta enviar; se o celular estiver longe, fica guardado e é reenviado depois. */
    fun mark(context: Context, t: Long = System.currentTimeMillis()) {
        setPending(context, KEY_MARKS, pending(context, KEY_MARKS) + t.toString())
        WatchState.lastMarkAt.value = t
        retryMarks(context)
    }

    /** Aviso que o relógio deu sozinho: o celular registra quando voltar a ficar por perto. */
    fun logAlert(context: Context, t: Long, signs: String) {
        setPending(context, KEY_ALERTS, pending(context, KEY_ALERTS) + "$t|$signs")
        retryMarks(context)
    }

    fun retryMarks(context: Context) {
        pending(context, KEY_MARKS).forEach { m ->
            send(context, PATH_MARK, m) { ok -> if (ok) setPending(context, KEY_MARKS, pending(context, KEY_MARKS) - m) }
        }
        pending(context, KEY_ALERTS).forEach { a ->
            send(context, PATH_ALERTLOG, a) { ok -> if (ok) setPending(context, KEY_ALERTS, pending(context, KEY_ALERTS) - a) }
        }
    }
}

/**
 * Mensagens do celular:
 *  /ns/state "NÍVEL|rótulo|tensão|próximo remédio|modo do aviso|repouso|faixa|aprendido"
 *  /ns/alert "sinais que coincidiram"
 */
class StateListener : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        val text = String(event.data, Charsets.UTF_8)
        if (event.path == "/ns/alert") {
            Alerter.fire(this, text)
            return
        }
        if (event.path != "/ns/state") return
        val p = text.split('|')
        WatchState.level.value = p.getOrNull(0).orEmpty()
        WatchState.label.value = p.getOrNull(1).orEmpty()
        WatchState.stress.value = p.getOrNull(2)?.toIntOrNull() ?: -1
        WatchState.nextMed.value = p.getOrNull(3).orEmpty()
        WatchState.phoneOk.value = true
        // modo do aviso escolhido no celular e o "seu normal", guardados para quando o celular estiver longe
        p.getOrNull(4)?.takeIf { it.isNotBlank() }?.let { name ->
            val mode = AlarmMode.of(name)
            if (mode != WatchPrefs.mode(this) && System.currentTimeMillis() - WatchPrefs.modeChangedAt > 15_000) WatchPrefs.setMode(this, mode)
        }
        val rest = p.getOrNull(5)?.toDoubleOrNull()
        val span = p.getOrNull(6)?.toDoubleOrNull()
        if (rest != null && span != null) WatchPrefs.setBaseline(this, rest, span, p.getOrNull(7) == "true")
    }
}
