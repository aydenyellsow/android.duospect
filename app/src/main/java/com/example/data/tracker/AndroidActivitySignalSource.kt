package com.example.data.tracker

import android.Manifest
import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import com.example.domain.tracker.ActivityObservation
import com.example.domain.tracker.ActivityTrackerEngine
import com.example.domain.tracker.ForegroundApp
import java.util.concurrent.ConcurrentHashMap

data class RawUsageEvent(
    val packageName: String,
    val className: String,
    val eventType: Int,
    val timeStamp: Long
)

data class SignalBatch(
    val hasUsageAccess: Boolean,
    val observations: List<ActivityObservation>,
    val latestEventWallMs: Long?
)

interface ActivitySignalSource {
    fun hasUsageAccess(): Boolean
    fun observeCurrent(
        sinceWallMs: Long?,
        nowWallMs: Long,
        nowMonoMs: Long,
        lastKnownWallMs: Long?,
        lastKnownMonoMs: Long?,
        appInForeground: Boolean
    ): SignalBatch
    fun resetSessionCursor() {}
}

class NoOpActivitySignalSource(
    private val usageAccessGranted: Boolean = false
) : ActivitySignalSource {
    override fun hasUsageAccess(): Boolean = usageAccessGranted
    override fun observeCurrent(
        sinceWallMs: Long?,
        nowWallMs: Long,
        nowMonoMs: Long,
        lastKnownWallMs: Long?,
        lastKnownMonoMs: Long?,
        appInForeground: Boolean
    ): SignalBatch {
        return SignalBatch(
            hasUsageAccess = usageAccessGranted,
            observations = listOf(
                ActivityObservation(
                    wallMs = nowWallMs,
                    monoMs = nowMonoMs,
                    foregroundApp = null,
                    systemIdleMs = null
                )
            ),
            latestEventWallMs = null
        )
    }
}

/**
 * Pure deterministic reducer for Android [UsageEvents] that resolves ambiguous simultaneous
 * foreground events, preserves same-package activity switches, and handles screen/keyguard events.
 */
class UsageEventsReducer(
    private val appLabelResolver: (String) -> String
) {
    private val activeActivities = LinkedHashMap<Pair<String, String>, Long>()
    private var inferredInteractive: Boolean = true
    private var inferredUnlocked: Boolean = true

    fun reset() {
        activeActivities.clear()
        inferredInteractive = true
        inferredUnlocked = true
    }

    fun currentPackageName(): String? {
        if (!inferredInteractive || !inferredUnlocked) return null
        val winner = activeActivities.entries
            .asSequence()
            .filter { (key, _) -> !isIneligiblePackage(key.first) }
            .maxWithOrNull(
                compareBy<Map.Entry<Pair<String, String>, Long>> { it.value }
                    .thenByDescending { it.key.first }
                    .thenByDescending { it.key.second }
            )
        return winner?.key?.first
    }

    /**
     * Applies [events] deterministically and returns intermediate package/eligibility transitions
     * occurring strictly inside `(windowStartWallMs, nowWallMs)` so A -> B switches close/open
     * at the actual event timestamp rather than waiting for the next 1-second poll boundary.
     */
    fun processEvents(
        events: List<RawUsageEvent>,
        windowStartWallMs: Long?,
        nowWallMs: Long,
        nowMonoMs: Long,
        lastKnownWallMs: Long?,
        lastKnownMonoMs: Long?,
        liveInteractive: Boolean,
        liveUnlocked: Boolean,
        ownPackageIfInForeground: String?
    ): Pair<List<ActivityObservation>, Long?> {
        val sorted = events.sortedWith(EVENT_COMPARATOR)
        val observations = ArrayList<ActivityObservation>()
        var latestTs: Long? = null
        var prevEmittedPkg = currentPackageName()

        val canInterpolateMono = lastKnownWallMs != null &&
            lastKnownMonoMs != null &&
            nowWallMs >= lastKnownWallMs &&
            (nowWallMs - lastKnownWallMs) <= ActivityTrackerEngine.MAX_OBSERVATION_GAP_MS

        for (ev in sorted) {
            if (ev.timeStamp > nowWallMs) continue
            latestTs = maxOf(latestTs ?: ev.timeStamp, ev.timeStamp)

            applyEvent(ev)

            val isAfterWindowStart = windowStartWallMs != null && ev.timeStamp > windowStartWallMs
            val isStrictlyBeforeNow = ev.timeStamp < nowWallMs
            if (isAfterWindowStart && isStrictlyBeforeNow && canInterpolateMono) {
                val nextPkg = currentPackageName()
                if (nextPkg != prevEmittedPkg) {
                    val deltaFromLast = ev.timeStamp - lastKnownWallMs!!
                    if (deltaFromLast > 0L) {
                        val interpMono = lastKnownMonoMs!! + deltaFromLast
                        observations.add(
                            ActivityObservation(
                                wallMs = ev.timeStamp,
                                monoMs = interpMono,
                                foregroundApp = nextPkg?.let { ForegroundApp(it, appLabelResolver(it)) },
                                systemIdleMs = null
                            )
                        )
                        prevEmittedPkg = nextPkg
                    }
                }
            }
        }

        // Live PowerManager / KeyguardManager states are authoritative at `nowWallMs`.
        inferredInteractive = liveInteractive
        inferredUnlocked = liveUnlocked

        val finalPkg = if (!liveInteractive || !liveUnlocked) {
            activeActivities.clear()
            null
        } else {
            currentPackageName() ?: ownPackageIfInForeground?.takeIf { !isIneligiblePackage(it) }
        }

        observations.add(
            ActivityObservation(
                wallMs = nowWallMs,
                monoMs = nowMonoMs,
                foregroundApp = finalPkg?.let { ForegroundApp(it, appLabelResolver(it)) },
                systemIdleMs = null
            )
        )

        return observations to latestTs
    }

    private fun applyEvent(ev: RawUsageEvent) {
        val key = ev.packageName to ev.className
        when (ev.eventType) {
            UsageEvents.Event.ACTIVITY_RESUMED -> {
                inferredInteractive = true
                if (!isIneligiblePackage(ev.packageName)) {
                    activeActivities[key] = ev.timeStamp
                }
            }

            UsageEvents.Event.ACTIVITY_PAUSED,
            UsageEvents.Event.ACTIVITY_STOPPED -> {
                activeActivities.remove(key)
            }

            UsageEvents.Event.SCREEN_NON_INTERACTIVE,
            UsageEvents.Event.DEVICE_SHUTDOWN -> {
                inferredInteractive = false
                activeActivities.clear()
            }

            UsageEvents.Event.SCREEN_INTERACTIVE -> {
                inferredInteractive = true
            }

            UsageEvents.Event.KEYGUARD_SHOWN -> {
                inferredUnlocked = false
                activeActivities.clear()
            }

            UsageEvents.Event.KEYGUARD_HIDDEN -> {
                inferredUnlocked = true
            }
        }
    }

    private fun isIneligiblePackage(pkg: String): Boolean {
        return pkg.isBlank() || pkg == SYSTEM_UI_PACKAGE
    }

    companion object {
        private const val SYSTEM_UI_PACKAGE = "com.android.systemui"

        private fun eventPriority(type: Int): Int = when (type) {
            UsageEvents.Event.SCREEN_NON_INTERACTIVE,
            UsageEvents.Event.KEYGUARD_SHOWN,
            UsageEvents.Event.DEVICE_SHUTDOWN -> 0
            UsageEvents.Event.ACTIVITY_PAUSED,
            UsageEvents.Event.ACTIVITY_STOPPED -> 1
            UsageEvents.Event.SCREEN_INTERACTIVE,
            UsageEvents.Event.KEYGUARD_HIDDEN,
            UsageEvents.Event.DEVICE_STARTUP -> 2
            UsageEvents.Event.ACTIVITY_RESUMED -> 3
            else -> 4
        }

        val EVENT_COMPARATOR: Comparator<RawUsageEvent> = compareBy<RawUsageEvent>(
            { it.timeStamp },
            { eventPriority(it.eventType) },
            { it.packageName },
            { it.className }
        )
    }
}

class AndroidActivitySignalSource(
    context: Context
) : ActivitySignalSource {

    private val appContext = context.applicationContext
    private val labelCache = ConcurrentHashMap<String, String>()
    private val reducer = UsageEventsReducer(::resolveAppLabel)
    private var lastProcessedEventTs: Long? = null

    override fun resetSessionCursor() {
        reducer.reset()
        lastProcessedEventTs = null
    }

    override fun hasUsageAccess(): Boolean = hasUsageStatsPermission(appContext)

    override fun observeCurrent(
        sinceWallMs: Long?,
        nowWallMs: Long,
        nowMonoMs: Long,
        lastKnownWallMs: Long?,
        lastKnownMonoMs: Long?,
        appInForeground: Boolean
    ): SignalBatch {
        val granted = hasUsageAccess()
        if (!granted) {
            reducer.reset()
            return SignalBatch(
                hasUsageAccess = false,
                observations = listOf(
                    ActivityObservation(
                        wallMs = nowWallMs,
                        monoMs = nowMonoMs,
                        foregroundApp = null,
                        systemIdleMs = null
                    )
                ),
                latestEventWallMs = lastProcessedEventTs
            )
        }

        val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val keyguardManager = appContext.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val isInteractive = powerManager?.isInteractive ?: true
        val isUnlocked = !(keyguardManager?.isKeyguardLocked ?: false)

        val queryStartMs = when {
            sinceWallMs != null && lastProcessedEventTs != null -> {
                minOf(sinceWallMs, lastProcessedEventTs!!).coerceAtLeast(nowWallMs - INITIAL_LOOKBACK_MS)
            }
            sinceWallMs != null -> (sinceWallMs - 1_000L).coerceAtLeast(nowWallMs - INITIAL_LOOKBACK_MS)
            else -> nowWallMs - INITIAL_LOOKBACK_MS
        }

        val rawEvents = queryRawEvents(queryStartMs, nowWallMs)
        val filteredEvents = if (lastProcessedEventTs != null && sinceWallMs != null) {
            rawEvents.filter { it.timeStamp > lastProcessedEventTs!! }
        } else {
            rawEvents
        }

        val (observations, latestTs) = reducer.processEvents(
            events = filteredEvents,
            windowStartWallMs = sinceWallMs,
            nowWallMs = nowWallMs,
            nowMonoMs = nowMonoMs,
            lastKnownWallMs = lastKnownWallMs,
            lastKnownMonoMs = lastKnownMonoMs,
            liveInteractive = isInteractive,
            liveUnlocked = isUnlocked,
            ownPackageIfInForeground = if (appInForeground) appContext.packageName else null
        )

        if (latestTs != null) {
            lastProcessedEventTs = maxOf(lastProcessedEventTs ?: latestTs, latestTs)
        }

        return SignalBatch(
            hasUsageAccess = true,
            observations = observations,
            latestEventWallMs = lastProcessedEventTs
        )
    }

    private fun queryRawEvents(startMs: Long, endMs: Long): List<RawUsageEvent> {
        if (endMs <= startMs) return emptyList()
        val usm = appContext.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return emptyList()
        return try {
            val usageEvents = usm.queryEvents(startMs, endMs) ?: return emptyList()
            val out = ArrayList<RawUsageEvent>()
            val event = UsageEvents.Event()
            while (usageEvents.hasNextEvent()) {
                usageEvents.getNextEvent(event)
                val pkg = event.packageName ?: continue
                if (isRelevantEventType(event.eventType)) {
                    out.add(
                        RawUsageEvent(
                            packageName = pkg,
                            className = event.className ?: "",
                            eventType = event.eventType,
                            timeStamp = event.timeStamp
                        )
                    )
                }
            }
            out
        } catch (_: SecurityException) {
            emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun isRelevantEventType(type: Int): Boolean {
        return type == UsageEvents.Event.ACTIVITY_RESUMED ||
            type == UsageEvents.Event.ACTIVITY_PAUSED ||
            type == UsageEvents.Event.ACTIVITY_STOPPED ||
            type == UsageEvents.Event.SCREEN_NON_INTERACTIVE ||
            type == UsageEvents.Event.SCREEN_INTERACTIVE ||
            type == UsageEvents.Event.KEYGUARD_SHOWN ||
            type == UsageEvents.Event.KEYGUARD_HIDDEN ||
            type == UsageEvents.Event.DEVICE_SHUTDOWN ||
            type == UsageEvents.Event.DEVICE_STARTUP
    }

    fun resolveAppLabel(packageName: String): String {
        labelCache[packageName]?.let { return it }
        val resolved = try {
            val pm = appContext.packageManager
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            pm.getApplicationLabel(appInfo)?.toString()?.trim()?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        } ?: packageName
        if (resolved != packageName) {
            labelCache[packageName] = resolved
        }
        return resolved
    }

    companion object {
        private const val INITIAL_LOOKBACK_MS = 2L * 60L * 60L * 1000L

        fun hasUsageStatsPermission(context: Context): Boolean {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
                ?: return false
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            }
            if (mode == AppOpsManager.MODE_ALLOWED) return true
            if (mode != AppOpsManager.MODE_DEFAULT) return false
            return context.checkCallingOrSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) ==
                PackageManager.PERMISSION_GRANTED
        }

        fun createUsageAccessSettingsIntent(context: Context): Intent {
            val packageScoped = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return if (packageScoped.resolveActivity(context.packageManager) != null) {
                packageScoped
            } else {
                Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
        }

        fun createOverlaySettingsIntent(context: Context): Intent {
            val packageScoped = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.fromParts("package", context.packageName, null)
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (packageScoped.resolveActivity(context.packageManager) != null) {
                return packageScoped
            }
            val generic = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (generic.resolveActivity(context.packageManager) != null) {
                return generic
            }
            return Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null)
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }
}

interface IslandSystemAccessChecker {
    fun canDrawOverlays(): Boolean
    fun isScreenInteractiveAndUnlocked(): Boolean
}

class AndroidIslandSystemAccessChecker(
    context: Context
) : IslandSystemAccessChecker {
    private val appContext = context.applicationContext

    override fun canDrawOverlays(): Boolean {
        return Settings.canDrawOverlays(appContext)
    }

    override fun isScreenInteractiveAndUnlocked(): Boolean {
        val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val keyguardManager = appContext.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val isInteractive = powerManager?.isInteractive ?: true
        val isLocked = keyguardManager?.isKeyguardLocked ?: false
        return isInteractive && !isLocked
    }
}

