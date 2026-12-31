package com.shengji.asr.service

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
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.shengji.asr.R
import com.shengji.asr.app
import com.shengji.asr.data.Source
import com.shengji.asr.ui.MainActivity

object Notifications {
    private const val CHANNEL = "work"

    fun build(ctx: Context, title: String, text: String, stop: Intent): Notification {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "转写任务", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stopPi = PendingIntent.getService(ctx, 1, stop, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title).setContentText(text)
            .setOngoing(true).setContentIntent(open)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "停止", stopPi)
            .build()
    }
}

/** Keeps recording and file transcription alive while the app is in the background. */
class WorkService : Service() {
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            app.work.stop()
            if (!app.work.state.value.busy) stopSelf()
            return START_NOT_STICKY
        }
        val mic = intent?.getBooleanExtra(MIC, true) ?: true
        val n = Notifications.build(
            this, if (mic) "正在录音转写" else "正在转写文件", app.work.state.value.title,
            Intent(this, WorkService::class.java).setAction(STOP),
        )
        val type = when {
            mic && Build.VERSION.SDK_INT >= 30 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            !mic && Build.VERSION.SDK_INT >= 29 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            else -> 0
        }
        try {
            ServiceCompat.startForeground(this, 1, n, type)
        } catch (e: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (wake == null) {
            wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "shengji:work")
                .apply { acquire(6 * 60 * 60 * 1000L) }
        }
        instance = this
        if (!app.work.state.value.busy) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        wake?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    companion object {
        private const val STOP = "com.shengji.asr.STOP_WORK"
        private const val MIC = "mic"

        fun start(ctx: Context, source: Source) {
            runCatching {
                ContextCompat.startForegroundService(ctx, Intent(ctx, WorkService::class.java).putExtra(MIC, source == Source.MIC))
            }
        }

        @Volatile private var instance: WorkService? = null

        /** If the service has not started yet it stops itself in onStartCommand. */
        fun stop() {
            instance?.stopSelf()
        }
    }
}
