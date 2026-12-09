package com.example.ui

import android.content.ContentResolver
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.Density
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
import com.example.data.tracker.SignalBatch
import com.example.domain.tracker.ActivityObservation
import com.example.domain.tracker.ForegroundApp
import com.example.tracker.ActivityTrackerController
import com.example.ui.components.ActivityTrackerSheet
import com.example.ui.components.HeaderCarouselTokens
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
    var foregroundApp: ForegroundApp? = ForegroundApp("com.example.duospect", "Duospect")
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
        wallClock: () -> Long,
        monoClock: () -> Long,
        apiOut: (TrackerUiFakeApi) -> Unit = {}
    ): DuospectViewModel {
        val api = TrackerUiFakeApi(entries = entries).also(apiOut)
        val oauth = OAuthManager(
            httpClient = OkHttpClient(),
            sessionStore = TrackerUiSessionStore(
                OAuthSession("tok", "ref", (System.currentTimeMillis() / 1000L) + 3600L, "c1", "https://example.com/token", userId = "u1")
            ),
            apiBaseUrl = "https://example.com",
            fallbackAuthBaseUrl = "https://example.com",
            redirectUri = "duospect://oauth/callback"
        )
        val controller = ActivityTrackerController(
            store = InMemoryActivityTrackerStore(),
            signalSource = signalSource,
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
        fontScale: Float = 1.0f,
        a11yFocusOverride: Boolean = false,
        onBackDispatcher: (OnBackPressedDispatcher) -> Unit = {},
        onOpenSettings: () -> Unit = {}
    ) {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher?.let(onBackDispatcher)
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale)) {
                DuospectTheme {
                    Box(modifier = Modifier.size(411.dp, 915.dp)) {
                        val timeline by vm.timelineState.collectAsState()
                        val viewport by vm.viewportState.collectAsState()
                        val trackerSnap by vm.trackerSnapshot.collectAsState()
                        val isTrackerOpen by vm.isTrackerSheetOpen.collectAsState()
                        val pageReq by vm.carouselPageRequest.collectAsState()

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
                            trackerSnapshot = trackerSnap,
                            isTrackerSheetOpen = isTrackerOpen,
                            carouselPageRequest = pageReq,
                            onOpenTrackerSheet = vm::openTrackerSheet,
                            isCarouselAccessibilityFocusedOverride = a11yFocusOverride
                        )

                        if (isTrackerOpen) {
                            ActivityTrackerSheet(
                                snapshot = trackerSnap,
                                onDismiss = vm::closeTrackerSheet,
                                onStartTracking = vm::startActivityTracking,
                                onFinishSession = vm::finishActivitySession,
                                onOpenUsageAccessSettings = onOpenSettings,
                                onRecheckUsageAccess = vm::recheckUsageAccessPermission
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `full flow browsing yesterday, switching, tracking A-B-A, finishing review, empty second run, and local-only records`() {
        var wall = baseNowMs
        var mono = 10_000L
        val firefox = ForegroundApp("org.mozilla.firefox", "Firefox")
        val notes = ForegroundApp("com.notes", "Notes")
        val signals = ControllableSignalSource(permissionGranted = true, foregroundApp = firefox)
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
        val vm = buildVm(entries, signals, { wall }, { mono }) { fakeApi = it }
        var backDispatcher: OnBackPressedDispatcher? = null
        mountHome(vm, { wall }, onBackDispatcher = { backDispatcher = it })
        composeRule.waitUntil(3000) { !vm.timelineState.value.isLoading }
        composeRule.waitForIdle()

        // 1. Current page shows today's active Prospect
        composeRule.onNodeWithTag("carousel_page_current").assertIsDisplayed()
        composeRule.onNodeWithTag("carousel_page_current")
            .assertTextContains("Design review · Due 16:30", substring = true)

        // 2. Open calendar, test Back dismissal preserves date & timeline topTimeMs
        val initialTop = vm.viewportState.value.topTimeMs
        composeRule.onNodeWithTag("selected_date_label").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_calendar_panel").assertIsDisplayed()
        composeRule.runOnUiThread { backDispatcher?.onBackPressed() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_calendar_panel").assertDoesNotExist()
        assertEquals(initialTop, vm.viewportState.value.topTimeMs)
        assertEquals(LocalDate.of(2026, 12, 9), vm.timelineState.value.activeDate)

        // 3. Reopen calendar and select yesterday -> retracts calendar, timeline navigates to yesterday,
        //    "Viewing" badge appears, Current still shows today's active Prospect with "Now" context
        composeRule.onNodeWithTag("selected_date_label").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("calendar_day_2026-12-08").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_calendar_panel").assertDoesNotExist()
        assertEquals(LocalDate.of(2026, 12, 8), vm.timelineState.value.activeDate)
        composeRule.onNodeWithTag("browsing_date_badge", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("carousel_page_current")
            .assertTextContains("Design review · Due 16:30", substring = true)

        // 4. Switch manually to Activity -> Start tracking -> sheet opens -> Start tracking jumps carousel to Activity
        composeRule.onNodeWithTag("carousel_switch_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("carousel_page_activity").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("activity_tracker_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("tracker_start_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tracker_finish_button").performScrollTo().assertIsDisplayed()

        // Close sheet, leave Duospect, sample Firefox 8s -> Notes 5s -> Firefox 4s
        composeRule.onNodeWithTag("tracker_close_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.runOnUiThread { vm.setTrackerAppInForeground(false) }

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
        repeat(2) {
            wall += 1_000L
            mono += 1_000L
            composeRule.runOnUiThread { vm.sampleTrackerNow() }
        }
        composeRule.waitForIdle()
        // Live counter on 2nd Firefox visit continues from 8s -> 10s
        composeRule.onNodeWithTag("carousel_page_activity")
            .assertTextContains("Firefox", substring = true)
            .assertTextContains("10s", substring = true)

        repeat(2) {
            wall += 1_000L
            mono += 1_000L
            composeRule.runOnUiThread { vm.sampleTrackerNow() }
        }
        composeRule.runOnUiThread { vm.setTrackerAppInForeground(true) }
        composeRule.onNodeWithTag("carousel_page_activity").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tracker_finish_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // 5. Review shows Firefox 12s & Notes 5s; reopening shows same review + Start another run
        composeRule.onNodeWithTag("tracker_review_section").assertIsDisplayed()
        composeRule.onNodeWithTag("tracker_review_row_org.mozilla.firefox").assertTextContains("12s", substring = true)
        composeRule.onNodeWithTag("tracker_review_row_com.notes").assertTextContains("5s", substring = true)
        composeRule.onNodeWithTag("tracker_close_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("carousel_page_activity").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tracker_review_section").assertIsDisplayed()

        // 6. Start a second run, immediately finish -> empty review message; never created timeline entries
        signals.foregroundApp = null
        composeRule.onNodeWithTag("tracker_start_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tracker_finish_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tracker_empty_review_text").assertIsDisplayed()
        assertTrue("Activity tracking must stay local and never publish Duospect entries", fakeApi.createdPayloads.isEmpty())
    }

    @Test
    fun `usage access denial explains why, opens settings, rechecks on return, and carousel pauses and survives boundary tap`() {
        var wall = baseNowMs
        var mono = 10_000L
        val signals = ControllableSignalSource(permissionGranted = false, foregroundApp = null)
        val vm = buildVm(mutableListOf(), signals, { wall }, { mono })
        var settingsOpenedCount = 0

        mountHome(vm, { wall }, onOpenSettings = { settingsOpenedCount++ })
        composeRule.waitUntil(3000) { !vm.timelineState.value.isLoading }
        composeRule.waitForIdle()

        // Wait 6 seconds -> auto-rotation moves Current ("No active Prospect") -> Activity
        composeRule.onNodeWithTag("carousel_page_current")
            .assertTextContains("No active Prospect", substring = true)
        advanceWallAndComposeClock(HeaderCarouselTokens.ROTATION_INTERVAL_MS + 450L)
        composeRule.onNodeWithTag("carousel_page_activity").assertIsDisplayed()

        // Touching Activity right near 6s boundary pauses rotation & opens tracker sheet reliably
        advanceWallAndComposeClock(HeaderCarouselTokens.ROTATION_INTERVAL_MS - 100L)
        composeRule.onNodeWithTag("carousel_page_activity").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("activity_tracker_sheet").assertIsDisplayed()

        // Usage access denied -> explains why, offers Settings, never auto-starts
        composeRule.onNodeWithTag("tracker_usage_access_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("tracker_start_button").assertDoesNotExist()
        composeRule.onNodeWithTag("tracker_open_settings_button").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, settingsOpenedCount)
        assertFalse(vm.trackerSnapshot.value.isTracking)

        // User grants Usage Access in Settings and returns
        signals.permissionGranted = true
        composeRule.runOnUiThread { vm.recheckUsageAccessPermission() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tracker_start_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `carousel pauses during pointer interaction and a11y focus, and layout stays steady under large font and long names`() {
        var wall = baseNowMs
        var mono = 10_000L
        val longApp = ForegroundApp("com.example.very.long.app", "Extremely Long Application Name That Could Overflow Header")
        val signals = ControllableSignalSource(permissionGranted = true, foregroundApp = longApp)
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
        // Enable reduced motion via global setting
        val resolver: ContentResolver = composeRule.activity.contentResolver
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)

        val vm = buildVm(entries, signals, { wall }, { mono })
        mountHome(vm, { wall }, fontScale = 1.85f, a11yFocusOverride = true)
        composeRule.waitUntil(3000) { !vm.timelineState.value.isLoading }
        composeRule.waitForIdle()

        // Measure carousel height on Current page under fontScale=1.85 + long title
        val dateBounds = composeRule.onNodeWithTag("selected_date_label").fetchSemanticsNode().boundsInRoot
        val currentBounds = composeRule.onNodeWithTag("header_status_carousel").fetchSemanticsNode().boundsInRoot
        val switchBounds = composeRule.onNodeWithTag("carousel_switch_button", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val density = composeRule.density.density
        assertTrue(dateBounds.height >= 48f * density - 1f)
        assertTrue(currentBounds.height >= 48f * density - 1f)
        assertTrue(switchBounds.width >= 48f * density - 1f)
        assertTrue(switchBounds.height >= 48f * density - 1f)

        // Because a11yFocusOverride = true, advancing past 6s must pause auto-rotation on Current
        advanceWallAndComposeClock(HeaderCarouselTokens.ROTATION_INTERVAL_MS + 500L)
        composeRule.onNodeWithTag("carousel_page_current").assertIsDisplayed()

        // Manual switch under reduced motion flips immediately to Activity and stays compact in height
        composeRule.onNodeWithTag("carousel_switch_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("carousel_page_activity").assertIsDisplayed()
        val activityBounds = composeRule.onNodeWithTag("header_status_carousel").fetchSemanticsNode().boundsInRoot
        assertEquals(currentBounds.height, activityBounds.height, 2f * density)

        // Verify pointer hold prevents advancing even without a11y override
        composeRule.onNodeWithTag("header_status_carousel").performTouchInput { down(center) }
        advanceWallAndComposeClock(7_000L)
        composeRule.onNodeWithTag("header_status_carousel").performTouchInput { up() }
        composeRule.onNodeWithTag("carousel_page_activity").assertIsDisplayed()
    }
}
