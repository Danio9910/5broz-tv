package com.fivebroz.android.data

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.fivebroz.android.R
import com.fivebroz.android.player.LivePlayerActivity

/** «ذكّرني»: a quiet notification a few minutes before a programme or match starts. */
object LiveReminders {
    private fun pending(ctx: Context, r: Live.Reminder): PendingIntent {
        val intent = Intent(ctx, LiveReminderReceiver::class.java)
            .putExtra("channelId", r.channelId)
            .putExtra("channelName", r.channelName)
            .putExtra("title", r.title)
            .putExtra("start", r.start)
        val code = (r.channelId * 31 + r.start / 60_000).toInt()
        return PendingIntent.getBroadcast(
            ctx, code, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun schedule(ctx: Context, r: Live.Reminder) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        // five minutes before, or right away when it is about to start
        val at = maxOf(r.start - 5 * 60_000L, System.currentTimeMillis() + 5_000L)
        runCatching {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending(ctx, r))
        }
    }

    fun cancel(ctx: Context, r: Live.Reminder) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        runCatching { am.cancel(pending(ctx, r)) }
    }
}

class LiveReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val channelId = intent.getLongExtra("channelId", -1)
        val channelName = intent.getStringExtra("channelName") ?: ""
        val title = intent.getStringExtra("title") ?: ""
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel("live", "مباشر", NotificationManager.IMPORTANCE_HIGH),
        )
        val open = Intent(ctx, LivePlayerActivity::class.java)
            .putExtra("channelId", channelId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val tap = PendingIntent.getActivity(
            ctx, channelId.toInt(), open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val note = NotificationCompat.Builder(ctx, "live")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title.ifBlank { "يبدأ الحين" })
            .setContentText("على $channelName — اضغط وافتح القناة")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(tap)
            .build()
        runCatching { nm.notify((channelId * 7 + title.hashCode()).toInt(), note) }
    }
}
