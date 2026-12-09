package com.hunterco.sourdoughassistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import java.time.LocalDate

private const val FEED_ALARM_CHANNEL = "feed_alarms"
private const val FEED_ALARM_NOTIF_ID = 4343
/** Each ring lasts up to this long, then goes quiet until the next hourly repeat. */
private const val RING_MAX_MS = 5L * 60 * 1000

/** Loud, looping missed-feeding alarm with a full-screen prompt. */
class FeedAlarmService : Service() {
    companion object {
        /** Starter id -> missed day, for alarms sounding now. Observed by the alarm screen. */
        val ringing = mutableStateMapOf<String, Int>()

        fun dayFor(starterId: String): Int? = ringing[starterId]

        fun startIntent(ctx: Context, starterId: String, day: Int): Intent =
            Intent(ctx, FeedAlarmService::class.java)
                .putExtra(EXTRA_STARTER_ID, starterId)
                .putExtra(EXTRA_DAY, day)

        private var instance: FeedAlarmService? = null

        /** Stop one starter's alarm (or all, with null). Main thread only. */
        fun stop(ctx: Context, starterId: String?) {
            instance?.handleStop(starterId) ?: run {
                if (starterId == null) ringing.clear() else ringing.remove(starterId)
            }
        }
    }

    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private val handler = Handler(Looper.getMainLooper())
    private val quiet = Runnable { handleStop(null) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        instance = this
        val id = intent?.getStringExtra(EXTRA_STARTER_ID)
        if (intent != null && id != null) ringing[id] = intent.getIntExtra(EXTRA_DAY, -1)
        // Foreground first: Android requires it soon after startForegroundService.
        ensureForeground()
        if (ringing.isEmpty()) {
            handleStop(null)
            return START_NOT_STICKY
        }
        startRinging()
        handler.removeCallbacks(quiet)
        handler.postDelayed(quiet, RING_MAX_MS)
        return START_NOT_STICKY
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(FEED_ALARM_CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(FEED_ALARM_CHANNEL, "Missed-feeding alarms", NotificationManager.IMPORTANCE_HIGH).apply {
                    setSound(null, null)
                    enableVibration(false)
                }
            )
        }
        val starters = StarterStore.load(this)
        val entry = ringing.entries.firstOrNull()
        val starter = entry?.let { e -> starters.firstOrNull { it.id == e.key } }
        val names = ringing.keys.mapNotNull { id -> starters.firstOrNull { it.id == id }?.name }
        val fullScreen = PendingIntent.getActivity(
            this, 0,
            Intent(this, FeedAlarmActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION
            ),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = NotificationCompat.Builder(this, FEED_ALARM_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Your starter is hungry!")
            .setContentText(
                if (names.isEmpty()) "A feeding was missed." else "${names.joinToString(", ")} missed a feeding."
            )
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setContentIntent(fullScreen)
            .setFullScreenIntent(fullScreen, true)
        if (starter != null && entry != null) {
            b.addAction(0, "Fed it", Reminders.actionIntent(this, ACTION_FEED_FED, starter.id, entry.value))
            b.addAction(0, "Snooze 1 hr", Reminders.actionIntent(this, ACTION_FEED_SNOOZE, starter.id, entry.value))
            b.addAction(0, "Dismiss", Reminders.actionIntent(this, ACTION_FEED_DISMISS, starter.id, entry.value))
        }
        return b.build()
    }

    private fun ensureForeground() {
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED else 0
        ServiceCompat.startForeground(this, FEED_ALARM_NOTIF_ID, buildNotification(), type)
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
                    setDataSource(this@FeedAlarmService, uri)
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
        if (id == null) ringing.clear() else ringing.remove(id)
        if (ringing.isEmpty()) {
            handler.removeCallbacks(quiet)
            stopRingingNow()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        } else {
            getSystemService(NotificationManager::class.java).notify(FEED_ALARM_NOTIF_ID, buildNotification())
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
        if (instance === this) instance = null
        handler.removeCallbacks(quiet)
        stopRingingNow()
        ringing.clear()
        super.onDestroy()
    }
}

/** Full-screen alarm shown over the lock screen. */
class FeedAlarmActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent { SourdoughTheme { AlarmScreen() } }
    }

    @androidx.compose.runtime.Composable
    private fun AlarmScreen() {
        val entry = FeedAlarmService.ringing.entries.firstOrNull()
        LaunchedEffect(entry == null) { if (entry == null) finish() }
        if (entry == null) return
        val starter = StarterStore.load(this).firstOrNull { it.id == entry.key }
        val ctx = this
        val lastFed = starter?.fedDays?.filter { it <= starter.dayIndexOf(LocalDate.now()) }?.maxOrNull()
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.primary) {
            Column(
                Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    "Oh crumbs!",
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    "${starter?.name ?: "Your starter"} missed a feeding.",
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    if (starter == null || lastFed == null) "No feedings logged yet."
                    else "Last fed: " + starter.dateOf(lastFed)
                        .format(java.time.format.DateTimeFormatter.ofPattern("EEE, MMM d")),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
                Spacer(Modifier.height(32.dp))
                Button(
                    onClick = { FeedActions.fed(ctx, entry.key) },
                    modifier = Modifier.fillMaxWidth().height(64.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Oven, contentColor = Color.White),
                ) { Text("Fed it", style = MaterialTheme.typography.titleLarge) }
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = { FeedActions.snooze(ctx, entry.key) },
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onPrimary),
                ) { Text("Snooze 1 hour") }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { FeedActions.dismiss(ctx, entry.key, entry.value) }) {
                    Text("Dismiss for this day", color = MaterialTheme.colorScheme.onPrimary)
                }
            }
        }
    }
}
