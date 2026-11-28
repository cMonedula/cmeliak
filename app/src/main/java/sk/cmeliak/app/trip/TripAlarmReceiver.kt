package sk.cmeliak.app.trip

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import sk.cmeliak.app.MainActivity
import sk.cmeliak.app.R

/**
 * Reliable departure reminder (15 min before) and arrival wake-up alarm (5 min before alighting).
 */
class TripAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra(EXTRA_TITLE) ?: "Čmeliak – Pripomienka"
        val body = intent.getStringExtra(EXTRA_BODY) ?: "Blíži sa tvoj vlak."
        val notifId = intent.getIntExtra(EXTRA_NOTIF_ID, 8801)

        val nm = context.getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Budík na výstup a pripomienky odchodu",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Dôležité upozornenia 15 min pred odchodom alebo 5 min pred vystúpením"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 400, 200, 400, 200, 500)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(channel)

        val openApp = PendingIntent.getActivity(
            context,
            notifId,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_cmeliak)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVibrate(longArrayOf(0, 400, 200, 400, 200, 500))
            .setAutoCancel(true)
            .setContentIntent(openApp)
            .build()

        nm.notify(notifId, notification)
    }

    companion object {
        private const val CHANNEL_ID = "cmeliak_trip_alarms"
        private const val EXTRA_TITLE = "alarm_title"
        private const val EXTRA_BODY = "alarm_body"
        private const val EXTRA_NOTIF_ID = "alarm_notif_id"

        fun scheduleAlarm(
            context: Context,
            triggerAtMillis: Long,
            title: String,
            body: String,
            requestCode: Int
        ): Boolean {
            if (triggerAtMillis <= System.currentTimeMillis()) return false
            val am = context.getSystemService(AlarmManager::class.java) ?: return false
            val intent = Intent(context, TripAlarmReceiver::class.java).apply {
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_BODY, body)
                putExtra(EXTRA_NOTIF_ID, requestCode)
            }
            val pi = PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            return true
        }
    }
}
