package com.example.tracker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.domain.tracker.ActivityTrackerEngine
import com.example.domain.tracker.TrackerDurationFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class ActivityTrackingService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var tickerJob: Job? = null
    private var receiverRegistered = false
    private var lastNotificationSummary: String? = null

    private val deviceStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val controller = DuospectTrackerHolder.get(applicationContext)
            when (action) {
                Intent.ACTION_SCREEN_OFF,
                Intent.ACTION_SCREEN_ON,
                Intent.ACTION_USER_PRESENT -> {
                    serviceScope.launch {
                        controller.sampleNow()
                        updateNotificationIfChanged()
                    }
                }

                Intent.ACTION_SHUTDOWN -> {
                    controller.sampleNow()
                    controller.flushPendingWrites()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
        registerDeviceStateReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_FINISH_FROM_NOTIFICATION) {
            DuospectTrackerHolder.get(applicationContext).finishSession()
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }

        val controller = DuospectTrackerHolder.get(applicationContext)
        if (!controller.snapshot.value.isTracking) {
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification(summary = notificationTextFor(controller))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        startTickerIfNeeded()
        return START_STICKY
    }

    override fun onDestroy() {
        tickerJob?.cancel()
        tickerJob = null
        unregisterDeviceStateReceiver()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startTickerIfNeeded() {
        if (tickerJob?.isActive == true) return
        val controller = DuospectTrackerHolder.get(applicationContext)
        tickerJob = serviceScope.launch {
            while (isActive) {
                controller.sampleNow()
                if (!controller.snapshot.value.isTracking) {
                    stopForegroundCompat()
                    stopSelf()
                    break
                }
                updateNotificationIfChanged()
                delay(ActivityTrackerEngine.SAMPLE_INTERVAL_MS)
            }
        }
    }

    private fun updateNotificationIfChanged() {
        val controller = DuospectTrackerHolder.get(applicationContext)
        val summary = notificationTextFor(controller)
        if (summary != lastNotificationSummary) {
            lastNotificationSummary = summary
            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(NOTIFICATION_ID, buildNotification(summary))
        }
    }

    private fun notificationTextFor(controller: ActivityTrackerController): String {
        val snap = controller.snapshot.value
        val app = snap.currentApp
        return when {
            !snap.isTracking -> getString(R.string.tracker_notification_idle)
            snap.isPaused || app == null -> getString(R.string.tracker_paused)
            else -> "${app.appName} · ${TrackerDurationFormatter.formatDuration(snap.currentAppTotalDurationMs)}"
        }
    }

    private fun buildNotification(summary: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_TRACKER_SHEET, true)
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val finishIntent = Intent(this, ActivityTrackingService::class.java).apply {
            action = ACTION_FINISH_FROM_NOTIFICATION
        }
        val finishPendingIntent = PendingIntent.getService(
            this,
            1,
            finishIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.tracker_notification_title))
            .setContentText(summary)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openPendingIntent)
            .addAction(0, getString(R.string.tracker_finish_session), finishPendingIntent)
            .build()
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.tracker_notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun registerDeviceStateReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SHUTDOWN)
        }
        ContextCompat.registerReceiver(
            this,
            deviceStateReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        receiverRegistered = true
    }

    private fun unregisterDeviceStateReceiver() {
        if (!receiverRegistered) return
        try {
            unregisterReceiver(deviceStateReceiver)
        } catch (_: IllegalArgumentException) {
        }
        receiverRegistered = false
    }

    private fun stopForegroundCompat() {
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    companion object {
        const val CHANNEL_ID = "duospect_activity_tracking"
        const val NOTIFICATION_ID = 4207
        const val ACTION_FINISH_FROM_NOTIFICATION = "com.example.tracker.ACTION_FINISH_FROM_NOTIFICATION"
        const val EXTRA_OPEN_TRACKER_SHEET = "open_tracker_sheet"
    }
}
