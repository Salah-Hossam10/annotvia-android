package com.annotvia.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * v1.5 Alerts: the portal sends a short sentence, the session code and the page to open; the app shows it, also when it is closed.
 * The app always draws the notification itself (the portal sends data only), so an alert that arrives during a call makes no
 * sound and never ends up in the recording.
 */
class AlertService : FirebaseMessagingService() {

    companion object {
        const val PAGE = "page"
        private const val LOUD = "alerts"
        private const val QUIET = "alerts_quiet"

        fun channels(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(LOUD, ctx.getString(R.string.alerts_channel), NotificationManager.IMPORTANCE_HIGH))
            nm.createNotificationChannel(NotificationChannel(QUIET, ctx.getString(R.string.alerts_quiet), NotificationManager.IMPORTANCE_LOW))
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val d = message.data
        val title = d["t"].orEmpty().take(120)
        if (title.isEmpty()) return
        channels(this)
        val key = d["k"].orEmpty().ifEmpty { "annotvia" }
        val open = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(PAGE, d["p"].orEmpty())
        // one tap target for each alert: without its own number every alert would open the last one's page
        val tap = PendingIntent.getActivity(this, key.hashCode(), open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, if (CallService.running) QUIET else LOUD)
            .setContentTitle(title)
            .setContentText(d["b"].orEmpty().take(200))
            .setSmallIcon(R.drawable.ic_stat_alert)
            .setColor(0xFF0F6E56.toInt())
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setShowWhen(true)
            .build()
        try { getSystemService(NotificationManager::class.java).notify(key, 2, n) } catch (_: Exception) { }
    }

    // Google gave this phone a new address: the portal asks for it again each time it opens, so nothing is needed here
    override fun onNewToken(token: String) { }
}
