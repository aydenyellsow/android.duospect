package com.example.tracker

import android.app.Application
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.api.DuospectApi
import com.example.data.api.UncertainNetworkTimeoutException
import com.example.data.auth.AuthExpiredException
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
import com.example.data.prefs.InMemoryTrackerDestinationPrefsStore
import com.example.data.prefs.SharedPreferencesTrackerDestinationPrefsStore
import com.example.data.repo.DuospectRepository
import com.example.data.tracker.ActivitySignalSource
import com.example.data.tracker.InMemoryActivityTrackerStore
import com.example.data.tracker.InMemoryIslandStateStore
import com.example.data.tracker.IslandSystemAccessChecker
import com.example.data.tracker.SignalBatch
import com.example.domain.CurrentProspectStatus
import com.example.domain.tracker.ActivityObservation
import com.example.domain.tracker.ForegroundApp
import com.example.ui.DuospectViewModel
import com.example.ui.components.ActivityTrackerSheetContent
import com.example.ui.components.DuospectIslandOverlaySurface
import com.example.ui.components.IslandExpandedPanel
import com.example.ui.theme.DuospectTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneOffset

private class SaveFlowTestSignalSource(
    var app: ForegroundApp? = ForegroundApp("org.mozilla.firefox", "Firefox")
) : ActivitySignalSource {
    override fun hasUsageAccess(): Boolean = true
    override fun observeCurrent(
        sinceWallMs: Long?,
        nowWallMs: Long,
        nowMonoMs: Long,
        lastKnownWallMs: Long?,
        lastKnownMonoMs: Long?,
        appInForeground: Boolean
    ): SignalBatch {
        return SignalBatch(
            hasUsageAccess = true,
            observations = listOf(ActivityObservation(nowWallMs, nowMonoMs, app)),
            latestEventWallMs = nowWallMs
        )
    }
}

private class SaveFlowTestSessionStore(initial: OAuthSession?) : SessionStore {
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

private class FakeSaveFlowApi(
    var currentUserId: String = "user-1",
    var spaces: List<Space> = listOf(
        Space("s1", "Work"),
        Space("s2", "Personal")
    ),
    var actionsBySpace: MutableMap<String, List<ActionItem>> = mutableMapOf(
        "s1" to listOf(
            ActionItem("a-min", "s1", "Focus Minutes", unit = "min"),
            ActionItem("a-count", "s1", "Pomodoros", unit = "count")
        ),
        "s2" to listOf(
            ActionItem("a-sec", "s2", "Screen Seconds", unit = "seconds")
        )
    ),
    val onCreateHook: (suspend (callIndex: Int, payload: JsonObject) -> EntryItem?)? = null
) : DuospectApi {
    val createdEntries = mutableListOf<EntryItem>()
    val createPayloads = mutableListOf<JsonObject>()
    var listEntriesCalls = 0
    private var seq = 0

    override suspend fun getProfile() = Profile(id = currentUserId, display_name = "Tester")
    override suspend fun listSpaces() = spaces
    override suspend fun getSpace(spaceId: String) = spaces.first { it.id == spaceId }
    override suspend fun createSpace(name: String) = Space("s-new", name)
    override suspend fun updateSpace(payload: JsonObject) = spaces.first()
    override suspend fun joinSpace(inviteCode: String) = spaces.first()
    override suspend fun leaveSpace(spaceId: String) = OperationSuccessResponse(true)
    override suspend fun listMembers(spaceId: String) = listOf(SpaceMember(currentUserId, "Tester"))
    override suspend fun listActions(spaceId: String) = actionsBySpace[spaceId].orEmpty()
    override suspend fun createAction(payload: JsonObject) = actionsBySpace.values.flatten().first()
    override suspend fun updateAction(payload: JsonObject) = actionsBySpace.values.flatten().first()
    override suspend fun deleteAction(actionId: String) = OperationSuccessResponse(true)

    override suspend fun listEntriesPage(
        spaceId: String,
        startIso: String,
        endIso: String,
        limit: Int,
        offset: Int
    ): List<EntryItem> {
        listEntriesCalls++
        if (offset > 0) return emptyList()
        val wStart = Instant.parse(startIso)
        val wEnd = Instant.parse(endIso)
        return createdEntries.filter { e ->
            if (e.space_id != spaceId) return@filter false
            val s = Instant.parse(e.start_time)
            val end = Instant.parse(e.end_time)
            !end.isBefore(wStart) && !s.isAfter(wEnd)
        }
    }

    override suspend fun createEntry(payload: JsonObject): EntryItem {
        val idx = createPayloads.size
        createPayloads.add(payload)
        onCreateHook?.invoke(idx, payload)?.let { return it }
        return buildAndStoreEntry(payload)
    }

    fun buildAndStoreEntry(payload: JsonObject): EntryItem {
        val item = EntryItem(
            id = "entry-${++seq}",
            space_id = payload["space_id"]!!.jsonPrimitive.content,
            action_id = payload["action_id"]!!.jsonPrimitive.content,
            created_by = currentUserId,
            mode = EntryMode.RETROSPECT,
            label = payload["label"]!!.jsonPrimitive.content,
            value = payload["value"]!!.jsonPrimitive.content.toDouble(),
            start_time = payload["start_time"]!!.jsonPrimitive.content,
            end_time = payload["end_time"]!!.jsonPrimitive.content,
            metadata = payload["metadata"]?.jsonObject ?: kotlinx.serialization.json.buildJsonObject {}
        )
        createdEntries.add(item)
        return item
    }

    override suspend fun updateEntry(payload: JsonObject): EntryItem = throw UnsupportedOperationException()
    override suspend fun deleteEntry(entryId: String) = DeleteEntryResponse(true, entryId)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ActivityRetrospectSaveFlowRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun awaitCondition(timeoutMs: Long = 3_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(15)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Condition not met within ${timeoutMs}ms", predicate())
    }

    private fun createControllerWithRun(
        appSegments: List<Pair<ForegroundApp, Long>>,
        startMs: Long = Instant.parse("2026-12-09T09:00:00Z").toEpochMilli()
    ): Pair<ActivityTrackerController, () -> Unit> {
        var wall = startMs
        var mono = 10_000L
        val signals = SaveFlowTestSignalSource(app = appSegments.firstOrNull()?.first)
        val controller = ActivityTrackerController(
            store = InMemoryActivityTrackerStore(),
            signalSource = signals,
            islandStore = InMemoryIslandStateStore(),
            systemAccessChecker = object : IslandSystemAccessChecker {
                override fun canDrawOverlays() = true
                override fun isScreenInteractiveAndUnlocked() = true
            },
            wallClockMs = { wall },
            monoClockMs = { mono }
        )
        val finishFn = {
            assertTrue(controller.startTracking())
            for ((idx, pair) in appSegments.withIndex()) {
                val (app, durMs) = pair
                signals.app = app
                if (idx > 0) {
                    controller.sampleNow()
                }
                val steps = (durMs / 1_000L).toInt().coerceAtLeast(1)
                val stepMs = durMs / steps
                repeat(steps) {
                    wall += stepMs
                    mono += stepMs
                    controller.sampleNow()
                }
            }
            controller.finishSession()
            Unit
        }
        return controller to finishFn
    }

    @Test
    fun `destination choice persists per account in SharedPreferences and handles invalid Space or Action inline`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefsStore = SharedPreferencesTrackerDestinationPrefsStore(app)
        var signedInUser = "account-alpha"
        val api = FakeSaveFlowApi(currentUserId = signedInUser)
        val repo = DuospectRepository(api)

        val (controller, runFn) = createControllerWithRun(
            listOf(ForegroundApp("org.mozilla.firefox", "Firefox") to 120_000L)
        )
        runFn()
        val run1Id = controller.snapshot.value.pendingReviews.single().runId

        val coordinator = ActivityRetrospectSaveCoordinator(
            repository = repo,
            trackerController = controller,
            destinationPrefsStore = prefsStore,
            isSignedInProvider = { true },
            accountKeyProvider = { signedInUser }
        )

        // Ensure loaded & save Run 1 under account-alpha in Work / Focus Minutes
        coordinator.ensureDestinationsLoaded()
        awaitCondition { coordinator.state.value.destinationPhase == DestinationLoadPhase.READY }
        // Non-time action should not appear in timeBasedActionsForSelectedSpace
        coordinator.selectSpace("s1")
        awaitCondition { coordinator.state.value.actionsBySpaceId.containsKey("s1") }
        assertEquals(listOf("a-min"), coordinator.state.value.timeBasedActionsForSelectedSpace.map { it.id })
        coordinator.selectAction("a-min")

        coordinator.savePendingRun(run1Id)
        awaitCondition { coordinator.state.value.savePhase == SaveExecutionPhase.SAVED }
        assertEquals("a-min", prefsStore.loadChoice("account-alpha")?.actionId)

        // Finish another run -> prefills s1 / a-min automatically for account-alpha
        runFn()
        val run2Id = controller.snapshot.value.pendingReviews.single().runId
        coordinator.ensureDestinationsLoaded(forceRefresh = true)
        awaitCondition { coordinator.state.value.selectedActionId == "a-min" }
        assertEquals("s1", coordinator.state.value.selectedSpaceId)

        // Switch to account-beta -> must NOT use alpha's selection!
        signedInUser = "account-beta"
        api.currentUserId = "account-beta"
        coordinator.syncAuthState(true, "account-beta")
        coordinator.ensureDestinationsLoaded(forceRefresh = true)
        awaitCondition { coordinator.state.value.destinationPhase == DestinationLoadPhase.READY }
        assertNull(coordinator.state.value.selectedSpaceId)
        assertNull(coordinator.state.value.selectedActionId)

        // Pick s2 / a-sec and save for beta
        coordinator.selectSpace("s2")
        awaitCondition { coordinator.state.value.actionsBySpaceId.containsKey("s2") }
        coordinator.selectAction("a-sec")
        coordinator.savePendingRun(run2Id)
        awaitCondition { coordinator.state.value.savePhase == SaveExecutionPhase.SAVED }
        assertEquals("s2", prefsStore.loadChoice("account-beta")?.spaceId)
        assertEquals("s1", prefsStore.loadChoice("account-alpha")?.spaceId)

        // Switch back to alpha with Run 3, and invalidate a-min (changed to count unit) -> keeps review & Space, prompts Action only
        runFn()
        signedInUser = "account-alpha"
        api.currentUserId = "account-alpha"
        api.actionsBySpace["s1"] = listOf(
            ActionItem("a-min", "s1", "Focus Count", unit = "count"),
            ActionItem("a-hr", "s1", "Focus Hours", unit = "hours")
        )
        coordinator.syncAuthState(true, "account-alpha")
        coordinator.ensureDestinationsLoaded(forceRefresh = true)
        awaitCondition { coordinator.state.value.actionsBySpaceId["s1"]?.any { it.id == "a-hr" } == true }
        assertEquals("s1", coordinator.state.value.selectedSpaceId)
        assertNull(coordinator.state.value.selectedActionId)
        assertNotNull(coordinator.state.value.savedChoiceNotice)
        assertEquals(1, controller.snapshot.value.pendingReviews.size)

        // Now remove s1 altogether -> clears Space & Action while preserving pending run review
        api.spaces = listOf(Space("s2", "Personal"))
        coordinator.notifySpacesOrActionsMutated()
        awaitCondition { coordinator.state.value.spaces.size == 1 }
        assertNull(coordinator.state.value.selectedSpaceId)
        assertNull(coordinator.state.value.selectedActionId)
        assertTrue(coordinator.state.value.savedChoiceNotice?.contains("Space") == true)
        assertEquals(1, controller.snapshot.value.pendingReviews.size)
    }

    @Test
    fun `save retries resume from checkpoint, reconcile uncertain timeouts without duplicates, and recover after auth expiry`() {
        val youtube = ForegroundApp("com.google.android.youtube", "YouTube")
        val firefox = ForegroundApp("org.mozilla.firefox", "Firefox")
        val (controller, runFn) = createControllerWithRun(
            listOf(
                firefox to 120_000L, // seg 0: 2 min
                youtube to 60_000L,  // seg 1: 1 min
                firefox to 60_000L   // seg 2: 1 min
            )
        )
        runFn()
        val runId = controller.snapshot.value.pendingReviews.single().runId

        var signedIn = true
        var failSecondWithTimeout = true
        var serverReceivedSeg1DespiteTimeout = true
        var throwAuthOnThird = true

        lateinit var api: FakeSaveFlowApi
        api = FakeSaveFlowApi(
            onCreateHook = { _, payload ->
                val label = payload["label"]?.jsonPrimitive?.content
                val value = payload["value"]?.jsonPrimitive?.content?.toDoubleOrNull()
                val startTime = payload["start_time"]?.jsonPrimitive?.content
                if (label == "YouTube" && failSecondWithTimeout) {
                    failSecondWithTimeout = false
                    if (serverReceivedSeg1DespiteTimeout) {
                        // Server persisted it before client socket timed out!
                        api.buildAndStoreEntry(payload)
                    }
                    throw UncertainNetworkTimeoutException("Socket timeout after write")
                }
                if (label == "Firefox" && value == 1.0 && startTime?.contains("09:03") == true && throwAuthOnThird) {
                    throwAuthOnThird = false
                    throw AuthExpiredException("Token expired")
                }
                null
            }
        )
        var authExpiredCallbacks = 0
        val coordinator = ActivityRetrospectSaveCoordinator(
            repository = DuospectRepository(api),
            trackerController = controller,
            destinationPrefsStore = InMemoryTrackerDestinationPrefsStore(),
            isSignedInProvider = { signedIn },
            accountKeyProvider = { "user-1" },
            onAuthExpired = {
                signedIn = false
                authExpiredCallbacks++
            }
        )
        coordinator.ensureDestinationsLoaded()
        awaitCondition { coordinator.state.value.destinationPhase == DestinationLoadPhase.READY }
        coordinator.selectSpace("s1")
        awaitCondition { coordinator.state.value.actionsBySpaceId.containsKey("s1") }
        coordinator.selectAction("a-min")

        // Attempt 1: seg 0 succeeds, seg 1 server creates + times out -> ERROR
        coordinator.savePendingRun(runId)
        awaitCondition { coordinator.state.value.savePhase == SaveExecutionPhase.ERROR }
        assertEquals(2, api.createdEntries.size) // seg 0 + seg 1 on server
        assertEquals(2, api.createPayloads.size)
        val afterFirstAttempt = controller.pendingReviewById(runId)!!
        assertEquals(1, afterFirstAttempt.confirmedSegmentCount)
        assertEquals(1, afterFirstAttempt.uncertainSegmentKeys.size)

        // Attempt 2: Retry -> skips confirmed seg 0, checks server for uncertain seg 1 (finds it, zero duplicate POST!), hits AuthExpired on seg 2
        val prevListCalls = api.listEntriesCalls
        coordinator.savePendingRun(runId)
        awaitCondition { coordinator.state.value.savePhase == SaveExecutionPhase.ERROR && authExpiredCallbacks == 1 }
        assertTrue(api.listEntriesCalls > prevListCalls)
        assertEquals(2, api.createdEntries.size) // STILL 2! Seg 1 was reconciled without duplicate POST
        val afterSecondAttempt = controller.pendingReviewById(runId)!!
        assertEquals(2, afterSecondAttempt.confirmedSegmentCount)
        assertEquals(1, afterSecondAttempt.uncertainSegmentKeys.size) // seg 2 marked uncertain prior to throw

        // Re-sign-in and Attempt 3: reconciles/creates seg 2 -> all 3 segments confirmed & Saved!
        signedIn = true
        coordinator.syncAuthState(true, "user-1")
        coordinator.ensureDestinationsLoaded()
        awaitCondition { coordinator.state.value.selectedActionId == "a-min" }
        coordinator.savePendingRun(runId)
        awaitCondition { coordinator.state.value.savePhase == SaveExecutionPhase.SAVED }
        assertEquals(3, api.createdEntries.size)
        assertEquals(0, controller.snapshot.value.pendingReviews.size)
        assertEquals(3, coordinator.state.value.lastSavedConfirmation?.savedCount)
    }

    @Test
    fun `single-flight guard prevents duplicate submissions while save is in flight and ViewModel refreshes timeline after save`() {
        val (controller, runFn) = createControllerWithRun(
            listOf(ForegroundApp("org.mozilla.firefox", "Firefox") to 60_000L)
        )
        runFn()
        val runId = controller.snapshot.value.pendingReviews.single().runId

        val gate = CompletableDeferred<Unit>()
        val api = FakeSaveFlowApi(
            onCreateHook = { _, _ ->
                gate.await()
                null
            }
        )
        val repo = DuospectRepository(api)
        val oauth = OAuthManager(
            httpClient = OkHttpClient(),
            sessionStore = SaveFlowTestSessionStore(
                OAuthSession("tok", "ref", (System.currentTimeMillis() / 1000L) + 3600L, "c1", "https://example.com/token", userId = "user-1")
            ),
            apiBaseUrl = "https://example.com",
            fallbackAuthBaseUrl = "https://example.com",
            redirectUri = "duospect://oauth/callback"
        )
        val vm = DuospectViewModel(
            oauthManager = oauth,
            repository = repo,
            clockNowMillis = { Instant.parse("2026-12-09T10:00:00Z").toEpochMilli() },
            zoneProvider = { ZoneOffset.UTC },
            spacePresentationStore = InMemorySpacePresentationStore(),
            trackerController = controller,
            destinationPrefsStore = InMemoryTrackerDestinationPrefsStore()
        )
        vm.openTrackerSheet()
        awaitCondition { vm.trackerSaveState.value.destinationPhase == DestinationLoadPhase.READY }
        vm.selectTrackerSaveSpace("s1")
        awaitCondition { vm.trackerSaveState.value.actionsBySpaceId.containsKey("s1") }
        vm.selectTrackerSaveAction("a-min")

        // Double tap save rapidly
        val callsBefore = api.listEntriesCalls
        vm.savePendingRunAsRetrospect(runId)
        awaitCondition { vm.trackerSaveState.value.savePhase == SaveExecutionPhase.SAVING }
        vm.savePendingRunAsRetrospect(runId)

        gate.complete(Unit)
        awaitCondition { vm.trackerSaveState.value.savePhase == SaveExecutionPhase.SAVED }
        assertEquals(1, api.createdEntries.size)

        // Verify ViewModel automatically refreshed timeline after save
        awaitCondition { api.listEntriesCalls > callsBefore }
    }

    @Test
    fun `Compose Island and Sheet review UI enforces finish, empty state, disabled saving, Retry, and Saved states`() {
        val youtube = ForegroundApp("com.google.android.youtube", "YouTube")
        val firefox = ForegroundApp("org.mozilla.firefox", "Firefox")
        var wall = Instant.parse("2026-12-09T09:00:00Z").toEpochMilli()
        var mono = 10_000L
        val signals = SaveFlowTestSignalSource(app = firefox)
        val controller = ActivityTrackerController(
            store = InMemoryActivityTrackerStore(),
            signalSource = signals,
            islandStore = InMemoryIslandStateStore(),
            systemAccessChecker = object : IslandSystemAccessChecker {
                override fun canDrawOverlays() = true
                override fun isScreenInteractiveAndUnlocked() = true
            },
            wallClockMs = { wall },
            monoClockMs = { mono }
        )
        assertTrue(controller.startTracking())
        repeat(120) {
            wall += 1_000L
            mono += 1_000L
            controller.sampleNow()
        }
        signals.app = youtube
        controller.sampleNow()
        repeat(60) {
            wall += 1_000L
            mono += 1_000L
            controller.sampleNow()
        }

        var shouldFailNext = true
        val api = FakeSaveFlowApi(
            onCreateHook = { _, _ ->
                if (shouldFailNext) {
                    shouldFailNext = false
                    throw IllegalStateException("Server 500")
                }
                null
            }
        )
        val coordinator = ActivityRetrospectSaveCoordinator(
            repository = DuospectRepository(api),
            trackerController = controller,
            destinationPrefsStore = InMemoryTrackerDestinationPrefsStore(),
            isSignedInProvider = { true },
            accountKeyProvider = { "user-1" }
        )

        composeRule.setContent {
            DuospectTheme {
                val snap by controller.snapshot.collectAsState()
                val saveUi by coordinator.state.collectAsState()
                DuospectIslandOverlaySurface(
                    prospectStatus = CurrentProspectStatus.Empty,
                    trackerSnapshot = snap,
                    expandedPanel = IslandExpandedPanel.TRACKER,
                    nowMillis = wall,
                    zoneId = ZoneOffset.UTC,
                    maxSafeWidth = androidx.compose.ui.unit.Dp(320f),
                    onExpandPanel = {},
                    onDismissExpanded = {},
                    onOpenTimelineDate = {},
                    onOpenTimelineEntry = { _, _ -> },
                    onOpenTimelineToday = {},
                    saveState = saveUi,
                    onTrackerDrawerOpened = { coordinator.ensureDestinationsLoaded() },
                    onSelectPendingRun = coordinator::selectPendingRun,
                    onSelectSaveSpace = coordinator::selectSpace,
                    onSelectSaveAction = coordinator::selectAction,
                    onSaveAsRetrospect = coordinator::savePendingRun,
                    onRetryLoadSaveDestinations = { coordinator.ensureDestinationsLoaded(forceRefresh = true) },
                    onRetryLoadSaveActions = coordinator::retryLoadActions,
                    onStartTracking = { controller.startTracking() },
                    onFinishSession = {
                        controller.finishSession()
                        coordinator.ensureDestinationsLoaded()
                    },
                    onOpenUsageAccessSettings = {},
                    onSnooze = {}
                )
            }
        }

        // Tap Finish session on Island -> transitions to review showing Firefox & YouTube and one Save button
        composeRule.onNodeWithTag("tracker_finish_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        awaitCondition { coordinator.state.value.destinationPhase == DestinationLoadPhase.READY }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("tracker_review_section").assertIsDisplayed()
        composeRule.onNodeWithText("Firefox").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("YouTube").performScrollTo().assertIsDisplayed()

        // Pick Work -> Focus Minutes inline
        composeRule.onNodeWithTag("tracker_space_selector").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tracker_space_option_s1").performScrollTo().performClick()
        awaitCondition { coordinator.state.value.actionsBySpaceId.containsKey("s1") }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tracker_action_selector").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tracker_action_option_a-min").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Click Save as Retrospect -> fails on first segment -> stays in review with Retry button
        composeRule.onNodeWithTag("tracker_save_retrospect_button")
            .performScrollTo()
            .assertTextContains("Save as Retrospect")
            .performClick()
        awaitCondition { coordinator.state.value.savePhase == SaveExecutionPhase.ERROR }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("tracker_save_error").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("tracker_save_retrospect_button")
            .performScrollTo()
            .assertTextContains("Retry")
            .performClick()

        // Retry succeeds -> shows Saved confirmation!
        awaitCondition { coordinator.state.value.savePhase == SaveExecutionPhase.SAVED }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tracker_saved_confirmation")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("Saved")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun `ActivityTrackerSheet shows empty session explanation without Save button when session has zero usage`() {
        val (controller, _) = createControllerWithRun(emptyList())
        assertTrue(controller.startTracking())
        controller.finishSession()
        val coordinator = ActivityRetrospectSaveCoordinator(
            repository = DuospectRepository(FakeSaveFlowApi()),
            trackerController = controller,
            destinationPrefsStore = InMemoryTrackerDestinationPrefsStore(),
            isSignedInProvider = { true },
            accountKeyProvider = { "user-1" }
        )

        composeRule.setContent {
            DuospectTheme {
                val snap by controller.snapshot.collectAsState()
                val saveUi by coordinator.state.collectAsState()
                ActivityTrackerSheetContent(
                    snapshot = snap,
                    saveState = saveUi,
                    onDismiss = {},
                    onStartTracking = { controller.startTracking() },
                    onFinishSession = { controller.finishSession() },
                    onOpenUsageAccessSettings = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tracker_empty_review_text").assertIsDisplayed()
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("tracker_save_retrospect_button").fetchSemanticsNodes().size
        )
    }

    @Test
    fun `Compose Save button disables immediately while save request is in flight`() {
        val (controller, runFn) = createControllerWithRun(
            listOf(ForegroundApp("org.mozilla.firefox", "Firefox") to 60_000L)
        )
        runFn()

        val inFlightGate = CompletableDeferred<Unit>()
        val api = FakeSaveFlowApi(
            onCreateHook = { _, _ ->
                inFlightGate.await()
                null
            }
        )
        val coordinator = ActivityRetrospectSaveCoordinator(
            repository = DuospectRepository(api),
            trackerController = controller,
            destinationPrefsStore = InMemoryTrackerDestinationPrefsStore(),
            isSignedInProvider = { true },
            accountKeyProvider = { "user-1" }
        )
        coordinator.ensureDestinationsLoaded()
        awaitCondition { coordinator.state.value.destinationPhase == DestinationLoadPhase.READY }
        coordinator.selectSpace("s1")
        awaitCondition { coordinator.state.value.actionsBySpaceId.containsKey("s1") }
        coordinator.selectAction("a-min")

        composeRule.setContent {
            DuospectTheme {
                val snap by controller.snapshot.collectAsState()
                val saveUi by coordinator.state.collectAsState()
                ActivityTrackerSheetContent(
                    snapshot = snap,
                    saveState = saveUi,
                    onDismiss = {},
                    onStartTracking = {},
                    onFinishSession = {},
                    onSaveAsRetrospect = coordinator::savePendingRun,
                    onOpenUsageAccessSettings = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tracker_save_retrospect_button").performClick()
        awaitCondition { coordinator.state.value.savePhase == SaveExecutionPhase.SAVING }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tracker_save_retrospect_button").assertIsNotEnabled()

        inFlightGate.complete(Unit)
        awaitCondition { coordinator.state.value.savePhase == SaveExecutionPhase.SAVED }
    }
}
