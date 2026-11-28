package br.com.neurosense.reminders

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import br.com.neurosense.MainActivity
import br.com.neurosense.R
import br.com.neurosense.data.Medication
import br.com.neurosense.data.Store
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Lembretes locais de remédio: um alarme por horário cadastrado, repetido todo dia. */
object Reminders {
    const val CHANNEL = "remedios"
    private const val EXTRA_MED = "medId"
    private const val EXTRA_TIME = "time"
    private const val EXTRA_DAY = "day"
    private val DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Lembretes de remédio", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Avisa no horário de cada remédio cadastrado"
                }
            )
        }
    }

    fun scheduleAll(context: Context) {
        Store.init(context)
        Store.meds.value.forEach { m -> m.times.forEach { t -> schedule(context, m.id, t) } }
    }

    fun cancel(context: Context, med: Medication) {
        val am = context.getSystemService(AlarmManager::class.java)
        med.times.forEach { t -> am.cancel(alarmIntent(context, med.id, t)) }
    }

    fun requestCode(medId: Long, time: String) = "$medId@$time".hashCode()

    private fun alarmIntent(context: Context, medId: Long, time: String): PendingIntent =
        PendingIntent.getBroadcast(
            context, requestCode(medId, time),
            Intent(context, ReminderReceiver::class.java).putExtra(EXTRA_MED, medId).putExtra(EXTRA_TIME, time),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /** Próxima ocorrência de [time] (HH:mm) a partir de agora. */
    fun nextTrigger(time: String, now: ZonedDateTime = ZonedDateTime.now()): ZonedDateTime {
        val t = LocalTime.parse(time)
        var next = now.with(t).withSecond(0).withNano(0)
        if (!next.isAfter(now)) next = next.plusDays(1)
        return next
    }

    fun schedule(context: Context, medId: Long, time: String) {
        val am = context.getSystemService(AlarmManager::class.java)
        val at = nextTrigger(time).toInstant().toEpochMilli()
        val pi = alarmIntent(context, medId, time)
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    internal fun notify(context: Context, med: Medication, time: String) {
        val day = LocalDate.now(ZoneId.systemDefault()).format(DAY)
        val id = requestCode(med.id, time)
        val open = PendingIntent.getActivity(
            context, id, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val taken = PendingIntent.getBroadcast(
            context, id,
            Intent(context, DoseTakenReceiver::class.java)
                .putExtra(EXTRA_MED, med.id).putExtra(EXTRA_TIME, time).putExtra(EXTRA_DAY, day),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = if (med.dose.isBlank()) med.name else "${med.name} · ${med.dose}"
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_pill)
            .setColor(0xFFE5383B.toInt())
            .setContentTitle("Hora do remédio")
            .setContentText("$title — $time")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(0, "Tomei", taken)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(id, n) } // sem permissão: ignora
    }

    internal fun dismiss(context: Context, medId: Long, time: String) =
        NotificationManagerCompat.from(context).cancel(requestCode(medId, time))

    internal fun extras(intent: Intent) = Triple(
        intent.getLongExtra(EXTRA_MED, 0L),
        intent.getStringExtra(EXTRA_TIME).orEmpty(),
        intent.getStringExtra(EXTRA_DAY).orEmpty(),
    )
}

/** Dispara no horário: avisa (se a dose ainda não foi marcada) e agenda o dia seguinte. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Store.init(context)
        val (medId, time, _) = Reminders.extras(intent)
        val med = Store.meds.value.firstOrNull { it.id == medId } ?: return
        if (time !in med.times) return
        val today = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))
        val alreadyTaken = Store.doses.value.any { it.medId == medId && it.day == today && it.time == time }
        if (!alreadyTaken) Reminders.notify(context, med, time)
        Reminders.schedule(context, medId, time)
    }
}

/** Botão "Tomei" da notificação. */
class DoseTakenReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Store.init(context)
        val (medId, time, day) = Reminders.extras(intent)
        if (medId != 0L && time.isNotEmpty() && day.isNotEmpty()) Store.markTaken(medId, day, time)
        Reminders.dismiss(context, medId, time)
    }
}

/** Alarmes somem ao reiniciar o celular ou mudar a hora: reagenda tudo. */
class RescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Reminders.scheduleAll(context)
    }
}
