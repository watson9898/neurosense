package br.com.neurosense.live

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import br.com.neurosense.MainActivity
import br.com.neurosense.R
import br.com.neurosense.data.AlertLog
import br.com.neurosense.data.Store
import com.google.android.gms.wearable.Wearable

/**
 * O aviso de "sinais coincidindo": apita e vibra no celular e faz o relógio vibrar.
 * O texto descreve o que os sensores mostram; não afirma que uma crise vai acontecer.
 */
object AuraAlert {
    private const val CHANNEL = "sinais_coincidindo"
    private const val NOTIFICATION_ID = 7001
    private val PATTERN = longArrayOf(0, 500, 200, 500, 200, 800)

    /** [test] = disparado pelo botão "Testar o aviso": não entra na contagem. */
    fun fire(context: Context, signs: List<String>, at: Long = System.currentTimeMillis(), test: Boolean = false) {
        val app = context.applicationContext
        Store.init(app)
        if (!test && Store.alerts.value.none { it.at == at }) Store.addAlert(AlertLog(at, signs))
        val list = signs.joinToString(", ")
        notifyPhone(app, list, test)
        // relógio: vibra e mostra o aviso na tela
        runCatching {
            Wearable.getNodeClient(app).connectedNodes.addOnSuccessListener { nodes ->
                nodes.forEach { n ->
                    Wearable.getMessageClient(app).sendMessage(n.id, WearLink.PATH_ALERT, ((if (test) "Teste: " else "") + list).toByteArray())
                }
            }
        }
    }

    private fun notifyPhone(context: Context, signs: String, test: Boolean) {
        val nm = context.getSystemService(NotificationManager::class.java)
        AlarmSettings.init(context)
        val mode = AlarmSettings.mode.value
        // som e vibração pertencem ao canal no Android: um canal por modo de aviso
        val channel = "sinais_" + mode.name.lowercase()
        runCatching { nm.deleteNotificationChannel(CHANNEL) }
        if (nm.getNotificationChannel(channel) == null) {
            val ch = NotificationChannel(channel, "Sinais coincidindo · ${mode.label}", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Avisa quando suor, tremor, temperatura da pele e tensão se alteram juntos"
                enableVibration(mode.vibrate)
                if (mode.vibrate) vibrationPattern = PATTERN
                if (mode.sound) setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                ) else setSound(null, null)
            }
            nm.createNotificationChannel(ch)
        }
        val open = PendingIntent.getActivity(
            context, NOTIFICATION_ID,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = "Alterados juntos: $signs. É o conjunto que você relata antes de um déjà vu. " +
            "Não é certeza: se puder, pare o que está fazendo e fique em um lugar seguro."
        val n = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_heart)
            .setColor(0xFFE5383B.toInt())
            .setContentTitle(if (test) "Teste do aviso" else "Sinais do corpo coincidindo")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setTimeoutAfter(5 * 60_000L)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, n) }
    }
}
