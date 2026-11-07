package com.hunterco.sourdoughassistant

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.runtime.mutableStateListOf
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

const val MAX_TIMERS = 5
const val EXTRA_TIMER_ID = "timer_id"
const val ACTION_STOP = "com.hunterco.sourdoughassistant.STOP_ALARM"
private const val ALARM_CHANNEL = "timer_alarms"
private const val ALARM_NOTIF_ID = 4242

enum class TimerState { IDLE, RUNNING, PAUSED, FINISHED }

data class TimerItem(
    val id: String,
    val label: String,
    val totalMs: Long,
    /** Time left while IDLE or PAUSED. */
    val remainingMs: Long,
    /** Wall-clock end time while RUNNING. */
    val endAt: Long,
    val state: TimerState,
) {
    fun remaining(now: Long): Long = when (state) {
        TimerState.RUNNING -> maxOf(0L, endAt - now)
        TimerState.FINISHED -> 0L
        else -> remainingMs
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("label", label); put("totalMs", totalMs)
        put("remainingMs", remainingMs); put("endAt", endAt); put("state", state.name)
    }

    companion object {
        fun fromJson(o: JSONObject) = TimerItem(
            id = o.getString("id"),
            label = o.optString("label"),
            totalMs = o.getLong("totalMs"),
            remainingMs = o.optLong("remainingMs"),
            endAt = o.optLong("endAt"),
            state = TimerState.valueOf(o.getString("state")),
        )
    }
}

object TimerStore {
    private fun file(ctx: Context) = File(ctx.filesDir, "timers.json")

    @Synchronized
    fun load(ctx: Context): List<TimerItem> {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).map { TimerItem.fromJson(arr.getJSONObject(it)) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun save(ctx: Context, list: List<TimerItem>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        val tmp = File(ctx.filesDir, "timers.json.tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(file(ctx))
    }
}

/** Ids of timers whose alarm is currently sounding. Observed by the UI. */
object RingState {
    val ids = mutableStateListOf<String>()
}

object TimerEngine {
    private fun pi(ctx: Context, id: String, create: Boolean): PendingIntent? {
        val intent = Intent(ctx, TimerReceiver::class.java).apply {
            data = Uri.parse("sourdough://timer/$id")
            putExtra(EXTRA_TIMER_ID, id)
        }
        val flags = PendingIntent.FLAG_IMMUTABLE or
            (if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE)
        return PendingIntent.getBroadcast(ctx, 0, intent, flags)
    }

    private fun cancelAlarm(ctx: Context, id: String) {
        pi(ctx, id, create = false)?.let {
            ctx.getSystemService(AlarmManager::class.java).cancel(it)
            it.cancel()
        }
    }

    /** Start or resume: runs for remainingMs from now and schedules the alarm. */
    fun start(ctx: Context, t: TimerItem, now: Long): TimerItem {
        val end = now + t.remainingMs
        val am = ctx.getSystemService(AlarmManager::class.java)
        val p = pi(ctx, t.id, create = true)!!
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, end, p)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, end, p)
        }
        return t.copy(state = TimerState.RUNNING, endAt = end)
    }

    fun pause(ctx: Context, t: TimerItem, now: Long): TimerItem {
        cancelAlarm(ctx, t.id)
        return t.copy(state = TimerState.PAUSED, remainingMs = maxOf(0L, t.endAt - now), endAt = 0L)
    }

    fun reset(ctx: Context, t: TimerItem): TimerItem {
        cancelAlarm(ctx, t.id)
        stopRinging(ctx, t.id)
        return t.copy(state = TimerState.IDLE, remainingMs = t.totalMs, endAt = 0L)
    }

    fun delete(ctx: Context, t: TimerItem) {
        cancelAlarm(ctx, t.id)
        stopRinging(ctx, t.id)
    }

    fun stopRinging(ctx: Context, id: String) {
        if (id in RingState.ids) {
            ctx.startService(
                Intent(ctx, TimerAlarmService::class.java).setAction(ACTION_STOP).putExtra(EXTRA_TIMER_ID, id)
            )
        }
    }
}

class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_TIMER_ID) ?: return
        ContextCompat.startForegroundService(
            context,
            Intent(context, TimerAlarmService::class.java).putExtra(EXTRA_TIMER_ID, id),
        )
    }
}

/** Foreground service that loops the alarm sound and vibration until the user stops it. */
class TimerAlarmService : Service() {
    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra(EXTRA_TIMER_ID)
        if (intent?.action == ACTION_STOP) {
            handleStop(id)
            return START_NOT_STICKY
        }
        if (id != null) {
            markFinished(id)
            if (id !in RingState.ids) RingState.ids.add(id)
        }
        ensureForeground()
        startRinging()
        return START_NOT_STICKY
    }

    private fun markFinished(id: String) {
        val list = TimerStore.load(this)
        TimerStore.save(this, list.map {
            if (it.id == id) it.copy(state = TimerState.FINISHED, remainingMs = 0L, endAt = 0L) else it
        })
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(ALARM_CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(ALARM_CHANNEL, "Timer alarms", NotificationManager.IMPORTANCE_HIGH).apply {
                    setSound(null, null)
                    enableVibration(false)
                }
            )
        }
        val labels = TimerStore.load(this).filter { it.id in RingState.ids }
            .joinToString(", ") { it.label.ifBlank { "Timer" } }
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, TimerAlarmService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, ALARM_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Timer done")
            .setContentText(labels.ifBlank { "Time's up" })
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stop)
            .build()
    }

    private fun ensureForeground() {
        val n = buildNotification()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED else 0
        ServiceCompat.startForeground(this, ALARM_NOTIF_ID, n, type)
    }

    @Suppress("DEPRECATION")
    private fun startRinging() {
        if (player == null) {
            try {
                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                player = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    setDataSource(this@TimerAlarmService, uri)
                    isLooping = true
                    prepare()
                    start()
                }
            } catch (_: Exception) {
                player = null
            }
        }
        if (vibrator == null) {
            vibrator = getSystemService(VIBRATOR_SERVICE) as? Vibrator
            vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 600, 400), 0))
        }
    }

    private fun handleStop(id: String?) {
        if (id == null) RingState.ids.clear() else RingState.ids.remove(id)
        if (RingState.ids.isEmpty()) {
            stopRingingNow()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        } else {
            getSystemService(NotificationManager::class.java).notify(ALARM_NOTIF_ID, buildNotification())
        }
    }

    private fun stopRingingNow() {
        try { player?.stop() } catch (_: Exception) {}
        player?.release()
        player = null
        vibrator?.cancel()
        vibrator = null
    }

    override fun onDestroy() {
        stopRingingNow()
        super.onDestroy()
    }
}
