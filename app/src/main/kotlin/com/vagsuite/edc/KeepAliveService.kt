package com.vagsuite.edc

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/**
 * Foreground service that only keeps the process (and a partial wake lock) alive while a K-line session is running:
 * live logging or an ECU read/write. The work itself runs on the app's own worker threads.
 */
class KeepAliveService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val text = intent?.getStringExtra(EXTRA_TEXT) ?: "Trwa sesja K-line"
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Sesja K-line", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        val notification = builder
            .setContentTitle("VAG Anything Tool")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
        // On Android 14+ a connectedDevice foreground service is refused unless the app has called
        // UsbManager.requestPermission() (UsbConnector.open always does) or holds one of the alternative
        // permissions. A refusal throws here, on the main thread, inside a Service: unhandled it takes the whole
        // process down, which during a flash write would leave the ECU half-written. So it is caught, recorded for
        // the caller to check, and the service stops itself instead of killing the app.
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            startError = null
            isRunning = true
        } catch (e: Throwable) {
            startError = e.message ?: e.toString()
            isRunning = false
            stopSelf()
            return START_NOT_STICKY
        }
        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vagedc:ksession").apply {
                setReferenceCounted(false)
                acquire(6 * 60 * 60 * 1000L)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        try { wakeLock?.let { if (it.isHeld) it.release() } } catch (_: Exception) { }
        wakeLock = null
        isRunning = false
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "ksession"
        private const val NOTIFICATION_ID = 42
        private const val EXTRA_TEXT = "text"

        /** True once the service is in the foreground with its wake lock held. */
        @Volatile
        var isRunning: Boolean = false
            private set

        /** Why the last [start] did not reach the foreground, or null when it did. */
        @Volatile
        var startError: String? = null
            private set

        /**
         * Starts the service. The system delivers onStartCommand asynchronously, so a caller that must not begin
         * before the process is protected should use [startAndAwait] instead.
         */
        fun start(context: Context, text: String) {
            startError = null
            val i = Intent(context, KeepAliveService::class.java).putExtra(EXTRA_TEXT, text)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i) else context.startService(i)
            } catch (e: Throwable) {
                startError = e.message ?: e.toString()
            }
        }

        /**
         * Starts the service and waits (up to [timeoutMs]) for it to actually reach the foreground.
         * Returns null on success, else the reason — the caller must treat that as "do not touch the ECU",
         * because without the service Android may kill the process in the middle of a write.
         * Blocking: call it off the main thread.
         */
        fun startAndAwait(context: Context, text: String, timeoutMs: Long = 4000): String? {
            // Symulacja nie ma kabla, więc usługa „connectedDevice" nie ma czego chronić, a Android 14 i tak by jej odmówił.
            if (vagsuite.kline.Simulation.enabled) return null
            if (isRunning) return null
            start(context, text)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                startError?.let { return it }
                if (isRunning) return null
                try { Thread.sleep(50) } catch (_: InterruptedException) { return "przerwano" }
            }
            return startError ?: "usługa pierwszoplanowa nie wystartowała w ciągu ${timeoutMs} ms"
        }

        fun stop(context: Context) {
            isRunning = false
            context.stopService(Intent(context, KeepAliveService::class.java))
        }
    }
}
