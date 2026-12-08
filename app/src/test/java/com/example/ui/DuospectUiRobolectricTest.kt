package com.example.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.example.data.api.ApiHttpException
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
import com.example.data.model.Profile
import com.example.data.model.Space
import com.example.data.repo.DuospectRepository
import com.example.domain.TimelineCoordinateMath
import com.example.domain.TimelineEngine
import com.example.ui.components.EntryBottomSheets
import com.example.ui.screens.SignInScreen
import com.example.ui.screens.TimelineScreen
import com.example.ui.theme.DuospectTheme
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

private class InMemorySessionStore(initial: OAuthSession? = null) : SessionStore {
    private var s = initial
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

private class FakeDuospectApi : DuospectApi {
    var spaces: List<Space> = listOf(
        Space(id = "s1", name = "Personal"),
        Space(id = "s2", name = "Partner")
    )
    var actionsBySpace: Map<String, List<ActionItem>> = mapOf(
        "s1" to listOf(ActionItem(id = "a1", space_id = "s1", name = "Running", unit = "km")),
        "s2" to emptyList()
    )
    var failActionSpaces: Set<String> = emptySet()
    var entriesBySpace: MutableMap<String, MutableList<EntryItem>> = mutableMapOf(
        "s1" to mutableListOf(
            EntryItem(
                id = "e1",
                space_id = "s1",
                action_id = "a1",
                created_by = "u1",
                mode = EntryMode.RETROSPECT,
                label = "Morning Run",
                value = 5.0,
                start_time = "2026-12-07T08:00:00Z",
                end_time = "2026-12-07T08:45:00Z",
                action_name = "Running",
                action_unit = "km",
                created_by_name = "Me"
            )
        ),
        "s2" to mutableListOf(
            EntryItem(
                id = "e2",
                space_id = "s2",
                action_id = "a2",
                created_by = "u2",
                mode = EntryMode.PROSPECT,
                label = "Dinner Plan",
                value = 1.0,
                start_time = "2026-12-07T08:15:00Z",
                end_time = "2026-12-07T09:00:00Z",
                action_name = "Meals",
                created_by_name = "Partner"
            )
        )
    )
    var failSaveMessage: String? = null
    var delayForDateIso: Pair<String, Long>? = null

    override suspend fun getProfile() = Profile(id = "u1", display_name = "Alex")
    override suspend fun listSpaces() = spaces
    override suspend fun listActions(spaceId: String): List<ActionItem> {
        if (spaceId in failActionSpaces) {
            throw ApiHttpException(500, "Failed to load actions for $spaceId")
        }
        return actionsBySpace[spaceId].orEmpty()
    }

    override suspend fun listEntriesPage(
        spaceId: String,
        startIso: String,
        endIso: String,
        limit: Int,
        offset: Int
    ): List<EntryItem> {
        delayForDateIso?.let { (prefix, ms) ->
            if (startIso.startsWith(prefix)) delay(ms)
        }
        val wStart = Instant.parse(startIso)
        val wEnd = Instant.parse(endIso)
        val matching = entriesBySpace[spaceId].orEmpty().filter { item ->
            val s = Instant.parse(item.start_time)
            val e = Instant.parse(item.end_time)
            !e.isBefore(wStart) && !s.isAfter(wEnd)
        }
        if (offset >= matching.size) return emptyList()
        return matching.subList(offset, minOf(matching.size, offset + limit))
    }

    override suspend fun createEntry(payload: JsonObject): EntryItem {
        failSaveMessage?.let { throw ApiHttpException(400, it) }
        return EntryItem(
            id = "e-new",
            space_id = "s1",
            action_id = "a1",
            created_by = "u1",
            mode = EntryMode.RETROSPECT,
            label = "Saved",
            value = 1.0,
            start_time = "2026-12-07T10:00:00Z",
            end_time = "2026-12-07T10:30:00Z"
        )
    }

    override suspend fun updateEntry(payload: JsonObject): EntryItem {
        failSaveMessage?.let { throw ApiHttpException(400, it) }
        val targetId = payload["entry_id"]?.jsonPrimitive?.content ?: return entriesBySpace.getValue("s1").first()
        val newStart = payload["start_time"]?.jsonPrimitive?.content
        val newEnd = payload["end_time"]?.jsonPrimitive?.content
        for ((_, list) in entriesBySpace) {
            val idx = list.indexOfFirst { it.id == targetId }
            if (idx >= 0) {
                val updated = list[idx].copy(
                    start_time = newStart ?: list[idx].start_time,
                    end_time = newEnd ?: list[idx].end_time
                )
                list[idx] = updated
                return updated
            }
        }
        return entriesBySpace.getValue("s1").first()
    }

    override suspend fun deleteEntry(entryId: String) = DeleteEntryResponse(success = true, id = entryId)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h915dp-420dpi")
class DuospectUiRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun createViewModel(
        fakeApi: FakeDuospectApi,
        nowIso: String = "2026-12-07T08:30:00Z",
        maxRetainedChunks: Int = DuospectRepository.DEFAULT_MAX_RETAINED_CHUNKS
    ): DuospectViewModel {
        val store = InMemorySessionStore(
            OAuthSession(
                accessToken = "tok",
                refreshToken = "ref",
                expiresAtEpochSec = (System.currentTimeMillis() / 1000L) + 3600L,
                clientId = "c1",
                tokenEndpoint = "https://example.com/token",
                userId = "u1"
            )
        )
        val oauth = OAuthManager(
            httpClient = OkHttpClient(),
            sessionStore = store,
            apiBaseUrl = "https://example.com",
            fallbackAuthBaseUrl = "https://example.com",
            redirectUri = "duospect://oauth/callback"
        )
        val nowMs = Instant.parse(nowIso).toEpochMilli()
        return DuospectViewModel(
            oauthManager = oauth,
            repository = DuospectRepository(fakeApi, maxRetainedChunks = maxRetainedChunks),
            clockNowMillis = { nowMs },
            zoneProvider = { ZoneId.of("UTC") }
        )
    }

    @Test
    fun `renders sign in cancellation error clearly`() {
        composeRule.setContent {
            DuospectTheme {
                SignInScreen(
                    isSigningIn = false,
                    errorMessage = "Sign-in was cancelled before returning to Duospect.",
                    onSignInClick = {},
                    onDismissError = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sign_in_error_card").assertIsDisplayed()
        composeRule.onNodeWithTag("sign_in_button").assertIsDisplayed()
    }

    @Test
    fun `continuous timeline displays spaces, simplified UI, accessible entries, and creator-only delete`() {
        val api = FakeDuospectApi()
        val vm = createViewModel(api, nowIso = "2026-12-07T08:30:00Z")
        val nowMs = Instant.parse("2026-12-07T08:30:00Z").toEpochMilli()

        composeRule.setContent {
            DuospectTheme {
                Box(modifier = Modifier.size(411.dp, 915.dp)) {
                    val timeline by vm.timelineState.collectAsState()
                    val viewport by vm.viewportState.collectAsState()
                    val sheet by vm.sheetState.collectAsState()
                    TimelineScreen(
                        state = timeline,
                        viewportState = viewport,
                        profile = Profile(id = "u1", display_name = "Alex"),
                        nowMillisProvider = { nowMs },
                        onViewportMeasured = vm::onViewportMeasured,
                        onViewportGestureUpdate = vm::onViewportGestureUpdate,
                        onJumpToNow = vm::jumpToNow,
                        onZoomByFactor = vm::zoomByFactor,
                        onScrollByViewportFraction = vm::scrollByViewportFraction,
                        onRefresh = { vm.refreshTimeline(true) },
                        onNewEntryClick = vm::openNewEntrySheet,
                        onEntryClick = vm::openEntryDetail,
                        onAmbiguousCandidatesClick = vm::openCandidatePicker,
                        onSignOut = vm::signOut,
                        onDismissNotice = vm::dismissNotice
                    )
                    EntryBottomSheets(
                        sheetState = sheet,
                        spaces = timeline.spaces,
                        currentUserId = "u1",
                        zoneId = timeline.zoneId,
                        onDismiss = vm::closeSheet,
                        onCandidateSelected = vm::openEntryDetail,
                        onEditRequested = vm::openEditFromDetail,
                        onDeleteConfirmed = vm::deleteEntry,
                        onSpaceSelected = vm::onFormSpaceSelected,
                        onRetryActions = vm::retryLoadActions,
                        onUpdateForm = vm::updateForm,
                        onSubmitForm = vm::submitForm
                    )
                }
            }
        }

        composeRule.waitUntil(timeoutMillis = 3000) {
            vm.timelineState.value.records.size == 2
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("header_empty_band").assertExists()
        composeRule.onNodeWithTag("selected_date_label").assertIsDisplayed()
        composeRule.onNodeWithTag("prev_day_button").assertDoesNotExist()
        composeRule.onNodeWithTag("next_day_button").assertDoesNotExist()
        composeRule.onNodeWithTag("horizontal_overflow_cue").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("New entry").assertIsDisplayed()
        composeRule.onNodeWithTag("account_button").assertIsDisplayed()

        composeRule.onNodeWithTag("timeline_entry_e1").assertIsDisplayed()
        composeRule.onNodeWithTag("timeline_entry_e2").assertIsDisplayed()
        composeRule.onNodeWithTag("timeline_entry_e2").assert(
            SemanticsMatcher("contains Prospect and Partner") { node ->
                val desc = node.config[SemanticsProperties.ContentDescription].joinToString(" ")
                desc.contains("Prospect") && desc.contains("Partner")
            }
        )

        composeRule.onNodeWithTag("timeline_entry_e1").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("edit_entry_button").assertIsDisplayed()
        composeRule.onNodeWithTag("delete_entry_button").assertIsDisplayed()
        vm.closeSheet()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("timeline_entry_e2").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("edit_entry_button").assertIsDisplayed()
        composeRule.onNodeWithTag("delete_entry_button").assertDoesNotExist()
        vm.closeSheet()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("account_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("zoom_in_button").assertIsDisplayed()
        composeRule.onNodeWithTag("zoom_out_button").assertIsDisplayed()
        composeRule.onNodeWithTag("sign_out_button").assertIsDisplayed()
    }

    @Test
    fun `six-entry fixture fits phone width, selects Save idea directly, and edits to 17_47-17_48 keeping viewport anchored`() {
        val sixEntries = mutableListOf(
            EntryItem("focus", "s1", "a1", "u1", EntryMode.RETROSPECT, "Focus block", 60.0, "2026-12-07T17:00:00Z", "2026-12-07T18:00:00Z"),
            EntryItem("read", "s1", "a1", "u1", EntryMode.RETROSPECT, "Read notes", 5.0, "2026-12-07T17:10:00Z", "2026-12-07T17:15:00Z"),
            EntryItem("write", "s1", "a1", "u1", EntryMode.RETROSPECT, "Write draft", 5.0, "2026-12-07T17:15:00Z", "2026-12-07T17:20:00Z"),
            EntryItem("design", "s2", "a1", "u1", EntryMode.PROSPECT, "Design review", 20.0, "2026-12-07T17:30:00Z", "2026-12-07T17:50:00Z"),
            EntryItem("call", "s1", "a1", "u1", EntryMode.RETROSPECT, "Quick call", 5.0, "2026-12-07T17:30:00Z", "2026-12-07T17:35:00Z"),
            EntryItem("save", "s2", "a1", "u1", EntryMode.PROSPECT, "Save idea", 1.0, "2026-12-07T17:32:00Z", "2026-12-07T17:33:00Z")
        )
        val api = FakeDuospectApi().apply {
            spaces = listOf(Space("s1", "Personal"), Space("s2", "Work"))
            entriesBySpace = mutableMapOf("s1" to sixEntries.filter { it.space_id == "s1" }.toMutableList(), "s2" to sixEntries.filter { it.space_id == "s2" }.toMutableList())
        }
        val nowMs = Instant.parse("2026-12-07T17:00:00Z").toEpochMilli()
        val vm = createViewModel(api, nowIso = "2026-12-07T17:00:00Z")

        composeRule.setContent {
            DuospectTheme {
                Box(modifier = Modifier.size(411.dp, 915.dp)) {
                    val timeline by vm.timelineState.collectAsState()
                    val viewport by vm.viewportState.collectAsState()
                    val sheet by vm.sheetState.collectAsState()
                    TimelineScreen(
                        state = timeline,
                        viewportState = viewport,
                        profile = Profile(id = "u1", display_name = "Alex"),
                        nowMillisProvider = { nowMs },
                        onViewportMeasured = vm::onViewportMeasured,
                        onViewportGestureUpdate = vm::onViewportGestureUpdate,
                        onJumpToNow = vm::jumpToNow,
                        onZoomByFactor = vm::zoomByFactor,
                        onScrollByViewportFraction = vm::scrollByViewportFraction,
                        onRefresh = { vm.refreshTimeline(true) },
                        onNewEntryClick = vm::openNewEntrySheet,
                        onEntryClick = vm::openEntryDetail,
                        onAmbiguousCandidatesClick = vm::openCandidatePicker,
                        onSignOut = vm::signOut,
                        onDismissNotice = vm::dismissNotice
                    )
                    EntryBottomSheets(
                        sheetState = sheet,
                        spaces = timeline.spaces,
                        currentUserId = "u1",
                        zoneId = timeline.zoneId,
                        onDismiss = vm::closeSheet,
                        onCandidateSelected = vm::openEntryDetail,
                        onEditRequested = vm::openEditFromDetail,
                        onDeleteConfirmed = vm::deleteEntry,
                        onSpaceSelected = vm::onFormSpaceSelected,
                        onRetryActions = vm::retryLoadActions,
                        onUpdateForm = vm::updateForm,
                        onSubmitForm = vm::submitForm
                    )
                }
            }
        }

        composeRule.waitUntil(timeoutMillis = 3000) {
            vm.timelineState.value.records.size == 6
        }
        composeRule.waitForIdle()

        // All 6 entries are directly displayed (no candidate picker, no horizontal overflow cue)
        listOf("focus", "read", "write", "design", "call", "save").forEach { id ->
            composeRule.onNodeWithTag("timeline_entry_$id").assertIsDisplayed()
        }
        composeRule.onNodeWithTag("candidate_picker_sheet").assertDoesNotExist()
        composeRule.onNodeWithTag("horizontal_overflow_cue").assertDoesNotExist()

        // Record anchored viewport before tapping Save idea
        val anchoredTopMs = vm.viewportState.value.topTimeMs
        val anchoredDpPerSec = vm.viewportState.value.dpPerSecond

        // Tap Save idea directly via its real bounds center on the canvas
        val canvasBounds = composeRule.onNodeWithTag("timeline_canvas").fetchSemanticsNode().boundsInRoot
        val saveBounds = composeRule.onNodeWithTag("timeline_entry_save").fetchSemanticsNode().boundsInRoot
        composeRule.onNodeWithTag("timeline_canvas").performTouchInput {
            click(Offset(saveBounds.center.x - canvasBounds.left, saveBounds.center.y - canvasBounds.top))
        }
        composeRule.waitForIdle()

        // Should open Detail sheet directly for Save idea with exact duration 1m
        composeRule.onNodeWithText("Save idea").assertIsDisplayed()
        composeRule.onNodeWithText("1m").assertIsDisplayed()
        composeRule.onNodeWithTag("edit_entry_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(timeoutMillis = 3000) {
            vm.sheetState.value is EntrySheetState.Form
        }
        composeRule.waitForIdle()

        // Edit Save idea to 17:47-17:48 through form state and submit
        vm.updateForm {
            it.copy(
                startInstant = Instant.parse("2026-12-07T17:47:00Z"),
                endInstant = Instant.parse("2026-12-07T17:48:00Z")
            )
        }
        composeRule.onNodeWithTag("save_entry_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(timeoutMillis = 3000) {
            vm.sheetState.value is EntrySheetState.Closed &&
                vm.timelineState.value.records.firstOrNull { it.spaceEntry.entry.id == "save" }?.startMs ==
                Instant.parse("2026-12-07T17:47:00Z").toEpochMilli()
        }
        composeRule.waitForIdle()

        // Viewport remains anchored after edit
        assertEquals(anchoredTopMs, vm.viewportState.value.topTimeMs)
        assertEquals(anchoredDpPerSec, vm.viewportState.value.dpPerSecond, 1e-6)
        composeRule.onNodeWithTag("timeline_entry_save").assertIsDisplayed()
    }

    @Test
    fun `dense timeline on narrow screen renders every entry individually and uses candidate picker only for ambiguous taps`() {
        val dense = mutableListOf<EntryItem>()
        dense.add(EntryItem("long-2h", "s1", "a1", "u1", EntryMode.PROSPECT, "Deep Work", 120.0, "2026-12-07T16:32:00Z", "2026-12-07T18:32:00Z"))
        // Consecutive 5-second sessions
        dense.add(EntryItem("c-1", "s1", "a1", "u1", EntryMode.RETROSPECT, "Burst A", 5.0, "2026-12-07T16:45:00Z", "2026-12-07T16:45:05Z"))
        dense.add(EntryItem("c-2", "s1", "a1", "u1", EntryMode.RETROSPECT, "Burst B", 5.0, "2026-12-07T16:45:05Z", "2026-12-07T16:45:10Z"))
        dense.add(EntryItem("c-3", "s1", "a1", "u1", EntryMode.RETROSPECT, "Burst C", 5.0, "2026-12-07T16:45:10Z", "2026-12-07T16:45:15Z"))
        // Simultaneous zero-duration + parallel 12s sessions exceeding old group-card threshold
        for (i in 1..6) {
            dense.add(EntryItem("z-$i", "s1", "a1", "u1", EntryMode.RETROSPECT, "Zero Ping $i", 0.0, "2026-12-07T17:00:00Z", "2026-12-07T17:00:00Z"))
        }
        for (i in 1..6) {
            dense.add(EntryItem("s-$i", "s1", "a1", "u1", EntryMode.PROSPECT, "Parallel Session $i", 1.0, "2026-12-07T17:00:00Z", "2026-12-07T17:00:12Z"))
        }
        val api = FakeDuospectApi().apply {
            spaces = listOf(Space("s1", "Personal"))
            entriesBySpace = mutableMapOf("s1" to dense)
        }
        val nowMs = Instant.parse("2026-12-07T17:00:00Z").toEpochMilli()
        val vm = createViewModel(api, nowIso = "2026-12-07T17:00:00Z")

        composeRule.setContent {
            DuospectTheme {
                // Narrow phone viewport (360dp x 800dp)
                Box(modifier = Modifier.size(360.dp, 800.dp)) {
                    val timeline by vm.timelineState.collectAsState()
                    val viewport by vm.viewportState.collectAsState()
                    val sheet by vm.sheetState.collectAsState()
                    TimelineScreen(
                        state = timeline,
                        viewportState = viewport,
                        profile = Profile(id = "u1", display_name = "Alex"),
                        nowMillisProvider = { nowMs },
                        onViewportMeasured = vm::onViewportMeasured,
                        onViewportGestureUpdate = vm::onViewportGestureUpdate,
                        onJumpToNow = vm::jumpToNow,
                        onZoomByFactor = vm::zoomByFactor,
                        onScrollByViewportFraction = vm::scrollByViewportFraction,
                        onRefresh = { vm.refreshTimeline(true) },
                        onNewEntryClick = vm::openNewEntrySheet,
                        onEntryClick = vm::openEntryDetail,
                        onAmbiguousCandidatesClick = vm::openCandidatePicker,
                        onSignOut = vm::signOut,
                        onDismissNotice = vm::dismissNotice
                    )
                    EntryBottomSheets(
                        sheetState = sheet,
                        spaces = timeline.spaces,
                        currentUserId = "u1",
                        zoneId = timeline.zoneId,
                        onDismiss = vm::closeSheet,
                        onCandidateSelected = vm::openEntryDetail,
                        onEditRequested = vm::openEditFromDetail,
                        onDeleteConfirmed = vm::deleteEntry,
                        onSpaceSelected = vm::onFormSpaceSelected,
                        onRetryActions = vm::retryLoadActions,
                        onUpdateForm = vm::updateForm,
                        onSubmitForm = vm::submitForm
                    )
                }
            }
        }

        composeRule.waitUntil(timeoutMillis = 3000) {
            vm.timelineState.value.records.size == 16
        }
        composeRule.waitForIdle()

        // Zero collapsed group cards exist
        assertEquals(
            0,
            composeRule.onAllNodes(
                SemanticsMatcher("old group card") { node ->
                    node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("timeline_cluster_") == true
                }
            ).fetchSemanticsNodes().size
        )

        // Every entry (Prospect, 5s consecutive, zero-duration, parallel) is individually represented in TalkBack semantics
        composeRule.onNodeWithTag("timeline_entry_long-2h").assertIsDisplayed()
        listOf("c-1", "c-2", "c-3").forEach { id ->
            composeRule.onNodeWithTag("timeline_entry_$id").assertExists()
        }
        for (i in 1..6) {
            composeRule.onNodeWithTag("timeline_entry_z-$i").assertExists()
            composeRule.onNodeWithTag("timeline_entry_s-$i").assertExists()
        }

        // Direct TalkBack/semantics selection on a zero-duration entry opens details with 0s (instant)
        composeRule.onNodeWithTag("timeline_entry_z-1").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Zero Ping 1").assertIsDisplayed()
        composeRule.onNodeWithText("0s (instant)").assertIsDisplayed()
        vm.closeSheet()
        composeRule.waitForIdle()

        // Direct canvas tap on Deep Work's visible bounds opens Deep Work directly
        val density = 420f / 160f // 2.625f
        val vp = vm.viewportState.value
        val pxPerMs = (vp.dpPerSecond * density) / 1000.0
        val canvasBounds = composeRule.onNodeWithTag("timeline_canvas").fetchSemanticsNode().boundsInRoot
        val rulerW = 54f * density
        val laneAreaW = canvasBounds.width - rulerW
        val cardGapPx = 2f * density
        val minCardH = 20f * density
        val layout = TimelineEngine.layoutVisualTimeline(vm.timelineState.value.records, pxPerMs, minCardH)
        val byId = layout.entries.associateBy { it.record.spaceEntry.entry.id }
        val longRect = TimelineEngine.computeCardRect(byId.getValue("long-2h"), rulerW, laneAreaW, cardGapPx, vp.topTimeMs, pxPerMs)
        val y1638 = TimelineCoordinateMath.timeToY(Instant.parse("2026-12-07T16:38:00Z").toEpochMilli(), vp.topTimeMs, pxPerMs)
        composeRule.onNodeWithTag("timeline_canvas").performTouchInput {
            click(Offset((longRect.left + longRect.right) / 2f, y1638))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Deep Work").assertIsDisplayed()
        vm.closeSheet()
        composeRule.waitForIdle()

        // Tap in the gap between s-3 and s-4 -> opens CandidatePicker listing ONLY nearby plausible candidates
        val s3Rect = TimelineEngine.computeCardRect(byId.getValue("s-3"), rulerW, laneAreaW, cardGapPx, vp.topTimeMs, pxPerMs)
        val s4Rect = TimelineEngine.computeCardRect(byId.getValue("s-4"), rulerW, laneAreaW, cardGapPx, vp.topTimeMs, pxPerMs)
        composeRule.onNodeWithTag("timeline_canvas").performTouchInput {
            click(Offset((s3Rect.right + s4Rect.left) / 2f, (s3Rect.top + s3Rect.bottom) / 2f))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("candidate_picker_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("candidate_item_s-3").assertExists()
        composeRule.onNodeWithTag("candidate_item_s-4").assertExists()
        composeRule.onNodeWithTag("candidate_item_c-1").assertDoesNotExist()
        composeRule.onNodeWithTag("candidate_item_long-2h").assertDoesNotExist()

        composeRule.onNodeWithTag("candidate_item_s-3").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Parallel Session 3").assertIsDisplayed()
    }

    @Test
    fun `midnight crossing updates sticky header date smoothly in both directions`() {
        val api = FakeDuospectApi().apply {
            entriesBySpace["s1"]?.add(
                EntryItem("ov", "s1", "a1", "u1", EntryMode.PROSPECT, "Overnight", 1.0, "2026-12-07T23:30:00Z", "2026-12-08T01:30:00Z")
            )
        }
        val nowMs = Instant.parse("2026-12-07T23:45:00Z").toEpochMilli()
        val vm = createViewModel(api, nowIso = "2026-12-07T23:45:00Z")

        composeRule.setContent {
            DuospectTheme {
                Box(modifier = Modifier.size(411.dp, 915.dp)) {
                    val timeline by vm.timelineState.collectAsState()
                    val viewport by vm.viewportState.collectAsState()
                    TimelineScreen(
                        state = timeline,
                        viewportState = viewport,
                        profile = Profile(id = "u1", display_name = "Alex"),
                        nowMillisProvider = { nowMs },
                        onViewportMeasured = vm::onViewportMeasured,
                        onViewportGestureUpdate = vm::onViewportGestureUpdate,
                        onJumpToNow = vm::jumpToNow,
                        onZoomByFactor = vm::zoomByFactor,
                        onScrollByViewportFraction = vm::scrollByViewportFraction,
                        onRefresh = { vm.refreshTimeline(true) },
                        onNewEntryClick = vm::openNewEntrySheet,
                        onEntryClick = vm::openEntryDetail,
                        onAmbiguousCandidatesClick = vm::openCandidatePicker,
                        onSignOut = vm::signOut,
                        onDismissNotice = vm::dismissNotice
                    )
                }
            }
        }

        composeRule.waitUntil(timeoutMillis = 3000) {
            !vm.timelineState.value.isLoading
        }
        composeRule.waitForIdle()

        val dec7Late = Instant.parse("2026-12-07T23:45:00Z").toEpochMilli()
        val dec8Early = Instant.parse("2026-12-08T00:15:00Z").toEpochMilli()

        vm.onViewportGestureUpdate(dec7Late, vm.viewportState.value.dpPerSecond, false)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("selected_date_label").assertTextContains("Dec 7", substring = true)

        // Forward across midnight -> Dec 8
        vm.onViewportGestureUpdate(dec8Early, vm.viewportState.value.dpPerSecond, false)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("selected_date_label").assertTextContains("Dec 8", substring = true)

        // Backward across midnight -> Dec 7
        vm.onViewportGestureUpdate(dec7Late, vm.viewportState.value.dpPerSecond, false)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("selected_date_label").assertTextContains("Dec 7", substring = true)

        // Zoom bounds hold in [5.5h, 11h]
        val vpHeight = vm.viewportState.value.viewportHeightDp
        vm.zoomByFactor(4.0, 0.5f)
        assertEquals(TimelineCoordinateMath.maxDpPerSecond(vpHeight), vm.viewportState.value.dpPerSecond, 1e-6)
        vm.zoomByFactor(0.1, 0.5f)
        assertEquals(TimelineCoordinateMath.minDpPerSecond(vpHeight), vm.viewportState.value.dpPerSecond, 1e-6)
    }

    @Test
    fun `form distinguishes zero actions vs action load error and preserves values on save error`() {
        val api = FakeDuospectApi().apply {
            failActionSpaces = setOf("s2")
            failSaveMessage = "Server rejected entry"
        }
        val vm = createViewModel(api)

        composeRule.waitUntil(timeoutMillis = 3000) {
            vm.timelineState.value.spaces.size == 2
        }

        vm.openNewEntrySheet()
        vm.onFormSpaceSelected("s2")
        composeRule.waitUntil(timeoutMillis = 3000) {
            (vm.sheetState.value as? EntrySheetState.Form)?.form?.actionsState is ActionsLoadState.Error
        }

        api.failActionSpaces = emptySet()
        vm.retryLoadActions()
        composeRule.waitUntil(timeoutMillis = 3000) {
            val st = (vm.sheetState.value as? EntrySheetState.Form)?.form?.actionsState
            st is ActionsLoadState.Loaded && st.actions.isEmpty()
        }

        vm.onFormSpaceSelected("s1")
        composeRule.waitUntil(timeoutMillis = 3000) {
            val st = (vm.sheetState.value as? EntrySheetState.Form)?.form?.actionsState
            st is ActionsLoadState.Loaded && st.actions.isNotEmpty()
        }
        vm.updateForm { it.copy(labelText = "Evening Tempo") }
        vm.submitForm()
        composeRule.waitUntil(timeoutMillis = 3000) {
            (vm.sheetState.value as? EntrySheetState.Form)?.form?.submitError != null
        }
        val preserved = (vm.sheetState.value as EntrySheetState.Form).form
        assertEquals("Evening Tempo", preserved.labelText)
        assertEquals("Server rejected entry", preserved.submitError)
    }

    @Test
    fun `stale responses arriving after fast viewport movement do not override active window`() {
        val api = FakeDuospectApi().apply {
            entriesBySpace = mutableMapOf(
                "s1" to mutableListOf(
                    EntryItem(
                        id = "e-dec06-stale",
                        space_id = "s1",
                        action_id = "a1",
                        created_by = "u1",
                        mode = EntryMode.RETROSPECT,
                        label = "Stale Dec 6",
                        value = 1.0,
                        start_time = "2026-12-06T12:00:00Z",
                        end_time = "2026-12-06T13:00:00Z"
                    )
                ),
                "s2" to mutableListOf()
            )
            delayForDateIso = "2026-12-06" to 450L
        }
        val vm = createViewModel(api, nowIso = "2026-12-07T12:00:00Z", maxRetainedChunks = 3)
        composeRule.waitUntil(timeoutMillis = 3000) {
            !vm.timelineState.value.isLoading
        }

        val dec6Top = Instant.parse("2026-12-06T11:00:00Z").toEpochMilli()
        val dec16Top = Instant.parse("2026-12-16T11:00:00Z").toEpochMilli()
        val scale = vm.viewportState.value.dpPerSecond

        vm.onViewportGestureUpdate(dec6Top, scale, isGestureActive = false)
        vm.onViewportGestureUpdate(dec16Top, scale, isGestureActive = false)

        composeRule.waitUntil(timeoutMillis = 3000) {
            !vm.timelineState.value.isLoading && vm.viewportState.value.topTimeMs == dec16Top
        }
        Thread.sleep(550)
        composeRule.waitForIdle()

        assertEquals(dec16Top, vm.viewportState.value.topTimeMs)
        assertTrue(vm.timelineState.value.records.none { it.spaceEntry.entry.id == "e-dec06-stale" })
    }
}
