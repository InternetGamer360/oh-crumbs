package com.hunterco.sourdoughassistant

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.time.LocalDate
import java.time.ZoneId

private const val CHANNEL_ID = "feed_reminders"
private const val NUDGE_CHANNEL_ID = "feed_nudges"
const val EXTRA_STARTER_ID = "starter_id"
const val EXTRA_DAY = "day"
const val EXTRA_KIND = "kind"
const val ACTION_FEED_FED = "com.hunterco.sourdoughassistant.FEED_FED"
const val ACTION_FEED_SNOOZE = "com.hunterco.sourdoughassistant.FEED_SNOOZE"
const val ACTION_FEED_DISMISS = "com.hunterco.sourdoughassistant.FEED_DISMISS"

private const val HOUR_MS = 60L * 60 * 1000
const val NUDGE_AFTER_MS = 2 * HOUR_MS
const val ALARM_AFTER_NUDGE_MS = 24 * HOUR_MS
const val ALARM_REPEAT_MS = HOUR_MS
const val SNOOZE_MS = HOUR_MS

/**
 * What goes off for a day that isn't marked fed, measured from that day's reminder time:
 * the usual reminder, a "you missed one" nudge 2 hours later, and a loud alarm 24 hours
 * after the nudge that repeats every hour until handled.
 */
enum class ReminderKind(val offsetMs: Long) {
    REMIND(0L),
    NUDGE(NUDGE_AFTER_MS),
    ALARM(NUDGE_AFTER_MS + ALARM_AFTER_NUDGE_MS),
}

object Reminders {

    fun ensureChannel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Feeding reminders", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        if (nm.getNotificationChannel(NUDGE_CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(NUDGE_CHANNEL_ID, "Missed feedings", NotificationManager.IMPORTANCE_HIGH)
            )
        }
    }

    private fun pendingIntent(ctx: Context, starterId: String, kind: ReminderKind, create: Boolean): PendingIntent? {
        val intent = Intent(ctx, ReminderReceiver::class.java).apply {
            data = Uri.parse("sourdough://feed/$starterId/${kind.name}")
            putExtra(EXTRA_STARTER_ID, starterId)
            putExtra(EXTRA_KIND, kind.name)
        }
        val flags = PendingIntent.FLAG_IMMUTABLE or
            (if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE)
        return PendingIntent.getBroadcast(ctx, 0, intent, flags)
    }

    /** Reminders from older versions were scheduled one per day for the first week. */
    private fun cancelLegacy(ctx: Context, starterId: String) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        for (day in 0 until FEED_DAYS) {
            val intent = Intent(ctx, ReminderReceiver::class.java).apply {
                data = Uri.parse("sourdough://starter/$starterId/$day")
            }
            PendingIntent.getBroadcast(ctx, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE)
                ?.let { am.cancel(it); it.cancel() }
        }
    }

    fun baseTime(s: Starter, day: Int, kind: ReminderKind): Long =
        s.dateOf(day).atTime(s.reminderHour, s.reminderMinute)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() + kind.offsetMs

    /** Whether a reminder of this kind for this day should still go off. */
    fun isWanted(s: Starter, day: Int, kind: ReminderKind): Boolean {
        if (!s.remindersOn || day < 0 || day in s.fedDays) return false
        return when (kind) {
            ReminderKind.REMIND, ReminderKind.NUDGE -> true
            // Feeding the next day also counts: the starter has been looked after.
            ReminderKind.ALARM -> (day + 1) !in s.fedDays && day != s.alarmDismissedDay
        }
    }

    /** Next time this kind should go off, or null if nothing is pending. */
    fun nextTrigger(s: Starter, kind: ReminderKind, now: Long): Long? {
        val today = s.dayIndexOf(LocalDate.now())
        var best: Long? = null
        for (day in maxOf(0, today - 3)..today + 2) {
            if (!isWanted(s, day, kind)) continue
            val base = baseTime(s, day, kind)
            val t = when {
                base > now -> base
                kind == ReminderKind.ALARM -> {
                    // Repeat every hour after the first alarm until handled.
                    val n = (now - base) / ALARM_REPEAT_MS + 1
                    maxOf(base + n * ALARM_REPEAT_MS, s.snoozedUntil)
                }
                else -> continue
            }
            if (best == null || t < best) best = t
        }
        return best
    }

    /** The day a reminder of this kind is going off for right now, or null if none is due. */
    fun dueDay(s: Starter, kind: ReminderKind, now: Long): Int? {
        val today = s.dayIndexOf(LocalDate.now())
        val slack = 60_000L
        for (day in today downTo maxOf(0, today - 3)) {
            if (isWanted(s, day, kind) && baseTime(s, day, kind) <= now + slack) {
                // Reminders and nudges go off once; only the alarm repeats.
                if (kind != ReminderKind.ALARM && now - baseTime(s, day, kind) > HOUR_MS) continue
                return day
            }
        }
        return null
    }

    private fun setAlarm(am: AlarmManager, at: Long, pi: PendingIntent) {
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    /** Schedule the next reminder, nudge and alarm for this starter (or cancel them). */
    fun schedule(ctx: Context, s: Starter) {
        cancelLegacy(ctx, s.id)
        val am = ctx.getSystemService(AlarmManager::class.java)
        val now = System.currentTimeMillis()
        for (kind in ReminderKind.entries) {
            val at = nextTrigger(s, kind, now)
            if (at != null) {
                setAlarm(am, at, pendingIntent(ctx, s.id, kind, create = true)!!)
            } else {
                pendingIntent(ctx, s.id, kind, create = false)?.let { am.cancel(it); it.cancel() }
            }
        }
    }

    fun cancel(ctx: Context, s: Starter) {
        cancelLegacy(ctx, s.id)
        val am = ctx.getSystemService(AlarmManager::class.java)
        for (kind in ReminderKind.entries) {
            pendingIntent(ctx, s.id, kind, create = false)?.let { am.cancel(it); it.cancel() }
        }
        clearNotifications(ctx, s.id)
        FeedAlarmService.stop(ctx, s.id)
    }

    fun scheduleAll(ctx: Context) {
        StarterStore.load(ctx).forEach { schedule(ctx, it) }
    }

    fun notificationId(starterId: String, kind: ReminderKind) = (starterId + kind.name).hashCode()

    fun clearNotifications(ctx: Context, starterId: String) {
        val nm = NotificationManagerCompat.from(ctx)
        nm.cancel(notificationId(starterId, ReminderKind.REMIND))
        nm.cancel(notificationId(starterId, ReminderKind.NUDGE))
    }

    /** Called after any change to a starter's fed days, from the app or a notification. */
    fun afterLogChange(ctx: Context, s: Starter) {
        val today = s.dayIndexOf(LocalDate.now())
        if (today in s.fedDays) clearNotifications(ctx, s.id)
        if (FeedAlarmService.dayFor(s.id)?.let { !isWanted(s, it, ReminderKind.ALARM) } != false) {
            FeedAlarmService.stop(ctx, s.id)
        }
        schedule(ctx, s)
    }

    fun actionIntent(ctx: Context, action: String, starterId: String, day: Int): PendingIntent {
        val intent = Intent(ctx, FeedActionReceiver::class.java).apply {
            this.action = action
            data = Uri.parse("sourdough://feed-action/$starterId/$action")
            putExtra(EXTRA_STARTER_ID, starterId)
            putExtra(EXTRA_DAY, day)
        }
        return PendingIntent.getBroadcast(
            ctx, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    fun openAppIntent(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 0,
        Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun postNotification(ctx: Context, s: Starter, day: Int, kind: ReminderKind) {
        ensureChannel(ctx)
        val builder = when (kind) {
            ReminderKind.NUDGE -> NotificationCompat.Builder(ctx, NUDGE_CHANNEL_ID)
                .setContentTitle("You missed a feeding: ${s.name}")
                .setContentText("Nothing logged for day ${day + 1} yet. Feed and log it to keep the alarm away.")
            else -> NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setContentTitle("Feed ${s.name}")
                .setContentText("Day ${day + 1} - time to feed your starter.")
        }
        val n = builder
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(openAppIntent(ctx))
            .addAction(android.R.drawable.ic_menu_add, "Fed it", actionIntent(ctx, ACTION_FEED_FED, s.id, day))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(notificationId(s.id, kind), n)
        } catch (_: SecurityException) {
            // notification permission not granted
        }
    }
}

/** Fed it / Snooze / Dismiss, from notification buttons and the full-screen alarm. */
object FeedActions {
    /** Marks today fed. */
    fun fed(ctx: Context, starterId: String) {
        val updated = StarterStore.update(ctx, starterId) { s ->
            val today = s.dayIndexOf(LocalDate.now())
            if (today < 0) s else s.copy(fedDays = s.fedDays + today, snoozedUntil = 0L)
        }
        FeedAlarmService.stop(ctx, starterId)
        updated?.let {
            Reminders.afterLogChange(ctx, it)
            Weather.recordIfMissing(ctx, starterId, it.dayIndexOf(LocalDate.now()))
        }
        StarterEvents.bump()
    }

    fun snooze(ctx: Context, starterId: String) {
        val updated = StarterStore.update(ctx, starterId) {
            it.copy(snoozedUntil = System.currentTimeMillis() + SNOOZE_MS)
        }
        FeedAlarmService.stop(ctx, starterId)
        updated?.let { Reminders.schedule(ctx, it) }
        StarterEvents.bump()
    }

    fun dismiss(ctx: Context, starterId: String, day: Int) {
        val updated = StarterStore.update(ctx, starterId) {
            it.copy(alarmDismissedDay = day, snoozedUntil = 0L)
        }
        FeedAlarmService.stop(ctx, starterId)
        updated?.let { Reminders.schedule(ctx, it) }
        StarterEvents.bump()
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_STARTER_ID) ?: return
        val starter = StarterStore.load(context).firstOrNull { it.id == id } ?: return
        val kind = intent.getStringExtra(EXTRA_KIND)
            ?.let { k -> ReminderKind.entries.firstOrNull { it.name == k } }
        if (kind == null) {
            // A reminder scheduled by an older version: move this starter to the new schedule.
            Reminders.schedule(context, starter)
            return
        }
        val now = System.currentTimeMillis()
        val day = Reminders.dueDay(starter, kind, now)
        if (day != null) {
            when (kind) {
                ReminderKind.ALARM -> if (starter.snoozedUntil <= now + 60_000L) {
                    ContextCompat.startForegroundService(context, FeedAlarmService.startIntent(context, id, day))
                }
                else -> Reminders.postNotification(context, starter, day, kind)
            }
        }
        Reminders.schedule(context, starter)
    }
}

class FeedActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_STARTER_ID) ?: return
        when (intent.action) {
            ACTION_FEED_FED -> FeedActions.fed(context, id)
            ACTION_FEED_SNOOZE -> FeedActions.snooze(context, id)
            ACTION_FEED_DISMISS -> FeedActions.dismiss(context, id, intent.getIntExtra(EXTRA_DAY, -1))
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) Reminders.scheduleAll(context)
    }
}
