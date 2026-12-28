package com.ppsuite.app

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log

/**
 * Stops Android freezing or killing the Linux processes while the user is in another app,
 * for example in the browser signing in. Runs only while something holds it.
 */
class KeepAliveService : Service() {
    private var wake: PowerManager.WakeLock? = null
    private val main = Handler(Looper.getMainLooper())
    private val renew = Runnable { stayAwake() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val text = synchronized(holds) { holds.values.lastOrNull() }
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Running sessions", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val note = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_note).setContentTitle("PP Suite is running")
            .setContentText(text ?: "Finishing").setContentIntent(open).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(1, note)
        // From here on Android has what it was promised, so the service may stop.
        val finished = synchronized(holds) { if (starting > 0) starting--; starting == 0 && holds.isEmpty() }
        if (finished) stopSelf() else stayAwake()
        return START_NOT_STICKY
    }

    /** Keeps the processor on while something works. An open terminal nobody is using doesn't count: it would empty the battery. */
    private fun stayAwake() {
        main.removeCallbacks(renew)
        if (synchronized(holds) { holds.keys.none(::working) }) { wake?.takeIf { it.isHeld }?.release(); return }
        val lock = wake ?: getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ppsuite:session").apply { setReferenceCounted(false) }.also { wake = it }
        // Always with a limit, renewed well before it ends, so it can't outlive a crash of this app by much.
        lock.acquire(WAKE_LIMIT_MS)
        main.postDelayed(renew, WAKE_LIMIT_MS / 2)
    }

    override fun onDestroy() { main.removeCallbacks(renew); wake?.takeIf { it.isHeld }?.release(); wake = null }

    companion object {
        private const val CHANNEL = "running"
        private const val WAKE_LIMIT_MS = 20 * 60 * 1000L
        private val holds = LinkedHashMap<String, String>()
        /** Starts Android hasn't carried out yet. Stopping the service in between would make Android close the whole app. */
        private var starting = 0

        private fun working(key: String) = !key.startsWith("terminal:") || key.startsWith("terminal:run:") || key.startsWith("terminal:swarm:")

        fun hold(c: Context, key: String, text: String) { synchronized(holds) { holds[key] = text }; refresh(c) }

        fun release(c: Context, key: String) {
            val stop = synchronized(holds) { holds.remove(key) ?: return; if (holds.isEmpty()) starting == 0 else null }
            when (stop) {
                true -> c.stopService(Intent(c, KeepAliveService::class.java))
                // A start is still on its way. The service sees that nothing is left and stops itself.
                false -> {}
                null -> refresh(c)
            }
        }

        private fun refresh(c: Context) {
            synchronized(holds) { starting++ }
            // Android refuses this from the background. The work still runs, only with less protection.
            runCatching { c.startForegroundService(Intent(c, KeepAliveService::class.java)) }
                .onFailure { synchronized(holds) { if (starting > 0) starting-- }; Log.w("PPSuite", "Could not start the keep-alive service", it) }
        }
    }
}
