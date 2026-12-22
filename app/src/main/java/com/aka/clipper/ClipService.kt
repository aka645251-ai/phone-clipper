package com.aka.clipper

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

/** Shows a notification while clips are being made, so Android does not stop the work in the background. */
class ClipService : Service() {

    companion object {
        private const val CHANNEL = "clipper_work"
        private const val NOTIF_ID = 77

        @Volatile
        var instance: ClipService? = null

        fun start(ctx: Context) {
            try {
                val i = Intent(ctx, ClipService::class.java)
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            } catch (e: Exception) {
                // the app still works without it
            }
        }

        fun stop(ctx: Context) {
            try {
                ctx.stopService(Intent(ctx, ClipService::class.java))
            } catch (e: Exception) {
            }
        }

        fun update(text: String) {
            instance?.show(text)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL, "Clip making", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
        val n = build("Working on your clips...")
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    private fun build(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        return b.setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Aakash Phone Clipper")
            .setContentText(text.take(120))
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }

    fun show(text: String) {
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, build(text))
        } catch (e: Exception) {
        }
    }
}
