package com.rehansyed.batterysync.wear

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.rehansyed.batterysync.shared.Protocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * "Find watch": the phone asks the watch to ring and vibrate for [Protocol.FIND_WATCH_MS].
 *
 * Sound (alarm stream at full volume) and vibration start in this process right away; the Stop
 * screen is started as an activity and, in case Android blocks a background start, also offered as a
 * high-priority notification with a full-screen intent and a Stop action. Stop, the timeout and a
 * "stop" message from the phone all end sound, vibration, notification and screen.
 */
object FindWatch {
    private const val CHANNEL = "find_watch"
    private const val NOTIFICATION_ID = 0x46
    private const val ACTION_STOP = "com.rehansyed.batterysync.wear.FIND_STOP"

    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var savedVolume = -1
    private val timeout = Runnable { appContext?.let(::stopNow) }
    private var appContext: Context? = null

    private val _ringing = MutableStateFlow(false)

    /** True from the start request until stopped or timed out; the Stop screen closes when it turns false. */
    val ringing: StateFlow<Boolean> = _ringing

    /** Start ringing (safe to call from any thread); a second start only restarts the 30 s timer. */
    fun start(context: Context) {
        val app = context.applicationContext
        main.post { startNow(app) }
    }

    /** Stop ringing (safe to call from any thread). */
    fun stop(context: Context) {
        val app = context.applicationContext
        main.post { stopNow(app) }
    }

    private fun startNow(context: Context) {
        appContext = context
        main.removeCallbacks(timeout)
        main.postDelayed(timeout, Protocol.FIND_WATCH_MS)
        if (_ringing.value) return
        _ringing.value = true
        runCatching {
            val pm = context.getSystemService(PowerManager::class.java)
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "battery-sync:find-watch").apply { acquire(Protocol.FIND_WATCH_MS + 2_000) }
        }
        startSound(context)
        startVibration(context)
        showNotification(context)
        runCatching {
            context.startActivity(Intent(context, FindWatchActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        }
    }

    private fun stopNow(context: Context) {
        main.removeCallbacks(timeout)
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        if (savedVolume >= 0) {
            runCatching { context.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_ALARM, savedVolume, 0) }
            savedVolume = -1
        }
        runCatching { vibrator(context).cancel() }
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
        runCatching { context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID) }
        _ringing.value = false
    }

    private fun startSound(context: Context) = runCatching {
        val audio = context.getSystemService(AudioManager::class.java)
        savedVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        audio.setStreamVolume(AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
        val uri = RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        player = MediaPlayer().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            setDataSource(context, uri)
            isLooping = true
            prepare()
            start()
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrator(context: Context): Vibrator =
        if (Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java).defaultVibrator
        else context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator

    private fun startVibration(context: Context) = runCatching {
        val effect = VibrationEffect.createWaveform(longArrayOf(0, 700, 400), 0)
        if (Build.VERSION.SDK_INT >= 33) vibrator(context).vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        else vibrator(context).vibrate(effect)
    }

    private fun showNotification(context: Context) = runCatching {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Find watch", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null); enableVibration(false); setShowBadge(false)
            },
        )
        val screen = PendingIntent.getActivity(
            context, 0, Intent(context, FindWatchActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getBroadcast(
            context, 1, Intent(context, FindWatchReceiver::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_bs_alarm)
            .setContentTitle("Find watch")
            .setContentText("Ringing. Tap to stop.")
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)
            .setTimeoutAfter(Protocol.FIND_WATCH_MS)
            .setContentIntent(screen)
            .setFullScreenIntent(screen, true)
            .addAction(0, "Stop", stop)
            .build()
        nm.notify(NOTIFICATION_ID, n)
    }

    /** The notification's Stop action. */
    class FindWatchReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ACTION_STOP) stop(context)
        }
    }
}

/** The Stop screen: shows over the lock screen and turns the display on; closes itself when ringing ends. */
class FindWatchActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            MaterialTheme {
                val ringing by FindWatch.ringing.collectAsState()
                LaunchedEffect(ringing) { if (!ringing) finish() }
                Column(
                    Modifier.fillMaxSize().padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("Find watch", style = MaterialTheme.typography.titleMedium)
                    Button(onClick = { FindWatch.stop(this@FindWatchActivity) }) { Text("Stop") }
                }
            }
        }
    }
}
