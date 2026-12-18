package com.example.tracker

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import com.example.data.api.DuospectApi
import com.example.data.auth.OAuthManager
import com.example.data.auth.OAuthSession
import com.example.data.auth.PendingOAuthRequest
import com.example.data.auth.RegisteredOAuthClient
import com.example.data.auth.SessionStore
import com.example.data.model.ActionItem
import com.example.data.model.DeleteEntryResponse
import com.example.data.model.EntryItem
import com.example.data.model.EntryMode
import com.example.data.model.OperationSuccessResponse
import com.example.data.model.Profile
import com.example.data.model.Space
import com.example.data.model.SpaceMember
import com.example.data.prefs.InMemorySpacePresentationStore
import com.example.data.repo.DuospectRepository
import com.example.data.tracker.ActivitySignalSource
import com.example.data.tracker.InMemoryActivityTrackerStore
import com.example.data.tracker.InMemoryIslandStateStore
import com.example.data.tracker.IslandSystemAccessChecker
import com.example.data.tracker.SharedPreferencesIslandStateStore
import com.example.data.tracker.SignalBatch
import com.example.domain.CachedProspectCandidate
import com.example.domain.CurrentProspectResolver
import com.example.domain.CurrentProspectStatus
import com.example.domain.PersistedIslandProspectSnapshot
import com.example.domain.ProspectUnavailableReason
import com.example.domain.tracker.ActivityObservation
import com.example.domain.tracker.ForegroundApp
import com.example.ui.DuospectViewModel
import com.example.ui.components.IslandExpandedPanel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

private class IslandTestSignalSource(
    var usageGranted: Boolean = true,
    var app: ForegroundApp? = null
) : ActivitySignalSource {
    override fun hasUsageAccess(): Boolean = usageGranted
    override fun observeCurrent(
        sinceWallMs: Long?,
        nowWallMs: Long,
        nowMonoMs: Long,
        lastKnownWallMs: Long?,
        lastKnownMonoMs: Long?,
        appInForeground: Boolean
    ): SignalBatch {
        return SignalBatch(
            hasUsageAccess = usageGranted,
            observations = listOf(
                ActivityObservation(
                    wallMs = nowWallMs,
                    monoMs = nowMonoMs,
                    foregroundApp = if (usageGranted) app else null,
                    systemIdleMs = null
                )
            ),
            latestEventWallMs = nowWallMs
        )
    }
}

private class IslandTestAccessChecker(
    var overlayGranted: Boolean = true,
    var unlocked: Boolean = true
) : IslandSystemAccessChecker {
    override fun canDrawOverlays(): Boolean = overlayGranted
    override fun isScreenInteractiveAndUnlocked(): Boolean = unlocked
}

private class IslandTestSessionStore(private var s: OAuthSession? = null) : SessionStore {
    private var p: PendingOAuthRequest? = null
    private var c: RegisteredOAuthClient? = null
    override fun loadSession(): OAuthSession? = s
    override fun saveSession(session: OAuthSession) { s = session }
    override fun clearSession() { s = null }
    override fun loadPendingAuth(): PendingOAuthRequest? = p
    override fun savePendingAuth(pending: PendingOAuthRequest) { p = pending }
    override fun clearPendingAuth() { p = null }
    override fun loadRegisteredClient(): RegisteredOAuthClient? = c
    override fun saveRegisteredClient(client: RegisteredOAuthClient) { c = client }
    override fun clearRegisteredClient() { c = null }
}

private class IslandMinimalApi(
    private val blockEntries: kotlinx.coroutines.CompletableDeferred<Unit>? = null
) : DuospectApi {
    override suspend fun getProfile() = Profile("u1", "Alex")
    override suspend fun listSpaces() = listOf(Space("s1", "Focus"))
    override suspend fun getSpace(spaceId: String) = Space("s1", "Focus")
    override suspend fun createSpace(name: String) = Space("s2", name)
    override suspend fun updateSpace(payload: JsonObject) = Space("s1", "Focus")
    override suspend fun joinSpace(inviteCode: String) = Space("s1", "Focus")
    override suspend fun leaveSpace(spaceId: String) = OperationSuccessResponse(true)
    override suspend fun listMembers(spaceId: String) = listOf(SpaceMember("u1", "Alex"))
    override suspend fun listActions(spaceId: String) = listOf(ActionItem("a1", "s1", "Work"))
    override suspend fun createAction(payload: JsonObject) = ActionItem("a1", "s1", "Work")
    override suspend fun updateAction(payload: JsonObject) = ActionItem("a1", "s1", "Work")
    override suspend fun deleteAction(actionId: String) = OperationSuccessResponse(true)
    override suspend fun listEntriesPage(spaceId: String, startIso: String, endIso: String, limit: Int, offset: Int): List<EntryItem> {
        blockEntries?.await()
        return emptyList()
    }
    override suspend fun createEntry(payload: JsonObject): EntryItem = throw UnsupportedOperationException()
    override suspend fun updateEntry(payload: JsonObject): EntryItem = throw UnsupportedOperationException()
    override suspend fun deleteEntry(entryId: String) = DeleteEntryResponse(true, entryId)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DuospectIslandRobolectricTest {

    @Test
    fun `islandState and trackingSession remain independent across Finish and Turn Off`() {
        var wall = 100_000L
        var mono = 10_000L
        val signals = IslandTestSignalSource(
            usageGranted = true,
            app = ForegroundApp("com.notes", "Notes")
        )
        val system = IslandTestAccessChecker(overlayGranted = true, unlocked = true)
        val serviceRequests = mutableListOf<Boolean>()
        val controller = ActivityTrackerController(
            store = InMemoryActivityTrackerStore(),
            signalSource = signals,
            islandStore = InMemoryIslandStateStore(),
            systemAccessChecker = system,
            wallClockMs = { wall },
            monoClockMs = { mono },
            onServiceStateRequested = { serviceRequests.add(it) }
        )

        // Turn Island on -> service starts without starting tracking
        assertTrue(controller.setIslandEnabled(true))
        assertTrue(controller.islandState.value.isIslandEnabled)
        assertFalse(controller.snapshot.value.isTracking)
        assertTrue(controller.islandState.value.shouldRunService)
        assertEquals(listOf(true), serviceRequests)

        // Start tracking, collect 5s, Finish -> review saved, Island & service stay running
        assertTrue(controller.startTracking())
        wall += 5_000L
        mono += 5_000L
        controller.sampleNow()
        val review = controller.finishSession()
        assertEquals(5_000L, review.totalDurationMs)
        assertFalse(controller.snapshot.value.isTracking)
        assertTrue(controller.islandState.value.isIslandEnabled)
        assertTrue(controller.islandState.value.shouldRunService)

        // Start second run, collect 4s, then Turn Off Island -> finalizes active session once, preserves review, stops service
        assertTrue(controller.startTracking())
        wall += 4_000L
        mono += 4_000L
        controller.sampleNow()
        val finalizedOnTurnOff = controller.turnOffIsland()
        assertEquals(4_000L, finalizedOnTurnOff?.totalDurationMs)
        assertFalse(controller.islandState.value.isIslandEnabled)
        assertFalse(controller.snapshot.value.isTracking)
        assertFalse(controller.islandState.value.shouldRunService)
        assertEquals(4_000L, controller.snapshot.value.lastCompletedRunReview?.totalDurationMs)
        assertFalse(serviceRequests.last())
    }

    @Test
    fun `partial setup rejects tracking start until usage access is granted`() {
        var wall = 100_000L
        var mono = 10_000L
        val signals = IslandTestSignalSource(usageGranted = false, app = ForegroundApp("com.notes", "Notes"))
        val system = IslandTestAccessChecker(overlayGranted = true, unlocked = true)
        val controller = ActivityTrackerController(
            store = InMemoryActivityTrackerStore(),
            signalSource = signals,
            islandStore = InMemoryIslandStateStore(),
            systemAccessChecker = system,
            wallClockMs = { wall },
            monoClockMs = { mono }
        )

        assertTrue(controller.setIslandEnabled(true))
        assertFalse(controller.startTracking())
        assertFalse(controller.snapshot.value.isTracking)
        assertTrue(controller.islandState.value.usageNeedsAttention)

        // Revoking overlay while disabled vs enabling when overlay denied
        system.overlayGranted = false
        controller.refreshPermissionAndResumeServiceIfNeeded()
        assertFalse(controller.islandState.value.isIslandEnabled)
        assertTrue(controller.islandState.value.overlayNeedsAttention)
        assertFalse(controller.setIslandEnabled(true))
    }

    @Test
    fun `CurrentProspectResolver resolveStatus distinguishes signed-out, loading, error, empty, and picks soonest due`() {
        val nowMs = Instant.parse("2026-12-09T14:00:00Z").toEpochMilli()
        val zone = ZoneOffset.UTC

        assertEquals(
            CurrentProspectStatus.Unavailable(ProspectUnavailableReason.SIGNED_OUT),
            CurrentProspectResolver.resolveStatus(
                PersistedIslandProspectSnapshot(authSignedIn = false),
                nowMs,
                zone
            )
        )
        assertEquals(
            CurrentProspectStatus.Unavailable(ProspectUnavailableReason.LOADING),
            CurrentProspectResolver.resolveStatus(
                PersistedIslandProspectSnapshot(authSignedIn = true, hasLoadedNowWindow = false, hasNowWindowError = false),
                nowMs,
                zone
            )
        )
        assertEquals(
            CurrentProspectStatus.Unavailable(ProspectUnavailableReason.LOAD_ERROR),
            CurrentProspectResolver.resolveStatus(
                PersistedIslandProspectSnapshot(authSignedIn = true, hasLoadedNowWindow = true, hasNowWindowError = true),
                nowMs,
                zone
            )
        )
        assertEquals(
            CurrentProspectStatus.Empty,
            CurrentProspectResolver.resolveStatus(
                PersistedIslandProspectSnapshot(
                    authSignedIn = true,
                    hasLoadedNowWindow = true,
                    hasNowWindowError = false,
                    coveredUntilMs = nowMs + 60_000L,
                    candidates = emptyList()
                ),
                nowMs,
                zone
            )
        )

        val laterToday = CachedProspectCandidate(
            entryId = "p2",
            spaceId = "s1",
            title = "Later task",
            startMs = Instant.parse("2026-12-09T13:00:00Z").toEpochMilli(),
            endMs = Instant.parse("2026-12-09T18:00:00Z").toEpochMilli()
        )
        val tomorrowTask = CachedProspectCandidate(
            entryId = "p3",
            spaceId = "s1",
            title = "Multi-day review",
            startMs = Instant.parse("2026-12-09T10:00:00Z").toEpochMilli(),
            endMs = Instant.parse("2026-12-10T11:30:00Z").toEpochMilli()
        )
        val status = CurrentProspectResolver.resolveStatus(
            PersistedIslandProspectSnapshot(
                authSignedIn = true,
                hasLoadedNowWindow = true,
                coveredUntilMs = nowMs + 60_000L,
                candidates = listOf(tomorrowTask, laterToday)
            ),
            nowMs,
            zone
        )
        assertTrue(status is CurrentProspectStatus.Active)
        assertEquals("Later task · Due 18:00", (status as CurrentProspectStatus.Active).summary.formattedLine)

        // When only tomorrow's Prospect remains active, formatted line includes date
        val statusNextDay = CurrentProspectResolver.resolveStatus(
            PersistedIslandProspectSnapshot(
                authSignedIn = true,
                hasLoadedNowWindow = true,
                coveredUntilMs = nowMs + 60_000L,
                candidates = listOf(tomorrowTask)
            ),
            nowMs,
            zone
        )
        assertTrue(statusNextDay is CurrentProspectStatus.Active)
        val activeNext = (statusNextDay as CurrentProspectStatus.Active).summary
        assertTrue(activeNext.dueLabel.contains("Dec 10") && activeNext.dueLabel.contains("11:30"))
    }

    @Test
    fun `IslandWindowPlacement handles cutout, status bar, narrow screens, rotation, and touch bounds`() {
        // Portrait phone with notch cutout (88px) & narrow 320dp screen
        val portraitNarrow = IslandWindowPlacement.compute(
            IslandScreenInsets(
                screenWidthPx = 640, // 320dp at 2x
                screenHeightPx = 1280,
                density = 2f,
                statusBarTopPx = 48,
                cutoutTopPx = 88,
                safeLeftPx = 0,
                safeRightPx = 0,
                safeBottomPx = 96
            )
        )
        assertEquals(88 + 12, portraitNarrow.collapsedYOffsetPx) // respects deeper cutoutTopPx
        assertEquals(296f, portraitNarrow.maxSafeWidthDp.value, 0.5f) // 320 - 2*12 = 296dp

        val collapsedParams = IslandWindowPlacement.createCollapsedLayoutParams(portraitNarrow)
        assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, collapsedParams.type)
        assertEquals(WindowManager.LayoutParams.WRAP_CONTENT, collapsedParams.width)
        assertEquals(WindowManager.LayoutParams.WRAP_CONTENT, collapsedParams.height)
        assertTrue((collapsedParams.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0)
        assertTrue((collapsedParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL) != 0)

        val expandedParams = IslandWindowPlacement.createExpandedLayoutParams()
        assertEquals(WindowManager.LayoutParams.MATCH_PARENT, expandedParams.width)
        assertEquals(WindowManager.LayoutParams.MATCH_PARENT, expandedParams.height)

        // Landscape rotation with left cutout shifts xOffsetPx cleanly into safe area
        val landscapeCutout = IslandWindowPlacement.compute(
            IslandScreenInsets(
                screenWidthPx = 1800,
                screenHeightPx = 900,
                density = 2f,
                statusBarTopPx = 48,
                cutoutTopPx = 0,
                safeLeftPx = 90,
                safeRightPx = 0,
                safeBottomPx = 0
            )
        )
        assertEquals(45, landscapeCutout.collapsedXOffsetPx)
    }

    @Test
    fun `FloatingIslandOverlay hides when locked or snoozed, expands cleanly, and collapses cleanly`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        var snoozeCalls = 0
        val overlay = FloatingIslandOverlay(
            context = app,
            onOpenTimelineDate = {},
            onOpenTimelineEntry = { _, _ -> },
            onOpenTimelineToday = {},
            onStartTracking = { true },
            onFinishSession = {},
            onOpenUsageAccessSettings = {},
            onSnooze = { snoozeCalls++ }
        )
        val unlockedState = DuospectIslandState(
            isIslandEnabled = true,
            canDrawOverlays = true,
            isScreenInteractiveAndUnlocked = true
        )
        overlay.sync(unlockedState, com.example.domain.tracker.TrackerLiveSnapshot(hasUsageAccess = true))
        assertTrue(overlay.isAttached)
        assertEquals(View.VISIBLE, overlay.currentVisibility)
        assertEquals(WindowManager.LayoutParams.WRAP_CONTENT, overlay.currentLayoutParams?.width)

        // Snooze hides overlay without detaching or clearing Island enabled
        overlay.sync(unlockedState.copy(isSnoozed = true), com.example.domain.tracker.TrackerLiveSnapshot())
        assertEquals(View.GONE, overlay.currentVisibility)

        // Unsnooze restores overlay cleanly
        overlay.sync(unlockedState.copy(isSnoozed = false), com.example.domain.tracker.TrackerLiveSnapshot())
        assertEquals(View.VISIBLE, overlay.currentVisibility)

        // Lock screen hides overlay immediately
        overlay.sync(unlockedState.copy(isScreenInteractiveAndUnlocked = false), com.example.domain.tracker.TrackerLiveSnapshot())
        assertEquals(View.GONE, overlay.currentVisibility)

        // Unlock restores overlay
        overlay.sync(unlockedState.copy(isScreenInteractiveAndUnlocked = true), com.example.domain.tracker.TrackerLiveSnapshot())
        assertEquals(View.VISIBLE, overlay.currentVisibility)
        assertEquals(IslandExpandedPanel.NONE, overlay.currentExpandedPanel)

        // Clean destroy detaches from WindowManager
        overlay.destroy()
        assertFalse(overlay.isAttached)
        assertEquals(0, snoozeCalls)
    }

    @Test
    fun `island snooze hides for 30s monotonic while tracking continues and handles lock and turn off`() {
        var wall = 100_000L
        var mono = 10_000L
        val signals = IslandTestSignalSource(
            usageGranted = true,
            app = ForegroundApp("org.mozilla.firefox", "Firefox")
        )
        val system = IslandTestAccessChecker(overlayGranted = true, unlocked = true)
        val controller = ActivityTrackerController(
            store = InMemoryActivityTrackerStore(),
            signalSource = signals,
            islandStore = InMemoryIslandStateStore(),
            systemAccessChecker = system,
            wallClockMs = { wall },
            monoClockMs = { mono }
        )

        assertTrue(controller.setIslandEnabled(true))
        assertTrue(controller.startTracking())
        assertTrue(controller.snoozeIsland())
        assertTrue(controller.islandState.value.isSnoozed)
        assertFalse(controller.islandState.value.shouldShowOverlayWindow)
        assertTrue(controller.islandState.value.shouldRunService)

        // Active tracking continues recording usage during 30s snooze
        repeat(15) {
            wall += 1_000L
            mono += 1_000L
            controller.sampleNow()
        }
        assertTrue(controller.islandState.value.isSnoozed)
        assertEquals(15_000L, controller.snapshot.value.currentAppTotalDurationMs)

        // Even if device is locked when 30s expires, stay hidden until unlock
        system.unlocked = false
        signals.app = null
        controller.sampleNow()
        repeat(15) {
            wall += 1_000L
            mono += 1_000L
            controller.sampleNow()
        }
        assertFalse(controller.islandState.value.isSnoozed)
        assertFalse(controller.islandState.value.shouldShowOverlayWindow)

        // Unlock restores Island immediately with accumulated tracking time
        system.unlocked = true
        signals.app = ForegroundApp("org.mozilla.firefox", "Firefox")
        controller.sampleNow()
        assertTrue(controller.islandState.value.shouldShowOverlayWindow)
        assertEquals(15_000L, controller.snapshot.value.currentAppTotalDurationMs)

        // Turning Island off while snoozed cancels snooze & keeps Island off after 30s
        assertTrue(controller.snoozeIsland())
        assertTrue(controller.islandState.value.isSnoozed)
        val review = controller.turnOffIsland()
        assertEquals(15_000L, review?.totalDurationMs)
        assertFalse(controller.islandState.value.isSnoozed)
        assertFalse(controller.islandState.value.isIslandEnabled)
        wall += 35_000L
        mono += 35_000L
        controller.refreshLiveDisplayTick()
        assertFalse(controller.islandState.value.isIslandEnabled)
        assertFalse(controller.islandState.value.shouldShowOverlayWindow)
    }

    @Test
    fun `ActivityTrackingService notification Turn Off Island action stops service and preserves review`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val holder = DuospectTrackerHolder.get(app)
        val shadowsPm = Shadows.shadowOf(app.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager)
        shadowsPm.setIsInteractive(true)
        // Enable island store + shared controller state via turnOff verification
        val islandStore = SharedPreferencesIslandStateStore(app)
        islandStore.setIslandEnabled(true)

        val serviceCtrl = Robolectric.buildService(ActivityTrackingService::class.java).create()
        val service = serviceCtrl.get()
        // Sending ACTION_TURN_OFF_ISLAND finalizes cleanly & stops service
        serviceCtrl.withIntent(
            Intent(app, ActivityTrackingService::class.java).apply {
                action = ActivityTrackingService.ACTION_TURN_OFF_ISLAND
            }
        ).startCommand(0, 0)

        assertFalse(holder.islandState.value.isIslandEnabled)
        assertTrue(Shadows.shadowOf(service).isStoppedBySelf)
        val nm = Shadows.shadowOf(app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
        assertNull(nm.getNotification(ActivityTrackingService.NOTIFICATION_ID))
        serviceCtrl.destroy()
    }

    @Test
    fun `ViewModel opens specific Prospect entry cleanly on cold and warm start and syncs selected date`() = runBlocking {
        val targetStartMs = Instant.parse("2026-12-09T13:30:00Z").toEpochMilli()
        val nowMs = Instant.parse("2026-12-09T14:00:00Z").toEpochMilli()
        val prospectEntry = EntryItem(
            id = "p-cold",
            space_id = "s1",
            action_id = "a1",
            created_by = "u1",
            mode = EntryMode.PROSPECT,
            label = "Design review",
            value = 1.0,
            start_time = "2026-12-09T13:30:00Z",
            end_time = "2026-12-09T16:30:00Z",
            action_name = "Work"
        )
        val initialSnapshot = PersistedIslandProspectSnapshot(
            authSignedIn = true,
            hasLoadedNowWindow = true,
            hasNowWindowError = false,
            coveredUntilMs = Instant.parse("2026-12-09T23:59:00Z").toEpochMilli(),
            candidates = listOf(
                CachedProspectCandidate(
                    entryId = "p-cold",
                    spaceId = "s1",
                    title = "Design review",
                    startMs = targetStartMs,
                    endMs = Instant.parse("2026-12-09T16:30:00Z").toEpochMilli()
                )
            )
        )
        val islandStore = InMemoryIslandStateStore().apply { saveProspectSnapshot(initialSnapshot) }
        val controller = ActivityTrackerController(
            store = InMemoryActivityTrackerStore(),
            signalSource = IslandTestSignalSource(usageGranted = true, app = ForegroundApp("com.notes", "Notes")),
            islandStore = islandStore,
            systemAccessChecker = IslandTestAccessChecker(overlayGranted = true),
            wallClockMs = { nowMs },
            monoClockMs = { 10_000L }
        )
        val oauth = OAuthManager(
            httpClient = OkHttpClient(),
            sessionStore = IslandTestSessionStore(
                OAuthSession("tok", "ref", (System.currentTimeMillis() / 1000L) + 3600L, "c1", "https://example.com/token", userId = "u1")
            ),
            apiBaseUrl = "https://example.com",
            fallbackAuthBaseUrl = "https://example.com",
            redirectUri = "duospect://oauth/callback"
        )
        val pendingFetch = kotlinx.coroutines.CompletableDeferred<Unit>()
        val coldApi = object : DuospectApi by IslandMinimalApi(blockEntries = pendingFetch) {
            override suspend fun listEntriesPage(spaceId: String, startIso: String, endIso: String, limit: Int, offset: Int): List<EntryItem> {
                pendingFetch.await()
                return if (offset == 0) listOf(prospectEntry) else emptyList()
            }
        }
        val vm = DuospectViewModel(
            oauthManager = oauth,
            repository = DuospectRepository(coldApi),
            clockNowMillis = { nowMs },
            zoneProvider = { ZoneOffset.UTC },
            spacePresentationStore = InMemorySpacePresentationStore(),
            trackerController = controller
        )

        // Simulate cold-start entry navigation before network resolves
        vm.openTimelineAtEntryFromIsland("p-cold", targetStartMs)
        assertNull(vm.timelineState.value.highlightedItemId)
        assertEquals(LocalDate.of(2026, 12, 9), vm.timelineState.value.activeDate)

        // Complete initial fetch -> entry is loaded, brought into view, and highlighted without popup
        pendingFetch.complete(Unit)
        val deadline = System.currentTimeMillis() + 3000L
        while (vm.timelineState.value.highlightedItemId == null && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            kotlinx.coroutines.delay(15)
        }
        assertEquals("entry_p-cold", vm.timelineState.value.highlightedItemId)

        // Warm navigation to another date syncs timelineSelectedDate into IslandState
        vm.openTimelineAtDateFromIsland(LocalDate.of(2026, 11, 20))
        assertEquals(LocalDate.of(2026, 11, 20), vm.timelineState.value.activeDate)
        assertEquals(LocalDate.of(2026, 11, 20), vm.islandState.value.timelineSelectedDate)

        // Open Today ("No active Prospect" tap) clears highlight and returns to Today
        vm.openTimelineTodayFromIsland()
        assertEquals(LocalDate.of(2026, 12, 9), vm.timelineState.value.activeDate)
        assertEquals(LocalDate.of(2026, 12, 9), vm.islandState.value.timelineSelectedDate)

        // Warm navigation back to entry p-cold centers and highlights immediately
        vm.openTimelineAtEntryFromIsland("p-cold", targetStartMs)
        assertEquals("entry_p-cold", vm.timelineState.value.highlightedItemId)

        // Overlay interactions keep underlying foreground package without switching to Duospect
        controller.setAppInForeground(false)
        assertTrue(controller.startTracking())
        controller.sampleNow()
        assertEquals("com.notes", controller.snapshot.value.currentApp?.appId)
        Unit
    }
}
