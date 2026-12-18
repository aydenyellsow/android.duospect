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
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.tracker.AndroidActivitySignalSource
import com.example.domain.CurrentProspectStatus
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
import kotlinx.coroutines.withContext

class ActivityTrackingService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var tickerJob: Job? = null
    private var stateObserverJob: Job? = null
    private var snoozeWakeJob: Job? = null
    private var receiverRegistered = false
    private var lastNotificationKey: String? = null
    private var floatingOverlay: FloatingIslandOverlay? = null

    private val deviceStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val controller = DuospectTrackerHolder.get(applicationContext)
            when (action) {
                Intent.ACTION_SCREEN_OFF,
                Intent.ACTION_SCREEN_ON,
                Intent.ACTION_USER_PRESENT -> {
                    serviceScope.launch {
                        if (controller.snapshot.value.isTracking) {
                            controller.sampleNow()
                        } else {
                            controller.refreshLiveDisplayTick()
                        }
                        syncOverlayOnMain(controller)
                        updateNotificationIfChanged(controller)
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
        val container = DuospectAppContainer.get(applicationContext)
        val controller = container.trackerController
        val saveCoordinator = container.saveCoordinator
        floatingOverlay = FloatingIslandOverlay(
            context = this,
            onOpenTimelineDate = { selectedDate ->
                val openIntent = Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(EXTRA_OPEN_DATE, selectedDate.toString())
                }
                startActivity(openIntent)
            },
            onOpenTimelineEntry = { entryId, startMs ->
                val openIntent = Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(EXTRA_OPEN_ENTRY_ID, entryId)
                    putExtra(EXTRA_OPEN_ENTRY_START_MS, startMs)
                }
                startActivity(openIntent)
            },
            onOpenTimelineToday = { _ ->
                val openIntent = Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(EXTRA_OPEN_TODAY, true)
                }
                startActivity(openIntent)
            },
            onStartTracking = { controller.startTracking() },
            onFinishSession = {
                controller.finishSession()
                saveCoordinator.ensureDestinationsLoaded(forceRefresh = false)
            },
            onTrackerDrawerOpened = { saveCoordinator.ensureDestinationsLoaded(forceRefresh = false) },
            onSelectPendingRun = { runId -> saveCoordinator.selectPendingRun(runId) },
            onSelectSaveSpace = { spaceId -> saveCoordinator.selectSpace(spaceId) },
            onSelectSaveAction = { actionId -> saveCoordinator.selectAction(actionId) },
            onSaveAsRetrospect = { runId -> saveCoordinator.savePendingRun(runId) },
            onRetryLoadSaveDestinations = { saveCoordinator.ensureDestinationsLoaded(forceRefresh = true) },
            onRetryLoadSaveActions = { spaceId -> saveCoordinator.retryLoadActions(spaceId) },
            onOpenDuospectApp = {
                val openIntent = Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                startActivity(openIntent)
            },
            onOpenUsageAccessSettings = {
                try {
                    startActivity(AndroidActivitySignalSource.createUsageAccessSettingsIntent(this))
                } catch (_: Exception) {
                }
            },
            onSnooze = {
                controller.snoozeIsland()
            }
        )
        startObservingStates(controller, saveCoordinator)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        var shouldOpenReviewOnOverlay = false
        val container = DuospectAppContainer.get(applicationContext)
        val controller = container.trackerController
        val saveCoordinator = container.saveCoordinator

        when (intent?.action) {
            ACTION_TURN_OFF_ISLAND -> {
                controller.turnOffIsland()
                floatingOverlay?.destroy()
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_FINISH_FROM_NOTIFICATION -> {
                controller.finishSession()
                saveCoordinator.ensureDestinationsLoaded(forceRefresh = false)
                shouldOpenReviewOnOverlay = controller.islandState.value.shouldShowOverlayWindow
                if (!controller.islandState.value.shouldRunService) {
                    floatingOverlay?.destroy()
                    stopForegroundCompat()
                    stopSelf()
                    return START_NOT_STICKY
                }
            }
        }

        val notification = buildNotification(controller)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        if (!controller.islandState.value.shouldRunService) {
            floatingOverlay?.destroy()
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }

        serviceScope.launch {
            syncOverlayOnMain(controller)
            if (shouldOpenReviewOnOverlay) {
                withContext(Dispatchers.Main.immediate) {
                    floatingOverlay?.openTrackerDrawer()
                }
            }
        }
        startTickerIfNeeded()
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        floatingOverlay?.onConfigurationChanged()
    }

    override fun onDestroy() {
        tickerJob?.cancel()
        tickerJob = null
        snoozeWakeJob?.cancel()
        snoozeWakeJob = null
        stateObserverJob?.cancel()
        stateObserverJob = null
        floatingOverlay?.destroy()
        floatingOverlay = null
        unregisterDeviceStateReceiver()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startObservingStates(
        controller: ActivityTrackerController,
        saveCoordinator: ActivityRetrospectSaveCoordinator
    ) {
        if (stateObserverJob?.isActive == true) return
        stateObserverJob = serviceScope.launch {
            launch {
                controller.islandState.collect { iState ->
                    if (iState.isSnoozed) {
                        scheduleSnoozeWakeIfNeeded(controller)
                    } else {
                        snoozeWakeJob?.cancel()
                        snoozeWakeJob = null
                    }
                    syncOverlayOnMain(controller)
                    updateNotificationIfChanged(controller)
                }
            }
            launch {
                saveCoordinator.state.collect {
                    syncOverlayOnMain(controller)
                }
            }
        }
    }

    private fun scheduleSnoozeWakeIfNeeded(controller: ActivityTrackerController) {
        if (snoozeWakeJob?.isActive == true) return
        val delayMs = controller.remainingSnoozeDelayMs() ?: return
        snoozeWakeJob = serviceScope.launch {
            delay(delayMs)
            controller.refreshLiveDisplayTick()
            syncOverlayOnMain(controller)
            updateNotificationIfChanged(controller)
        }
    }

    private fun startTickerIfNeeded() {
        if (tickerJob?.isActive == true) return
        val controller = DuospectTrackerHolder.get(applicationContext)
        tickerJob = serviceScope.launch {
            while (isActive) {
                if (controller.snapshot.value.isTracking) {
                    controller.sampleNow()
                } else {
                    controller.refreshLiveDisplayTick()
                }
                if (!controller.islandState.value.shouldRunService) {
                    withContext(Dispatchers.Main.immediate) {
                        floatingOverlay?.destroy()
                    }
                    stopForegroundCompat()
                    stopSelf()
                    break
                }
                syncOverlayOnMain(controller)
                updateNotificationIfChanged(controller)
                delay(ActivityTrackerEngine.SAMPLE_INTERVAL_MS)
            }
        }
    }

    private suspend fun syncOverlayOnMain(controller: ActivityTrackerController) {
        val overlay = floatingOverlay ?: return
        val container = DuospectAppContainer.get(applicationContext)
        val iState = controller.islandState.value
        val tSnap = controller.snapshot.value
        val sState = container.saveCoordinator.state.value
        withContext(Dispatchers.Main.immediate) {
            overlay.sync(iState, tSnap, sState)
        }
    }

    private fun updateNotificationIfChanged(controller: ActivityTrackerController) {
        val snap = controller.snapshot.value
        val island = controller.islandState.value
        val summary = notificationTextFor(controller)
        val key = "${island.isIslandEnabled}|${snap.isTracking}|$summary"
        if (key != lastNotificationKey) {
            lastNotificationKey = key
            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(NOTIFICATION_ID, buildNotification(controller))
        }
    }

    private fun notificationTextFor(controller: ActivityTrackerController): String {
        val snap = controller.snapshot.value
        val island = controller.islandState.value
        val app = snap.currentApp
        return when {
            snap.isTracking && (snap.isPaused || app == null) -> getString(R.string.tracking_paused)
            snap.isTracking && app != null -> "${app.appName} · ${TrackerDurationFormatter.formatDuration(snap.currentAppTotalDurationMs)}"
            island.isIslandEnabled -> {
                when (val p = island.prospectStatus) {
                    is CurrentProspectStatus.Active -> p.summary.formattedLine
                    CurrentProspectStatus.Empty -> getString(R.string.tracker_notification_idle)
                    is CurrentProspectStatus.Unavailable -> getString(R.string.tracker_notification_idle)
                }
            }
            else -> getString(R.string.tracker_notification_idle)
        }
    }

    private fun buildNotification(controller: ActivityTrackerController): Notification {
        val summary = notificationTextFor(controller)
        val snap = controller.snapshot.value
        val island = controller.islandState.value

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (!island.isIslandEnabled && snap.isTracking) {
                putExtra(EXTRA_OPEN_TRACKER_SHEET, true)
            }
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.tracker_notification_title))
            .setContentText(summary)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openPendingIntent)

        if (snap.isTracking) {
            val finishIntent = Intent(this, ActivityTrackingService::class.java).apply {
                action = ACTION_FINISH_FROM_NOTIFICATION
            }
            val finishPendingIntent = PendingIntent.getService(
                this,
                1,
                finishIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, getString(R.string.tracker_finish_session), finishPendingIntent)
        }

        if (island.isIslandEnabled) {
            val turnOffIntent = Intent(this, ActivityTrackingService::class.java).apply {
                action = ACTION_TURN_OFF_ISLAND
            }
            val turnOffPendingIntent = PendingIntent.getService(
                this,
                2,
                turnOffIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, getString(R.string.island_turn_off), turnOffPendingIntent)
        }

        return builder.build()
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
        const val ACTION_TURN_OFF_ISLAND = "com.example.tracker.ACTION_TURN_OFF_ISLAND"
        const val EXTRA_OPEN_TRACKER_SHEET = "open_tracker_sheet"
        const val EXTRA_OPEN_DATE = "open_date_iso"
        const val EXTRA_OPEN_TODAY = "open_today"
        const val EXTRA_OPEN_ENTRY_ID = "open_entry_id"
        const val EXTRA_OPEN_ENTRY_START_MS = "open_entry_start_ms"
    }
}
