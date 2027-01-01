package com.annotvia.app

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
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/**
 * Runs while a call screen is open: a "Call in progress" notification keeps the app, the call and the microphone running when
 * the screen turns off or the phone is locked, a CPU wake lock stops the phone pausing the recording, and the proximity sensor
 * turns the screen off at the ear (like a normal phone call) so the cheek can't press buttons.
 */
class CallService : Service() {
    private var cpu: PowerManager.WakeLock? = null
    private var ear: PowerManager.WakeLock? = null

    companion object {
        private const val CHANNEL = "call"
        private const val MAX_MS = 3L * 60 * 60 * 1000   // safety: never longer than 3 hours

        // the call notification is showing (set and read on the main thread)
        @Volatile var running = false
            private set

        fun start(ctx: Context, code: String, atEar: Boolean) {
            // Android only lets a microphone service start once the microphone permission is granted
            if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
            try {
                val i = Intent(ctx, CallService::class.java).putExtra("code", code).putExtra("ear", atEar)
                // v1.4 earphones in or out during a call only pass the change on. Android does not let an app start a microphone
                // service while the phone is locked, so the one already running is never started again.
                if (running) ctx.startService(i) else ctx.startForegroundService(i)
            } catch (_: Exception) { }
        }

        fun stop(ctx: Context) {
            try { ctx.stopService(Intent(ctx, CallService::class.java)) } catch (_: Exception) { }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val code = intent?.getStringExtra("code").orEmpty()
        val atEar = intent?.getBooleanExtra("ear", false) ?: false
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Calls", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CHANNEL)
            .setContentTitle("Call in progress")
            .setContentText(if (code.isEmpty()) "Annotvia: keep this call open" else "Annotvia · $code")
            .setSmallIcon(R.drawable.ic_stat_call)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
        if (running) nm.notify(1, n)
        else try {
            if (Build.VERSION.SDK_INT >= 30) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            else startForeground(1, n)
            running = true
        } catch (_: Exception) { stopSelf(); return START_NOT_STICKY }

        val pm = getSystemService(PowerManager::class.java)
        if (cpu == null) cpu = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "annotvia:call").apply { acquire(MAX_MS) }
        if (atEar && ear == null && pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK))
            ear = pm.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "annotvia:ear").apply { acquire(MAX_MS) }
        // earphones were connected during the call: the sensor must not turn the screen off any more
        if (!atEar) { try { if (ear?.isHeld == true) ear?.release() } catch (_: Exception) { }; ear = null }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        try { if (cpu?.isHeld == true) cpu?.release() } catch (_: Exception) { }
        try { if (ear?.isHeld == true) ear?.release() } catch (_: Exception) { }
        cpu = null; ear = null; running = false
        super.onDestroy()
    }
}
