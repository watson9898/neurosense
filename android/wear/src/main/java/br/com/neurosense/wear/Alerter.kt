package br.com.neurosense.wear

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import br.com.neurosense.data.AlarmMode
import br.com.neurosense.data.Baseline

/** Preferências guardadas no relógio: modo do aviso e o "seu normal" recebido do celular. */
object WatchPrefs {
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("neurosense", Context.MODE_PRIVATE)

    fun mode(context: Context): AlarmMode = AlarmMode.of(prefs(context).getString("alarmMode", null))

    /** Quando o modo foi trocado no próprio relógio (o celular não sobrescreve nos segundos seguintes). */
    @Volatile var modeChangedAt = 0L

    fun setMode(context: Context, mode: AlarmMode) {
        prefs(context).edit().putString("alarmMode", mode.name).apply()
        WatchState.mode.value = mode
    }

    /** Repouso e faixa aprendidos pelo celular; null se o celular nunca enviou. */
    fun baseline(context: Context): Baseline? {
        val p = prefs(context)
        val rest = p.getFloat("rest", 0f)
        if (rest <= 0f) return null
        return Baseline(rest.toDouble(), p.getFloat("span", 40f).toDouble(), p.getBoolean("learned", false))
    }

    fun setBaseline(context: Context, rest: Double, span: Double, learned: Boolean) {
        if (rest !in 35.0..120.0 || span !in 20.0..80.0) return
        prefs(context).edit().putFloat("rest", rest.toFloat()).putFloat("span", span.toFloat()).putBoolean("learned", learned).apply()
    }
}

/**
 * O aviso no relógio: mostra na tela e, conforme o modo escolhido, toca e/ou vibra.
 * Usado tanto quando o celular manda avisar quanto quando o relógio detecta sozinho.
 */
object Alerter {
    private val PATTERN = longArrayOf(0, 500, 200, 500, 200, 800)

    fun fire(context: Context, signs: String) {
        val app = context.applicationContext
        val mode = WatchPrefs.mode(app)
        WatchState.alertText.value = signs
        WatchState.alertAt.value = System.currentTimeMillis()

        if (mode.vibrate) runCatching {
            val vibrator = app.getSystemService(Vibrator::class.java)
            val effect = VibrationEffect.createWaveform(PATTERN, -1)
            if (Build.VERSION.SDK_INT >= 33) {
                vibrator?.vibrate(effect, VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_ALARM).build())
            } else vibrator?.vibrate(effect)
        }
        runCatching {
            val nm = app.getSystemService(NotificationManager::class.java)
            // som e vibração pertencem ao canal: um canal por modo
            val channel = "sinais_" + mode.name.lowercase()
            if (nm.getNotificationChannel(channel) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(channel, "Sinais coincidindo · ${mode.label}", NotificationManager.IMPORTANCE_HIGH).apply {
                        enableVibration(mode.vibrate)
                        if (mode.vibrate) vibrationPattern = PATTERN
                        if (mode.sound) setSound(
                            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                        ) else setSound(null, null)
                    }
                )
            }
            val open = PendingIntent.getActivity(
                app, 2, Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            nm.notify(
                2,
                Notification.Builder(app, channel)
                    .setSmallIcon(R.drawable.ic_heart)
                    .setContentTitle("Sinais coincidindo")
                    .setContentText("$signs. Se puder, pare e fique em um lugar seguro.")
                    .setCategory(Notification.CATEGORY_ALARM)
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .setTimeoutAfter(5 * 60_000L)
                    .build(),
            )
        }
    }
}
