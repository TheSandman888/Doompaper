package com.vagosolutions.doomwallpaper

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
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Lightweight Foreground Service (specialUse) that prevents Android 12–15's Cached App Freezer
 * from freezing the process ~5 seconds after leaving the app when a live home-screen widget
 * is placed without the live wallpaper active.
 *
 * Automatically stops itself when:
 * - No Doompaper widgets are on the home screen,
 * - The user pauses the live widget, or
 * - DoomWallpaperService is active (the live wallpaper already keeps the process unfrozen).
 */
class DoomWidgetLiveService : Service() {

    companion object {
        private const val TAG = "DoomWidgetLiveSvc"
        private const val CHANNEL_ID = "doom_widget_live_channel"
        private const val NOTIFICATION_ID = 4109

        @Volatile
        var isRunning: Boolean = false
            private set

        fun sync(context: Context) {
            val appCtx = context.applicationContext
            val shouldRun = DoomLiveWidgetController.hasActiveWidgets(appCtx) &&
                DoomLiveWidgetController.isLiveEnabled(appCtx) &&
                !DoomWallpaperService.isWallpaperEngineActive

            if (shouldRun) {
                if (!isRunning) {
                    val intent = Intent(appCtx, DoomWidgetLiveService::class.java)
                    try {
                        ContextCompat.startForegroundService(appCtx, intent)
                    } catch (t: Throwable) {
                        // On Android 12+, background starts may be restricted until the app or widget is tapped
                        Log.d(TAG, "Deferred widget keep-alive start until next interaction: ${t.message}")
                    }
                }
            } else {
                if (isRunning) {
                    runCatching {
                        appCtx.stopService(Intent(appCtx, DoomWidgetLiveService::class.java))
                    }
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Always promote to foreground immediately to avoid ForegroundServiceDidNotStartInTimeException
        val notification = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to enter foreground for widget keep-alive: ${t.message}")
            isRunning = false
            stopSelf()
            return START_NOT_STICKY
        }

        val shouldContinue = DoomLiveWidgetController.hasActiveWidgets(this) &&
            DoomLiveWidgetController.isLiveEnabled(this) &&
            !DoomWallpaperService.isWallpaperEngineActive

        if (!shouldContinue) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isRunning = false
            stopSelf()
            return START_NOT_STICKY
        }

        DoomLiveWidgetController.ensureRunning(this, renderImmediately = false)
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.widget_service_channel_name),
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                description = getString(R.string.widget_service_channel_desc)
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
            mgr.createNotificationChannel(channel)
        }

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPi = PendingIntent.getActivity(
            this,
            2001,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseIntent = Intent(this, DoomLiveWidgetProvider::class.java).apply {
            action = DoomLiveWidgetProvider.ACTION_TOGGLE_LIVE
        }
        val pausePi = PendingIntent.getBroadcast(
            this,
            2002,
            pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_widget_play)
            .setContentTitle(getString(R.string.widget_service_notif_title))
            .setContentText(getString(R.string.widget_service_notif_body))
            .setContentIntent(openPi)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(
                R.drawable.ic_widget_pause,
                getString(R.string.widget_service_action_pause),
                pausePi
            )
            .build()
    }
}
