package com.example.ui

import android.content.ContentResolver
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
import com.example.data.tracker.SignalBatch
import com.example.domain.CurrentProspectStatus
import com.example.domain.ProspectUnavailableReason
import com.example.domain.tracker.ActivityObservation
import com.example.domain.tracker.ForegroundApp
import com.example.tracker.ActivityTrackerController
import com.example.ui.components.DuospectIslandOverlaySurface
import com.example.ui.components.HeaderCarouselTokens
import com.example.ui.components.IslandExpandedPanel
import com.example.ui.screens.TimelineScreen
import com.example.ui.theme.DuospectTheme
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

private class TrackerUiSessionStore(initial: OAuthSession?) : SessionStore {
    private var s: OAuthSession? = initial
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

private class TrackerUiFakeApi(
    private val spaces: List<Space> = listOf(Space("s1", "Focus")),
    private val actions: List<ActionItem> = listOf(ActionItem("a1", "s1", "Work")),
    private val entries: MutableList<EntryItem> = mutableListOf()
) : DuospectApi {
    val createdPayloads = mutableListOf<JsonObject>()
    override suspend fun getProfile() = Profile(id = "u1", display_name = "Alex")
    override suspend fun listSpaces() = spaces
    override suspend fun getSpace(spaceId: String) = spaces.first { it.id == spaceId }
    override suspend fun createSpace(name: String) = Space("s-new", name)
    override suspend fun updateSpace(payload: JsonObject) = spaces.first()
    override suspend fun joinSpace(inviteCode: String) = spaces.first()
    override suspend fun leaveSpace(spaceId: String) = OperationSuccessResponse(true)
    override suspend fun listMembers(spaceId: String) = listOf(SpaceMember("u1", "Alex"))
    override suspend fun listActions(spaceId: String) = actions
    override suspend fun createAction(payload: JsonObject) = actions.first()
    override suspend fun updateAction(payload: JsonObject) = actions.first()
    override suspend fun deleteAction(actionId: String) = OperationSuccessResponse(true)
    override suspend fun listEntriesPage(spaceId: String, startIso: String, endIso: String, limit: Int, offset: Int): List<EntryItem> {
        val wStart = Instant.parse(startIso)
        val wEnd = Instant.parse(endIso)
        val matching = entries.filter {
            val s = Instant.parse(it.start_time)
            val e = Instant.parse(it.end_time)
            !e.isBefore(wStart) && !s.isAfter(wEnd)
        }
        return if (offset >= matching.size) emptyList() else matching.subList(offset, minOf(matching.size, offset + limit))
    }
    override suspend fun createEntry(payload: JsonObject): EntryItem {
        createdPayloads.add(payload)
        return entries.first()
    }
    override suspend fun updateEntry(payload: JsonObject) = entries.first()
    override suspend fun deleteEntry(entryId: String) = DeleteEntryResponse(true, entryId)
}

private class ControllableSignalSource(
    var permissionGranted: Boolean = true,
    var foregroundApp: ForegroundApp? = ForegroundApp("com.aistudio.duospect.qvrxmn", "Duospect")
) : ActivitySignalSource {
    override fun hasUsageAccess(): Boolean = permissionGranted
    override fun observeCurrent(
        sinceWallMs: Long?,
        nowWallMs: Long,
        nowMonoMs: Long,
        lastKnownWallMs: Long?,
        lastKnownMonoMs: Long?,
        appInForeground: Boolean
    ): SignalBatch {
        return SignalBatch(
            hasUsageAccess = permissionGranted,
            observations = listOf(
                ActivityObservation(
                    wallMs = nowWallMs,
                    monoMs = nowMonoMs,
                    foregroundApp = if (permissionGranted) foregroundApp else null,
                    systemIdleMs = null
                )
            ),
            latestEventWallMs = nowWallMs
        )
    }
}

private class ControllableSystemAccessChecker(
    var overlayGranted: Boolean = true,
    var unlocked: Boolean = true
) : IslandSystemAccessChecker {
    override fun canDrawOverlays(): Boolean = overlayGranted
    override fun isScreenInteractiveAndUnlocked(): Boolean = unlocked
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h915dp-420dpi")
class HomeCalendarAndTrackerRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val baseNowMs = Instant.parse("2026-12-09T14:00:00Z").toEpochMilli()

    private fun advanceWallAndComposeClock(ms: Long) {
        composeRule.runOnUiThread {
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
        }
        composeRule.mainClock.advanceTimeBy(ms)
        composeRule.waitForIdle()
    }

    private fun buildVm(
        entries: MutableList<EntryItem>,
        signalSource: ControllableSignalSource,
        systemChecker: ControllableSystemAccessChecker,
        wallClock: () -> Long,
        monoClock: () -> Long,
        signedIn: Boolean = true,
        apiOut: (TrackerUiFakeApi) -> Unit = {}
    ): DuospectViewModel {
        val api = TrackerUiFakeApi(entries = entries).also(apiOut)
        val oauth = OAuthManager(
            httpClient = OkHttpClient(),
            sessionStore = TrackerUiSessionStore(
                if (signedIn) {
                    OAuthSession("tok", "ref", (System.currentTimeMillis() / 1000L) + 3600L, "c1", "https://example.com/token", userId = "u1")
                } else {
                    null
                }
            ),
            apiBaseUrl = "https://example.com",
            fallbackAuthBaseUrl = "https://example.com",
            redirectUri = "duospect://oauth/callback"
        )
        val controller = ActivityTrackerController(
            store = InMemoryActivityTrackerStore(),
            signalSource = signalSource,
            islandStore = InMemoryIslandStateStore(),
            systemAccessChecker = systemChecker,
            wallClockMs = wallClock,
            monoClockMs = monoClock
        )
        return DuospectViewModel(
            oauthManager = oauth,
            repository = DuospectRepository(api),
            clockNowMillis = wallClock,
            zoneProvider = { ZoneOffset.UTC },
            spacePresentationStore = InMemorySpacePresentationStore(),
            trackerController = controller
        )
    }

    private fun mountHome(
        vm: DuospectViewModel,
        wallClock: () -> Long,
        onBackDispatcher: (OnBackPressedDispatcher) -> Unit = {},
        onOpenOverlaySettings: () -> Unit = {},
        onOpenUsageSettings: () -> Unit = {}
    ) {
        composeRule.setContent {
            LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher?.let(onBackDispatcher)
            DuospectTheme {
                Box(modifier = Modifier.size(411.dp, 915.dp)) {
                    val timeline by vm.timelineState.collectAsState()
                    val viewport by vm.viewportState.collectAsState()
                    val islandState by vm.islandState.collectAsState()

                    TimelineScreen(
                        state = timeline,
                        viewportState = viewport,
                        profile = Profile("u1", "Alex"),
                        nowMillisProvider = wallClock,
                        onViewportMeasured = vm::onViewportMeasured,
                        onViewportGestureUpdate = vm::onViewportGestureUpdate,
                        onActiveDateChanged = vm::onActiveDateChanged,
                        onJumpToDate = vm::jumpToDate,
                        onJumpToNow = vm::requestSmoothReturnToNow,
                        onZoomByFactor = vm::zoomByFactor,
                        onScrollByViewportFraction = vm::scrollByViewportFraction,
                        onRefresh = { vm.refreshTimeline(true) },
                        onNewEntryClick = vm::openNewEntrySheet,
                        onEntryClick = vm::openEntryDetail,
                        onAmbiguousCandidatesClick = vm::openCandidatePicker,
                        onSignOut = {},
                        onDismissNotice = {},
                        islandState = islandState,
                        onSetIslandEnabled = { desired -> vm.setIslandEnabled(desired) },
                        onOpenOverlaySettings = onOpenOverlaySettings,
                        onOpenUsageAccessSettings = onOpenUsageSettings,
                        onRecheckSpecialAccess = vm::recheckSpecialAccessPermissions
                    )
                }
            }
        }
    }

    private fun mountIslandOverlaySurface(
        vm: DuospectViewModel,
        wallClock: () -> Long,
        fontScale: Float = 1.0f,
        maxSafeWidth: Dp = 387.dp,
        a11yFocusOverride: Boolean = false,
        onBackDispatcher: (OnBackPressedDispatcher) -> Unit = {},
        onOpenTimelineDate: (LocalDate) -> Unit = {},
        onOpenTimelineEntry: (String, Long) -> Unit = { _, _ -> },
        onOpenTimelineToday: () -> Unit = {},
        onOpenUsageSettings: () -> Unit = {},
        onSnooze: () -> Unit = {}
    ) {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher?.let(onBackDispatcher)
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale)) {
                DuospectTheme {
                    val islandState by vm.islandState.collectAsState()
                    val trackerSnap by vm.trackerSnapshot.collectAsState()
                    val pageReq by vm.carouselPageRequest.collectAsState()
                    var expandedPanel by remember { mutableStateOf(IslandExpandedPanel.NONE) }

                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        DuospectIslandOverlaySurface(
                            prospectStatus = islandState.prospectStatus,
                            trackerSnapshot = trackerSnap,
                            expandedPanel = expandedPanel,
                            nowMillis = wallClock(),
                            zoneId = ZoneOffset.UTC,
                            maxSafeWidth = maxSafeWidth,
                            timelineSelectedDate = islandState.timelineSelectedDate,
                            carouselPageRequest = pageReq,
                            isAccessibilityFocusedOverride = a11yFocusOverride,
                            onExpandPanel = { expandedPanel = it },
                            onDismissExpanded = { expandedPanel = IslandExpandedPanel.NONE },
                            onOpenTimelineDate = { date ->
                                expandedPanel = IslandExpandedPanel.NONE
                                onOpenTimelineDate(date)
                            },
                            onOpenTimelineEntry = { entryId, startMs ->
                                expandedPanel = IslandExpandedPanel.NONE
                                onOpenTimelineEntry(entryId, startMs)
                            },
                            onOpenTimelineToday = {
                                expandedPanel = IslandExpandedPanel.NONE
                                onOpenTimelineToday()
                            },
                            onStartTracking = { vm.startActivityTracking() },
                            onFinishSession = vm::finishActivitySession,
                            onOpenUsageAccessSettings = {
                                expandedPanel = IslandExpandedPanel.NONE
                                onOpenUsageSettings()
                            },
                            onSnooze = onSnooze
                        )
                    }
                }
            }
        }
    }

    @Test
    fun `home keeps daily summary without duplicating carousel and calendar browsing works`() {
        var wall = baseNowMs
        var mono = 10_000L
        val signals = ControllableSignalSource(permissionGranted = true)
        val system = ControllableSystemAccessChecker(overlayGranted = true)
        val vm = buildVm(mutableListOf(), signals, system, { wall }, { mono })
        var backDispatcher: OnBackPressedDispatcher? = null

        mountHome(vm, { wall }, onBackDispatcher = { backDispatcher = it })
        composeRule.waitUntil(3000) { !vm.timelineState.value.isLoading }
        composeRule.waitForIdle()

        // Home header must NOT duplicate the Island carousel
        composeRule.onNodeWithTag("duospect_island_pill").assertDoesNotExist()
        composeRule.onNodeWithTag("island_page_current").assertDoesNotExist()

        // Date header + inline calendar work cleanly and Back restores without shifting timeline
        val initialTop = vm.viewportState.value.topTimeMs
        composeRule.onNodeWithTag("selected_date_label").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_calendar_panel").assertIsDisplayed()
        composeRule.runOnUiThread { backDispatcher?.onBackPressed() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_calendar_panel").assertDoesNotExist()
        assertEquals(initialTop, vm.viewportState.value.topTimeMs)
        assertEquals(LocalDate.of(2026, 12, 9), vm.timelineState.value.activeDate)

        // Selecting a day navigates timeline to that day
        composeRule.onNodeWithTag("selected_date_label").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("calendar_day_2026-12-08").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_calendar_panel").assertDoesNotExist()
        assertEquals(LocalDate.of(2026, 12, 8), vm.timelineState.value.activeDate)
    }

    @Test
    fun `profile sheet Duospect Island controls handle partial access, user-tap settings, and overlay revocation`() {
        var wall = baseNowMs
        var mono = 10_000L
        val signals = ControllableSignalSource(permissionGranted = false)
        val system = ControllableSystemAccessChecker(overlayGranted = true)
        val vm = buildVm(mutableListOf(), signals, system, { wall }, { mono })
        var overlaySettingsCount = 0
        var usageSettingsCount = 0

        mountHome(
            vm = vm,
            wallClock = { wall },
            onOpenOverlaySettings = { overlaySettingsCount++ },
            onOpenUsageSettings = { usageSettingsCount++ }
        )
        composeRule.waitUntil(3000) { !vm.timelineState.value.isLoading }
        composeRule.waitForIdle()

        // Open Profile sheet -> see Duospect Island section & both special accesses
        composeRule.onNodeWithTag("account_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("profile_island_section").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("island_overlay_permission_row").assertIsDisplayed()
        composeRule.onNodeWithTag("island_usage_access_row").assertIsDisplayed()

        // Never auto-opens Settings repeatedly on mount
        assertEquals(0, overlaySettingsCount)
        assertEquals(0, usageSettingsCount)

        // Partial setup: overlay granted, Usage Access denied -> user can still enable Island
        composeRule.onNodeWithTag("island_enable_switch").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertTrue(vm.islandState.value.isIslandEnabled)
        assertFalse(vm.trackerSnapshot.value.isTracking)
        composeRule.onNodeWithTag("island_status_message")
            .assertTextContains("Overlay active", substring = true)

        // Tapping Usage Access button opens Settings once, granting rechecks cleanly
        composeRule.onNodeWithTag("island_usage_settings_button").performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, usageSettingsCount)
        signals.permissionGranted = true
        composeRule.runOnUiThread { vm.recheckSpecialAccessPermissions() }
        composeRule.waitForIdle()
        assertTrue(vm.islandState.value.hasUsageAccess)

        // Start tracking, then revoke overlay permission -> turns Island off, finalizes session once, shows guidance
        composeRule.runOnUiThread { vm.startActivityTracking() }
        signals.foregroundApp = ForegroundApp("com.notes", "Notes")
        wall += 4_000L
        mono += 4_000L
        composeRule.runOnUiThread { vm.sampleTrackerNow() }

        system.overlayGranted = false
        composeRule.runOnUiThread { vm.recheckSpecialAccessPermissions() }
        composeRule.waitForIdle()
        assertFalse(vm.islandState.value.isIslandEnabled)
        assertFalse(vm.trackerSnapshot.value.isTracking)
        assertEquals(4_000L, vm.trackerSnapshot.value.lastCompletedRunReview?.totalDurationMs)
        composeRule.onNodeWithTag("island_overlay_warning").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `island prospect title opens entry, due time opens top date drawer, and tracker starts directly`() {
        var wall = baseNowMs
        var mono = 10_000L
        val firefox = ForegroundApp("org.mozilla.firefox", "Firefox")
        val notes = ForegroundApp("com.notes", "Notes")
        val signals = ControllableSignalSource(permissionGranted = true, foregroundApp = firefox)
        val system = ControllableSystemAccessChecker(overlayGranted = true)
        lateinit var fakeApi: TrackerUiFakeApi

        val entries = mutableListOf(
            EntryItem(
                id = "p-today",
                space_id = "s1",
                action_id = "a1",
                created_by = "u1",
                mode = EntryMode.PROSPECT,
                label = "Design review",
                value = 1.0,
                start_time = "2026-12-09T13:30:00Z",
                end_time = "2026-12-09T16:30:00Z",
                action_name = "Work"
            ),
            EntryItem(
                id = "p-yesterday",
                space_id = "s1",
                action_id = "a1",
                created_by = "u1",
                mode = EntryMode.PROSPECT,
                label = "Yesterday task",
                value = 1.0,
                start_time = "2026-12-08T13:00:00Z",
                end_time = "2026-12-08T17:00:00Z",
                action_name = "Work"
            )
        )
        val vm = buildVm(entries, signals, system, { wall }, { mono }) { fakeApi = it }
        val openedDates = mutableListOf<LocalDate>()
        val openedEntries = mutableListOf<String>()
        var snoozeCalls = 0
        var backDispatcher: OnBackPressedDispatcher? = null

        mountIslandOverlaySurface(
            vm = vm,
            wallClock = { wall },
            onBackDispatcher = { backDispatcher = it },
            onOpenTimelineDate = { openedDates.add(it) },
            onOpenTimelineEntry = { id, _ -> openedEntries.add(id) },
            onSnooze = { snoozeCalls++ }
        )
        composeRule.waitUntil(3000) { !vm.timelineState.value.isLoading }
        composeRule.waitForIdle()

        // 1. Collapsed pill removes visible "Current"/"Activity" prefixes & dots, and has separate accessible targets
        composeRule.onNodeWithTag("island_carousel_switch_button").assertDoesNotExist()
        composeRule.onNodeWithTag("island_prospect_title_target")
            .assertIsDisplayed()
            .assertTextContains("Design review", substring = true)
        composeRule.onNodeWithTag("island_due_time_target")
            .assertIsDisplayed()
            .assertTextContains("Due 16:30", substring = true)

        // Tap Prospect title -> opens that specific entry directly (no intermediate popup!)
        composeRule.onNodeWithTag("island_prospect_title_target").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("p-today"), openedEntries)
        composeRule.onNodeWithTag("island_calendar_dropdown").assertDoesNotExist()

        // 2. Tap due time -> opens Top Date Drawer without close button or "Open timeline" confirmation
        composeRule.onNodeWithTag("island_due_time_target").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("island_calendar_dropdown").assertIsDisplayed()
        composeRule.onNodeWithTag("island_calendar_close_button").assertDoesNotExist()
        composeRule.onNodeWithTag("island_calendar_dismiss_button").assertDoesNotExist()
        composeRule.onNodeWithTag("island_open_timeline_button").assertDoesNotExist()
        composeRule.onNodeWithTag("island_calendar_current_prospect")
            .assertTextContains("Design review · Due 16:30", substring = true)

        // Upward swipe inside expanded drawer dismisses drawer ONLY and must NOT snooze
        composeRule.onNodeWithTag("island_calendar_dropdown").performTouchInput { swipeUp() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("island_calendar_dropdown").assertDoesNotExist()
        assertEquals(0, snoozeCalls)

        // Reopen & dismiss via Back without navigation
        composeRule.onNodeWithTag("island_due_time_target").performClick()
        composeRule.waitForIdle()
        composeRule.runOnUiThread { backDispatcher?.onBackPressed() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("island_calendar_dropdown").assertDoesNotExist()
        assertTrue(openedDates.isEmpty())

        // Reopen & select day -> immediately closes drawer & opens timeline at that date
        composeRule.onNodeWithTag("island_due_time_target").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("island_calendar_day_2026-12-08").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(LocalDate.of(2026, 12, 8)), openedDates)
        composeRule.onNodeWithTag("island_calendar_dropdown").assertDoesNotExist()

        // 3. Swipe horizontally to Tracker view -> tap "Start tracking" starts immediately (Usage Access granted)
        composeRule.onNodeWithTag("duospect_island_pill").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("island_activity_start_target", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("island_page_activity").performClick()
        composeRule.waitForIdle()
        assertTrue(vm.trackerSnapshot.value.isTracking)
        composeRule.onNodeWithTag("island_tracker_dropdown").assertDoesNotExist()

        repeat(8) {
            wall += 1_000L
            mono += 1_000L
            composeRule.runOnUiThread { vm.sampleTrackerNow() }
        }
        signals.foregroundApp = notes
        composeRule.runOnUiThread { vm.sampleTrackerNow() }
        repeat(5) {
            wall += 1_000L
            mono += 1_000L
            composeRule.runOnUiThread { vm.sampleTrackerNow() }
        }
        signals.foregroundApp = firefox
        composeRule.runOnUiThread { vm.sampleTrackerNow() }
        repeat(4) {
            wall += 1_000L
            mono += 1_000L
            composeRule.runOnUiThread { vm.sampleTrackerNow() }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("island_page_activity")
            .assertTextContains("Firefox", substring = true)
            .assertTextContains("12s", substring = true)

        // Tap running app+timer -> expands tracker controls (no X close button) -> Finish once -> review
        composeRule.onNodeWithTag("island_page_activity").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("island_tracker_dropdown").assertIsDisplayed()
        composeRule.onNodeWithTag("tracker_close_button").assertDoesNotExist()
        composeRule.onNodeWithTag("tracker_finish_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("tracker_review_section").assertIsDisplayed()
        composeRule.onNodeWithTag("tracker_review_row_org.mozilla.firefox").assertTextContains("12s", substring = true)
        composeRule.onNodeWithTag("tracker_review_row_com.notes").assertTextContains("5s", substring = true)

        // Dismiss via outside scrim tap -> preserves review
        composeRule.onNodeWithTag("island_dismiss_scrim").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("island_tracker_dropdown").assertDoesNotExist()

        // Swipe up on collapsed island -> triggers snooze
        composeRule.onNodeWithTag("duospect_island_pill").performTouchInput { swipeUp() }
        composeRule.waitForIdle()
        assertEquals(1, snoozeCalls)
        assertTrue("Activity tracking must stay local and never publish Duospect entries", fakeApi.createdPayloads.isEmpty())
    }

    @Test
    fun `empty Prospect opens Today, missing Usage Access runs setup, and pointer-down freezes 6s boundary`() {
        var wall = baseNowMs
        var mono = 10_000L
        val signals = ControllableSignalSource(permissionGranted = false, foregroundApp = null)
        val system = ControllableSystemAccessChecker(overlayGranted = true)

        // Signed out -> Unavailable
        val signedOutVm = buildVm(mutableListOf(), signals, system, { wall }, { mono }, signedIn = false)
        assertEquals(
            CurrentProspectStatus.Unavailable(ProspectUnavailableReason.SIGNED_OUT),
            signedOutVm.islandState.value.prospectStatus
        )

        // Signed in with empty schedule -> Empty ("No active Prospect") + compact today date chip
        val vm = buildVm(mutableListOf(), signals, system, { wall }, { mono }, signedIn = true)
        var settingsOpened = 0
        var todayOpenedCount = 0
        mountIslandOverlaySurface(
            vm = vm,
            wallClock = { wall },
            onOpenTimelineToday = { todayOpenedCount++ },
            onOpenUsageSettings = { settingsOpened++ }
        )
        composeRule.waitUntil(3000) { !vm.timelineState.value.isLoading }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("island_prospect_title_target")
            .assertTextContains("No active Prospect", substring = true)
        composeRule.onNodeWithTag("island_due_time_target")
            .assertTextContains("Dec 9", substring = true)

        // Touching Prospect target right before 6s boundary, advancing past 6s before pointer-up,
        // still executes the touched Prospect/Today destination rather than rotating to Activity!
        advanceWallAndComposeClock(HeaderCarouselTokens.ROTATION_INTERVAL_MS - 100L)
        composeRule.onNodeWithTag("island_prospect_title_target").performTouchInput { down(center) }
        advanceWallAndComposeClock(500L)
        composeRule.onNodeWithTag("island_prospect_title_target").performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals(1, todayOpenedCount)

        // Wait 6 seconds to rotate Current -> Start tracking
        advanceWallAndComposeClock(HeaderCarouselTokens.ROTATION_INTERVAL_MS + 450L)
        composeRule.onNodeWithTag("island_page_activity").assertIsDisplayed()

        // Tap "Start tracking" with Usage Access missing -> opens tracker setup -> open Settings -> return granted -> Start works!
        composeRule.onNodeWithTag("island_page_activity").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("island_tracker_dropdown").assertIsDisplayed()
        composeRule.onNodeWithTag("tracker_usage_access_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("tracker_open_settings_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, settingsOpened)
        assertFalse(vm.trackerSnapshot.value.isTracking)

        signals.permissionGranted = true
        signals.foregroundApp = ForegroundApp("com.notes", "Notes")
        composeRule.runOnUiThread { vm.recheckSpecialAccessPermissions() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("island_page_activity").performClick()
        composeRule.waitForIdle()
        assertTrue(vm.trackerSnapshot.value.isTracking)
    }

    @Test
    fun `island pauses under pointer hold and a11y focus, and pill size stays steady under large font and narrow width`() {
        var wall = baseNowMs
        var mono = 10_000L
        val longApp = ForegroundApp("com.example.very.long.app", "Extremely Long Application Name That Could Overflow Pill")
        val signals = ControllableSignalSource(permissionGranted = true, foregroundApp = longApp)
        val system = ControllableSystemAccessChecker(overlayGranted = true)
        val entries = mutableListOf(
            EntryItem(
                id = "p-long",
                space_id = "s1",
                action_id = "a1",
                created_by = "u1",
                mode = EntryMode.PROSPECT,
                label = "Quarterly Cross-Functional Architecture and Design Alignment Review Meeting",
                value = 1.0,
                start_time = "2026-12-09T13:00:00Z",
                end_time = "2026-12-09T16:30:00Z"
            )
        )
        val resolver: ContentResolver = composeRule.activity.contentResolver
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)

        val vm = buildVm(entries, signals, system, { wall }, { mono })
        mountIslandOverlaySurface(
            vm = vm,
            wallClock = { wall },
            fontScale = 1.85f,
            maxSafeWidth = 296.dp,
            a11yFocusOverride = true
        )
        composeRule.waitUntil(3000) { !vm.timelineState.value.isLoading }
        composeRule.waitForIdle()

        val pillBoundsCurrent = composeRule.onNodeWithTag("duospect_island_pill").fetchSemanticsNode().boundsInRoot
        val dueBounds = composeRule.onNodeWithTag("island_due_time_target").fetchSemanticsNode().boundsInRoot
        val titleBounds = composeRule.onNodeWithTag("island_prospect_title_target").fetchSemanticsNode().boundsInRoot
        val density = composeRule.density.density
        assertTrue(pillBoundsCurrent.height >= 48f * density - 1f)
        assertTrue(pillBoundsCurrent.width <= 268f * density + 1f)
        assertTrue(dueBounds.width >= 48f * density - 1f)
        assertTrue(dueBounds.height >= 48f * density - 1f)
        assertTrue(titleBounds.width >= 48f * density - 1f)
        assertTrue(titleBounds.height >= 48f * density - 1f)

        // a11y focus override pauses 6s auto-rotation
        advanceWallAndComposeClock(HeaderCarouselTokens.ROTATION_INTERVAL_MS + 500L)
        composeRule.onNodeWithTag("island_page_current").assertIsDisplayed()

        // Horizontal swipe under reduced motion flips to Activity and keeps exact pill height & width
        composeRule.onNodeWithTag("duospect_island_pill").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("island_page_activity").assertIsDisplayed()
        val pillBoundsActivity = composeRule.onNodeWithTag("duospect_island_pill").fetchSemanticsNode().boundsInRoot
        assertEquals(pillBoundsCurrent.height, pillBoundsActivity.height, 1f)
        assertEquals(pillBoundsCurrent.width, pillBoundsActivity.width, 1f)

        // Pointer hold pauses auto-rotation
        composeRule.onNodeWithTag("duospect_island_pill").performTouchInput { down(center) }
        advanceWallAndComposeClock(7_000L)
        composeRule.onNodeWithTag("island_page_activity").assertIsDisplayed()
        composeRule.onNodeWithTag("duospect_island_pill").performTouchInput { cancel() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("island_page_activity").assertIsDisplayed()
    }
}
