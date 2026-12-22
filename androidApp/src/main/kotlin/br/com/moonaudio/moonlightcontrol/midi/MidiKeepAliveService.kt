package br.com.moonaudio.moonlightcontrol.midi

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import br.com.moonaudio.moonlightcontrol.R
import br.com.moonaudio.moonlightcontrol.shared.MidiKeepAlive

/**
 * Keeps MIDI reading alive while another app (e.g. a mixer) is in front (BRIEF §6, feature
 * "midiBackground"): a foreground service of type "connected device" with a notification that names
 * the controllers and has a "Stop" button; while the app is not visible (screen off included) it also
 * keeps the CPU and Wi-Fi awake, so pads still reach the lights quickly. It runs only while the page
 * reads MIDI. Everything happens in the app's process: state goes through [Shared].
 */
class MidiKeepAliveService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private val wifiLocks = mutableListOf<WifiManager.WifiLock>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Shared.service = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // "Stop" in the notification: the app tells the page and stops reading (which stops us).
            Handler(Looper.getMainLooper()).post { Shared.onStopRequested?.invoke() ?: stopSelf() }
            return START_NOT_STICKY
        }
        refresh()
        return START_NOT_STICKY
    }

    /** Notification and locks from [Shared]. */
    fun refresh() {
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification(Shared.ports),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0,
            )
        } catch (e: Exception) { // e.g. not allowed from the background
            Log.w(TAG, "startForeground refused", e)
            stopSelf()
            return
        }
        setAwake(Shared.background)
    }

    private fun notification(ports: List<String>): Notification {
        val channelId = channel(this)
        val open = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }
        val openIntent = open?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, MidiKeepAliveService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = if (ports.isEmpty()) {
            getString(R.string.midi_keepalive_waiting)
        } else {
            getString(R.string.midi_keepalive_active, ports.joinToString(", "))
        }
        return NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.midi_keepalive_stop), stopIntent)
            .build()
    }

    /** CPU and Wi-Fi awake while the app is not visible (screen off included); released otherwise. */
    private fun setAwake(on: Boolean) {
        if (on) {
            if (wakeLock == null) {
                wakeLock = getSystemService(PowerManager::class.java)
                    ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MoonLightControl:midi")
                    // Released when the app comes back or reading stops; the timeout is only a net
                    // against a lock left behind (a show rarely lasts longer).
                    ?.apply { setReferenceCounted(false); acquire(WAKE_LOCK_TIMEOUT_MS) }
            }
            if (wifiLocks.isEmpty()) {
                val wifi = applicationContext.getSystemService(WifiManager::class.java)
                if (wifi != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        wifiLocks += wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "MoonLightControl:midi-ll")
                    }
                    @Suppress("DEPRECATION") // Still effective before Android 14; harmless after.
                    wifiLocks += wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "MoonLightControl:midi-hp")
                    wifiLocks.forEach { it.setReferenceCounted(false); it.acquire() }
                }
            }
        } else {
            releaseLocks()
        }
    }

    private fun releaseLocks() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        wifiLocks.forEach { if (it.isHeld) it.release() }
        wifiLocks.clear()
    }

    override fun onDestroy() {
        releaseLocks()
        if (Shared.service === this) Shared.service = null
        super.onDestroy()
    }

    /** State shared with [AndroidMidiKeepAlive] in the same process (main thread). */
    internal object Shared {
        var service: MidiKeepAliveService? = null
        var ports: List<String> = emptyList()
        var background: Boolean = false
        var onStopRequested: (() -> Unit)? = null
    }

    companion object {
        private const val TAG = "MidiKeepAliveService"
        private const val NOTIFICATION_ID = 23232
        private const val WAKE_LOCK_TIMEOUT_MS = 12L * 60 * 60 * 1000
        private const val CHANNEL_ID = "midi_keepalive"
        const val ACTION_STOP = "br.com.moonaudio.moonlightcontrol.MIDI_STOP"

        fun channel(context: Context): String {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (manager != null && manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        context.getString(R.string.midi_keepalive_channel),
                        NotificationManager.IMPORTANCE_LOW,
                    ).apply { setShowBadge(false) },
                )
            }
            return CHANNEL_ID
        }

        fun canNotify(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }
}

/**
 * [MidiKeepAlive] on Android: starts/updates/stops [MidiKeepAliveService]. [onStopRequested] runs when
 * the user taps "Stop" in the notification. [askNotificationPermission] is called once, the first time
 * the keep-alive starts on Android 13+ without the permission (the service runs anyway; without the
 * permission its notification is just not shown in the shade).
 */
class AndroidMidiKeepAlive(
    context: Context,
    private val onStopRequested: () -> Unit,
    private val askNotificationPermission: () -> Unit = {},
) : MidiKeepAlive {
    private val context = context.applicationContext
    private val prefs = this.context.getSharedPreferences("midi_keepalive", Context.MODE_PRIVATE)

    override fun start(): Boolean {
        if (!MidiKeepAliveService.canNotify(context) && !prefs.getBoolean(KEY_ASKED, false)) {
            prefs.edit { putBoolean(KEY_ASKED, true) }
            askNotificationPermission()
        }
        MidiKeepAliveService.Shared.onStopRequested = onStopRequested
        return try {
            ContextCompat.startForegroundService(context, Intent(context, MidiKeepAliveService::class.java))
            true
        } catch (e: Exception) { // ForegroundServiceStartNotAllowedException and friends
            Log.w("AndroidMidiKeepAlive", "foreground service refused", e)
            MidiKeepAliveService.Shared.onStopRequested = null
            false
        }
    }

    override fun update(ports: List<String>) {
        MidiKeepAliveService.Shared.ports = ports
        MidiKeepAliveService.Shared.service?.refresh()
    }

    override fun background(on: Boolean) {
        MidiKeepAliveService.Shared.background = on
        MidiKeepAliveService.Shared.service?.refresh()
    }

    override fun stop() {
        MidiKeepAliveService.Shared.onStopRequested = null
        MidiKeepAliveService.Shared.ports = emptyList()
        MidiKeepAliveService.Shared.background = false
        context.stopService(Intent(context, MidiKeepAliveService::class.java))
    }

    private companion object {
        const val KEY_ASKED = "notificationPermissionAsked"
    }
}
