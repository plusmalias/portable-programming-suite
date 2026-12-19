package com.ppsuite.app

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log

/**
 * Stops Android freezing or killing the Linux processes while the user is in another app,
 * for example in the browser signing in. Runs only while something holds it.
 */
class KeepAliveService : Service() {
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val text = synchronized(holds) { holds.values.lastOrNull() }
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Running sessions", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val note = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_note).setContentTitle("PP Suite is running")
            .setContentText(text ?: "Finishing").setContentIntent(open).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(1, note)
        if (text == null) { stopSelf(); return START_NOT_STICKY }
        if (wake == null) wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ppsuite:session").apply { setReferenceCounted(false); acquire(WAKE_LIMIT_MS) }
        return START_NOT_STICKY
    }

    override fun onDestroy() { wake?.release(); wake = null }

    companion object {
        private const val CHANNEL = "running"
        private const val WAKE_LIMIT_MS = 60 * 60 * 1000L
        private val holds = LinkedHashMap<String, String>()

        fun hold(c: Context, key: String, text: String) { synchronized(holds) { holds[key] = text }; refresh(c) }

        fun release(c: Context, key: String) {
            val empty = synchronized(holds) { holds.remove(key); holds.isEmpty() }
            if (empty) c.stopService(Intent(c, KeepAliveService::class.java)) else refresh(c)
        }

        private fun refresh(c: Context) {
            // Android refuses this from the background. The work still runs, only with less protection.
            runCatching { c.startForegroundService(Intent(c, KeepAliveService::class.java)) }
                .onFailure { Log.w("PPSuite", "Could not start the keep-alive service", it) }
        }
    }
}
