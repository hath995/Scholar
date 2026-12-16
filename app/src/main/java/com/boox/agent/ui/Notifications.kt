package com.boox.agent.ui

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.boox.agent.AgentService
import com.boox.agent.R

object Notifications {
    const val CHANNEL = "boox_agent"
    const val CHANNEL_ALARMS = "boox_agent_alarms"
    const val CAPTURE_ID = 1000
    const val WORK_ID = 1001
    const val EXTRA_TEXT = "agent_text"

    private fun nm(ctx: Context) = ctx.getSystemService(NotificationManager::class.java)

    fun ensureChannel(ctx: Context) {
        val ch = NotificationChannel(CHANNEL, "Scholar", NotificationManager.IMPORTANCE_LOW)
        nm(ctx).createNotificationChannel(ch)
        val alarms = NotificationChannel(CHANNEL_ALARMS, "Agent alarms & timers", NotificationManager.IMPORTANCE_HIGH).apply {
            enableVibration(true)
        }
        nm(ctx).createNotificationChannel(alarms)
    }

    /** Persistent notification with a "Read screen" action, shown while capture is active. */
    fun showCapture(ctx: Context) {
        val pi = PendingIntent.getService(
            ctx, 0,
            Intent(ctx, AgentService::class.java).putExtra(
                EXTRA_TEXT,
                "Use the screen_ocr tool to read all text currently shown on the screen, " +
                    "then reply with that transcription. Do not call other tools.",
            ),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = base(ctx, "Screen capture on", "Open a note, then tap Read screen")
            .addAction(0, "Read screen", pi)
            .setOngoing(true)
            .build()
        nm(ctx).notify(CAPTURE_ID, n)
    }

    fun cancelCapture(ctx: Context) = nm(ctx).cancel(CAPTURE_ID)

    fun work(ctx: Context, text: String) =
        nm(ctx).notify(WORK_ID, base(ctx, "Scholar", text).setOngoing(true).build())

    fun result(ctx: Context, text: String) =
        nm(ctx).notify(WORK_ID, base(ctx, "Scholar", text).build())

    fun foreground(ctx: Context): Notification =
        base(ctx, "Scholar", "Working").setOngoing(true).build()

    fun alarmFired(ctx: Context, id: Int, text: String) {
        val pi = PendingIntent.getActivity(
            ctx, id,
            Intent(ctx, com.boox.agent.MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL_ALARMS)
            .setSmallIcon(R.drawable.ic_stat_agent)
            .setContentTitle("Scholar")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        nm(ctx).notify(id, n)
    }

    private fun base(ctx: Context, title: String, text: String) =
        NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_agent)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_LOW)
}
