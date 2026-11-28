package br.com.neurosense.live

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import br.com.neurosense.MainActivity
import br.com.neurosense.R
import br.com.neurosense.data.Episode
import br.com.neurosense.data.LivePoint
import br.com.neurosense.data.Store
import br.com.neurosense.data.WATCH_MARK
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Ligação com o app NeuroSense do Galaxy Watch (Wear OS), pela Data Layer do Google.
 * Mensagens em texto simples:
 *  /ns/live   relógio → celular  "epochMs,bpm,movimento,rmssd,tremor,eda,pele"  (a cada ~2 s; -1 = sem dado)
 *  /ns/info   relógio → celular  texto sobre os sensores de pele
 *  /ns/alert  celular → relógio  sinais que coincidiram (o relógio avisa)
 *  /ns/mode   relógio → celular  modo do aviso escolhido no relógio (BOTH, SOUND, VIBRATION, SILENT)
 *  /ns/alertlog relógio → celular "epochMs|sinais" de um aviso dado pelo relógio sem o celular
 *  /ns/state agora termina com "|modo|repouso|faixa|aprendido"
 *  /ns/batch  relógio → celular  várias linhas iguais à de cima        (guardadas sem conexão)
 *  /ns/mark   relógio → celular  "epochMs"                             (botão "Senti algo")
 *  /ns/state  celular → relógio  "NÍVEL|rótulo|tensão|próximo remédio"
 */
object WearLink {
    const val PATH_LIVE = "/ns/live"
    const val PATH_BATCH = "/ns/batch"
    const val PATH_MARK = "/ns/mark"
    const val PATH_STATE = "/ns/state"
    const val PATH_INFO = "/ns/info"
    const val PATH_ALERT = "/ns/alert"
    const val SOURCE = "Galaxy Watch"

    private val _watchName = MutableStateFlow<String?>(null)
    /** Nome do relógio Wear OS conectado ao celular (null = nenhum). */
    val watchName: StateFlow<String?> = _watchName

    fun refreshNodes(context: Context) {
        runCatching {
            Wearable.getNodeClient(context.applicationContext).connectedNodes
                .addOnSuccessListener { nodes -> _watchName.value = nodes.firstOrNull()?.displayName }
                .addOnFailureListener { _watchName.value = null }
        }
    }

    fun parse(line: String): LivePoint? {
        val p = line.trim().split(',')
        val t = p.getOrNull(0)?.toLongOrNull() ?: return null
        val hr = p.getOrNull(1)?.toIntOrNull() ?: return null
        return LivePoint(
            t, hr, p.getOrNull(2)?.toIntOrNull()?.takeIf { it >= 0 }, p.getOrNull(3)?.toIntOrNull()?.takeIf { it > 0 },
            tremor = p.getOrNull(4)?.toIntOrNull()?.takeIf { it >= 0 },
            eda = p.getOrNull(5)?.toDoubleOrNull()?.takeIf { it > 0 },
            skin = p.getOrNull(6)?.toDoubleOrNull()?.takeIf { it > 0 },
        )
    }

    private val _watchInfo = MutableStateFlow("")
    /** O que o relógio diz sobre os sensores de pele (ex.: "suor: lendo · pele: lendo"). */
    val watchInfo: StateFlow<String> = _watchInfo
    fun setWatchInfo(text: String) { _watchInfo.value = text.take(200) }

    /** Próxima dose ainda não tomada hoje, em texto curto para a tela do relógio. */
    fun nextMedText(): String {
        val today = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))
        val now = LocalTime.now()
        val doses = Store.doses.value
        return Store.meds.value.flatMap { m -> m.times.map { t -> m to t } }
            .filter { (m, t) -> doses.none { it.medId == m.id && it.day == today && it.time == t } }
            .filter { (_, t) -> runCatching { LocalTime.parse(t).isAfter(now.minusMinutes(30)) }.getOrDefault(false) }
            .minByOrNull { it.second }
            ?.let { (m, t) -> "$t ${m.name}" }.orEmpty()
    }
}

class WearLinkService : WearableListenerService() {
    private var lastReplyAt = 0L

    override fun onMessageReceived(event: MessageEvent) {
        val text = String(event.data, Charsets.UTF_8)
        when (event.path) {
            WearLink.PATH_LIVE -> {
                val p = WearLink.parse(text) ?: return
                // usa o relógio do celular para a tela (os dois relógios podem estar alguns segundos diferentes)
                LiveBus.push(p.hr, p.motion, p.rmssd, WearLink.SOURCE, tremor = p.tremor, eda = p.eda, skin = p.skin)
                reply(event.sourceNodeId)
            }
            WearLink.PATH_INFO -> WearLink.setWatchInfo(text)
            // modo do aviso trocado no relógio
            "/ns/mode" -> { AlarmSettings.init(this); AlarmSettings.set(br.com.neurosense.data.AlarmMode.of(text.trim())) }
            // aviso que o relógio deu sozinho, longe do celular: entra na contagem
            "/ns/alertlog" -> {
                val p = text.split('|')
                val at = p.getOrNull(0)?.toLongOrNull() ?: return
                Store.init(this)
                if (Store.alerts.value.none { it.at == at }) {
                    Store.addAlert(br.com.neurosense.data.AlertLog(at, p.getOrNull(1).orEmpty().split(", ").filter { it.isNotBlank() }))
                }
            }
            WearLink.PATH_BATCH -> LiveBus.backfill(text.lineSequence().mapNotNull(WearLink::parse).toList())
            WearLink.PATH_MARK -> text.trim().toLongOrNull()?.let { Marks.onWatchMark(this, it) }
        }
    }

    private fun reply(nodeId: String) {
        val now = System.currentTimeMillis()
        if (now - lastReplyAt < 5_000) return
        lastReplyAt = now
        val s = LiveBus.body.value
        // também leva o modo do aviso e o "seu normal", para o relógio conseguir avisar sozinho sem o celular
        val b = LiveBus.baseline.value
        AlarmSettings.init(this)
        val msg = "${s.level.name}|${s.level.label}|${s.stress}|${WearLink.nextMedText().replace('|', ' ')}" +
            "|${AlarmSettings.mode.value.name}|${b.rest}|${b.span}|${b.learned}"
        runCatching { Wearable.getMessageClient(this).sendMessage(nodeId, WearLink.PATH_STATE, msg.toByteArray()) }
    }
}

/** Momentos marcados pelo botão do relógio: viram um episódio provisório para detalhar depois. */
object Marks {
    private const val CHANNEL = "marcacoes"
    const val EXTRA_EPISODE = "editEpisode"

    fun onWatchMark(context: Context, t: Long) {
        Store.init(context)
        val (hr, stress) = LiveBus.snapshotAt(t)
        val added = Store.addEpisode(
            Episode(
                id = t, startedAt = t, symptoms = listOf(WATCH_MARK), intensity = 3, medsTakenToday = null,
                note = "", hr = hr, stress = stress, place = Store.placeAt(t), source = "relógio",
                signs = LiveBus.signsAt(t),
            )
        )
        if (added) notify(context, t)
    }

    private fun notify(context: Context, t: Long) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Momentos marcados no relógio", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val at = DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()))
        val open = PendingIntent.getActivity(
            context, (t % Int.MAX_VALUE).toInt(),
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(EXTRA_EPISODE, t),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_heart)
            .setColor(0xFFE5383B.toInt())
            .setContentTitle("Momento marcado às $at")
            .setContentText("Toque para contar o que você sentiu.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify((t % Int.MAX_VALUE).toInt(), n) }
    }
}
