package com.hunterco.sourdoughassistant

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.time.ZoneId

private const val CHANNEL_ID = "feed_reminders"
const val EXTRA_STARTER_ID = "starter_id"
const val EXTRA_DAY = "day"

object Reminders {

    fun ensureChannel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Feeding reminders", NotificationManager.IMPORTANCE_HIGH)
            )
        }
    }

    private fun pendingIntent(ctx: Context, starterId: String, day: Int, create: Boolean): PendingIntent? {
        val intent = Intent(ctx, ReminderReceiver::class.java).apply {
            data = Uri.parse("sourdough://starter/$starterId/$day")
            putExtra(EXTRA_STARTER_ID, starterId)
            putExtra(EXTRA_DAY, day)
        }
        val flags = PendingIntent.FLAG_IMMUTABLE or
            (if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE)
        return PendingIntent.getBroadcast(ctx, 0, intent, flags)
    }

    /** Schedule one reminder per remaining day (today onward) at the starter's reminder time. */
    fun schedule(ctx: Context, s: Starter) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val now = System.currentTimeMillis()
        for (day in 0 until FEED_DAYS) {
            val trigger = s.dateOf(day)
                .atTime(s.reminderHour, s.reminderMinute)
                .atZone(ZoneId.systemDefault())
                .toInstant().toEpochMilli()
            val pi = pendingIntent(ctx, s.id, day, create = true)!!
            if (trigger > now && day !in s.fedDays) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi)
            } else {
                am.cancel(pi)
            }
        }
    }

    fun cancel(ctx: Context, s: Starter) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        for (day in 0 until FEED_DAYS) {
            pendingIntent(ctx, s.id, day, create = false)?.let {
                am.cancel(it)
                it.cancel()
            }
        }
    }

    fun scheduleAll(ctx: Context) {
        StarterStore.load(ctx).forEach { schedule(ctx, it) }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_STARTER_ID) ?: return
        val day = intent.getIntExtra(EXTRA_DAY, -1)
        val starter = StarterStore.load(context).firstOrNull { it.id == id } ?: return
        if (day !in 0 until FEED_DAYS || day in starter.fedDays) return

        Reminders.ensureChannel(context)
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Feed ${starter.name}")
            .setContentText("Day ${day + 1} of $FEED_DAYS - time to feed your starter.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        try {
            NotificationManagerCompat.from(context).notify((id + day).hashCode(), n)
        } catch (_: SecurityException) {
            // notification permission not granted
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) Reminders.scheduleAll(context)
    }
}
