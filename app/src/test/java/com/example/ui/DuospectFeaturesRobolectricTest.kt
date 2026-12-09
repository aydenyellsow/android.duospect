package com.example.ui

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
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
import com.example.domain.DailyGradientStop
import com.example.domain.DailySummaryEngine
import com.example.domain.DailySummaryState
import com.example.domain.SpaceColorPalette
import com.example.domain.SpaceDisplayMode
import com.example.domain.TimelineCoordinateMath
import com.example.domain.TimelineEngine
import com.example.domain.TimelineTraceCounters
import com.example.ui.components.DuospectHeaderTokens
import com.example.ui.components.EntryBottomSheets
import com.example.ui.components.SearchEntriesSheet
import com.example.ui.components.TimelineHeaderScrollState
import com.example.ui.components.resolveScrollMorphedStops
import com.example.ui.screens.TimelineScreen
import com.example.ui.theme.DuospectColors
import com.example.ui.theme.DuospectTheme
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.abs

private class FeatureSessionStore(initial: OAuthSession) : SessionStore {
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

private data class PageRequestRecord(
    val spaceId: String,
    val startIso: String,
    val endIso: String,
    val limit: Int,
    val offset: Int
)

private class FeatureFakeApi(
    var spaces: MutableList<Space>,
    var actionsBySpace: MutableMap<String, MutableList<ActionItem>>,
    var entriesBySpace: MutableMap<String, MutableList<EntryItem>>,
    var profileId: String = "u1"
) : DuospectApi {
    val updatedPayloads = mutableListOf<JsonObject>()
    val pageRequests = mutableListOf<PageRequestRecord>()
    var failingSpaces = mutableSetOf<String>()
    var windowDelayMs = 0L

    override suspend fun getProfile() = Profile(id = profileId, display_name = "Alex")
    override suspend fun listSpaces() = spaces.toList()
    override suspend fun getSpace(spaceId: String) = spaces.first { it.id == spaceId }
    override suspend fun createSpace(name: String) = Space(id = "s-new", name = name)
    override suspend fun updateSpace(payload: JsonObject) = spaces.first()
    override suspend fun joinSpace(inviteCode: String) = Space(id = "s-joined", name = "Joined")
    override suspend fun leaveSpace(spaceId: String) = OperationSuccessResponse(success = true)
    override suspend fun listMembers(spaceId: String) = listOf(SpaceMember(user_id = "u1", display_name = "Alex"))
    override suspend fun listActions(spaceId: String) = actionsBySpace[spaceId].orEmpty().toList()
    override suspend fun createAction(payload: JsonObject) = actionsBySpace.values.flatten().first()
    override suspend fun updateAction(payload: JsonObject) = actionsBySpace.values.flatten().first()
    override suspend fun deleteAction(actionId: String) = OperationSuccessResponse(success = true)

    override suspend fun listEntriesPage(
        spaceId: String,
        startIso: String,
        endIso: String,
        limit: Int,
        offset: Int
    ): List<EntryItem> {
        pageRequests.add(PageRequestRecord(spaceId, startIso, endIso, limit, offset))
        if (windowDelayMs > 0L) delay(windowDelayMs)
        if (spaceId in failingSpaces) {
            throw IOException("Network failure for $spaceId")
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
        return entriesBySpace.values.flatten().first()
    }

    override suspend fun updateEntry(payload: JsonObject): EntryItem {
        updatedPayloads.add(payload)
        val id = payload["entry_id"]!!.jsonPrimitive.content
        val existing = entriesBySpace.values.flatten().first { it.id == id }
        val updated = existing.copy(
            label = payload["label"]?.jsonPrimitive?.content ?: existing.label,
            start_time = payload["start_time"]?.jsonPrimitive?.content ?: existing.start_time,
            end_time = payload["end_time"]?.jsonPrimitive?.content ?: existing.end_time,
            mode = payload["mode"]?.jsonPrimitive?.content?.let {
                if (it == "PROSPECT") EntryMode.PROSPECT else EntryMode.RETROSPECT
            } ?: existing.mode
        )
        entriesBySpace[existing.space_id]?.replaceAll { if (it.id == id) updated else it }
        return updated
    }

    override suspend fun deleteEntry(entryId: String): DeleteEntryResponse {
        entriesBySpace.values.forEach { it.removeAll { e -> e.id == entryId } }
        return DeleteEntryResponse(success = true, id = entryId)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h915dp-420dpi")
class DuospectFeaturesRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun buildVm(
        api: FeatureFakeApi,
        nowIso: String,
        store: InMemorySpacePresentationStore = InMemorySpacePresentationStore()
    ): DuospectViewModel {
        val oauth = OAuthManager(
            httpClient = OkHttpClient(),
            sessionStore = FeatureSessionStore(
                OAuthSession(
                    accessToken = "tok",
                    refreshToken = "ref",
                    expiresAtEpochSec = (System.currentTimeMillis() / 1000L) + 3600L,
                    clientId = "c1",
                    tokenEndpoint = "https://example.com/token",
                    userId = "u1"
                )
            ),
            apiBaseUrl = "https://example.com",
            fallbackAuthBaseUrl = "https://example.com",
            redirectUri = "duospect://oauth/callback"
        )
        val nowMs = Instant.parse(nowIso).toEpochMilli()
        return DuospectViewModel(
            oauthManager = oauth,
            repository = DuospectRepository(api),
            spacePresentationStore = store,
            clockNowMillis = { nowMs },
            zoneProvider = { ZoneOffset.UTC }
        )
    }

    private fun mountFullApp(
        vm: DuospectViewModel,
        nowMs: Long,
        widthDp: Int = 411,
        heightDp: Int = 915,
        onBackDispatcher: (OnBackPressedDispatcher) -> Unit = {},
        headerScrollOut: ((TimelineHeaderScrollState) -> Unit)? = null,
        onHostView: (View) -> Unit = {}
    ) {
        composeRule.setContent {
            onHostView(LocalView.current)
            LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher?.let(onBackDispatcher)
            DuospectTheme {
                val timelineState by vm.timelineState.collectAsState()
                val viewportState by vm.viewportState.collectAsState()
                val sheetState by vm.sheetState.collectAsState()
                val searchState by vm.searchState.collectAsState()
                val authState by vm.authState.collectAsState()
                val userId = (authState as? AuthUiState.SignedIn)?.userId ?: "u1"
                val headerScrollState = remember {
                    TimelineHeaderScrollState(
                        viewportState.topTimeMs,
                        viewportState.visibleDurationMs()
                    )
                }
                headerScrollOut?.invoke(headerScrollState)

                Box(modifier = Modifier.size(widthDp.dp, heightDp.dp)) {
                    TimelineScreen(
                        state = timelineState,
                        viewportState = viewportState,
                        profile = Profile("u1", "Alex"),
                        nowMillisProvider = { nowMs },
                        onViewportMeasured = vm::onViewportMeasured,
                        onViewportGestureUpdate = vm::onViewportGestureUpdate,
                        onActiveDateChanged = vm::onActiveDateChanged,
                        onJumpToDate = vm::jumpToDate,
                        onJumpToNow = vm::requestSmoothReturnToNow,
                        onZoomByFactor = vm::zoomByFactor,
                        onScrollByViewportFraction = vm::scrollByViewportFraction,
                        onRefresh = { vm.refreshTimeline(true) },
                        onNewEntryClick = vm::openNewEntrySheet,
                        onEmptyTimeClick = vm::openNewEntryAtTime,
                        onEntryClick = vm::openEntryDetail,
                        onSpaceBlockClick = vm::openSpaceBlockDetail,
                        onAmbiguousCandidatesClick = vm::openCandidatePicker,
                        onSetSpaceDisplayMode = vm::setSpaceDisplayMode,
                        onSignOut = {},
                        onDismissNotice = vm::dismissNotice,
                        onSearchClick = vm::openEntrySearch,
                        headerScrollState = headerScrollState
                    )

                    EntryBottomSheets(
                        sheetState = sheetState,
                        spaces = timelineState.spaces,
                        spaceModes = timelineState.spaceModes,
                        actionColorsById = timelineState.actionColorsById,
                        recentUsageByActionId = emptyMap(),
                        currentUserId = userId,
                        zoneId = timelineState.zoneId,
                        onDismiss = vm::closeSheet,
                        onCandidateSelected = vm::openEntryDetail,
                        onShowOnTimeline = vm::showEntryOnTimeline,
                        onEditRequested = vm::openEditFromDetail,
                        onDeleteConfirmed = vm::deleteEntry,
                        onSpaceSelected = vm::onFormSpaceSelected,
                        onRetryActions = vm::retryLoadActions,
                        onFormStepSelected = vm::onFormStepSelected,
                        onNextFormStep = vm::onNextFormStep,
                        onPreviousFormStep = vm::onPreviousFormStep,
                        onFormModeSelected = vm::onFormModeSelected,
                        onStartInstantChanged = vm::onFormStartInstantChanged,
                        onEndInstantChanged = vm::onFormEndInstantChanged,
                        onFormValueChanged = vm::onFormValueChanged,
                        onUpdateForm = vm::updateForm,
                        onSubmitForm = vm::submitForm
                    )

                    SearchEntriesSheet(
                        state = searchState,
                        spaces = timelineState.spaces,
                        spaceModes = timelineState.spaceModes,
                        actionColorsById = timelineState.actionColorsById,
                        zoneId = timelineState.zoneId,
                        onQueryChanged = vm::onSearchQueryChanged,
                        onRangeChanged = vm::onSearchRangeChanged,
                        onRetry = vm::retrySearchRange,
                        onSelectResult = vm::openEntryDetailFromSearch,
                        onDismiss = vm::closeEntrySearch
                    )
                }
            }
        }
    }

    // ---- Feature 1: Minute-based manual entry time picker & exact precision preservation ----

    @Test
    fun `req1 existing 09_15_42 to 09_15_47 entry preserves exact interval when applying pickers unchanged and editing label`() {
        val fiveSecEntry = EntryItem(
            id = "e-5s",
            space_id = "s1",
            action_id = "a1",
            created_by = "u1",
            mode = EntryMode.RETROSPECT,
            label = "Quick Call",
            value = 1.0,
            start_time = "2026-12-07T09:15:42.450Z",
            end_time = "2026-12-07T09:15:47.450Z",
            action_name = "Focus"
        )
        val api = FeatureFakeApi(
            spaces = mutableListOf(Space("s1", "Work")),
            actionsBySpace = mutableMapOf("s1" to mutableListOf(ActionItem("a1", "s1", "Focus"))),
            entriesBySpace = mutableMapOf("s1" to mutableListOf(fiveSecEntry))
        )
        val nowIso = "2026-12-07T10:00:00Z"
        val nowMs = Instant.parse(nowIso).toEpochMilli()
        val vm = buildVm(api, nowIso)
        mountFullApp(vm, nowMs)
        composeRule.waitUntil(3000) { !vm.timelineState.value.isLoading }
        composeRule.waitForIdle()

        // Verify exact interval & seconds appear in Entry Details
        val se = vm.timelineState.value.records.first { it.spaceEntry.entry.id == "e-5s" }.spaceEntry
        vm.openEntryDetail(se)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("entry_detail_duration").assertIsDisplayed()
        composeRule.onNodeWithText("5s").assertIsDisplayed()

        // Open Edit and navigate to Time & Mode step
        composeRule.onNodeWithTag("edit_entry_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("entry_step_time_mode").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // Open Start time picker -> Apply without changing HH:mm -> preserves 09:15:42.450
        composeRule.onNodeWithTag("start_time_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_picker_apply_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // Open End time picker -> Apply without changing HH:mm -> preserves 09:15:47.450
        composeRule.onNodeWithTag("end_time_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_picker_apply_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // Open End time picker again and Cancel -> also preserves
        composeRule.onNodeWithTag("end_time_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_picker_cancel_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // Edit only label in Value & Label step and Save
        composeRule.onNodeWithTag("entry_step_value_label").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("entry_label_input").performTextClearance()
        composeRule.onNodeWithTag("entry_label_input").performTextInput("Renamed Call")
        composeRule.onNodeWithTag("entry_step_notes_metadata").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("save_entry_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(3000) { api.updatedPayloads.isNotEmpty() }

        val patch = api.updatedPayloads.single()
        assertFalse("start_time must not be sent on label-only edit", patch.containsKey("start_time"))
        assertFalse("end_time must not be sent on label-only edit", patch.containsKey("end_time"))
        assertEquals("Renamed Call", patch["label"]?.jsonPrimitive?.content)

        val stored = api.entriesBySpace["s1"]!!.first { it.id == "e-5s" }
        assertEquals("2026-12-07T09:15:42.450Z", stored.start_time)
        assertEquals("2026-12-07T09:15:47.450Z", stored.end_time)
        assertEquals(5_000L, Duration.between(Instant.parse(stored.start_time), Instant.parse(stored.end_time)).toMillis())
    }

    @Test
    fun `req1 manual draft defaults to whole minute and preserves raw tap prospect vs retrospect`() {
        val api = FeatureFakeApi(
            spaces = mutableListOf(Space("s1", "Work")),
            actionsBySpace = mutableMapOf("s1" to mutableListOf(ActionItem("a1", "s1", "Focus"))),
            entriesBySpace = mutableMapOf("s1" to mutableListOf())
        )
        // Now is 09:15:30; tapping 09:15:42 is > now -> PROSPECT before rounding down to 09:15:00
        val vmFutureTap = buildVm(api, nowIso = "2026-12-07T09:15:30Z")
        val tapMs = Instant.parse("2026-12-07T09:15:42Z").toEpochMilli()
        vmFutureTap.openNewEntryAtTime(tapMs)
        val futureForm = (vmFutureTap.sheetState.value as EntrySheetState.Form).form
        assertEquals(EntryMode.PROSPECT, futureForm.mode)
        assertEquals(Instant.parse("2026-12-07T09:15:00Z"), futureForm.startInstant)
        assertEquals(Instant.parse("2026-12-07T09:45:00Z"), futureForm.endInstant)

        // Now is 09:15:50; tapping 09:15:42 is <= now -> RETROSPECT and still rounds down to 09:15:00
        val vmPastTap = buildVm(api, nowIso = "2026-12-07T09:15:50Z")
        vmPastTap.openNewEntryAtTime(tapMs)
        val pastForm = (vmPastTap.sheetState.value as EntrySheetState.Form).form
        assertEquals(EntryMode.RETROSPECT, pastForm.mode)
        assertEquals(Instant.parse("2026-12-07T09:15:00Z"), pastForm.startInstant)
        assertEquals(Instant.parse("2026-12-07T09:45:00Z"), pastForm.endInstant)

        // End < Start shows inline validation error cleanly
        vmPastTap.onFormEndInstantChanged(Instant.parse("2026-12-07T09:00:00Z"))
        vmPastTap.submitForm()
        val errForm = (vmPastTap.sheetState.value as EntrySheetState.Form).form
        assertTrue(errForm.fieldErrors.containsKey("time"))
    }

    @Test
    fun `req1 deliberate date-only edit preserves original seconds and nanos while single-endpoint edit resets seconds`() {
        val api = FeatureFakeApi(
            spaces = mutableListOf(Space("s1", "Work")),
            actionsBySpace = mutableMapOf("s1" to mutableListOf(ActionItem("a1", "s1", "Focus"))),
            entriesBySpace = mutableMapOf("s1" to mutableListOf())
        )
        val vm = buildVm(api, nowIso = "2026-12-07T12:00:00Z")
        val origStart = Instant.parse("2026-12-07T09:15:42.450Z")
        val origEnd = Instant.parse("2026-12-07T09:15:47.450Z")
        val entry = EntryItem(
            id = "e1", space_id = "s1", action_id = "a1", created_by = "u1",
            mode = EntryMode.RETROSPECT, label = "Timer", value = 1.0,
            start_time = origStart.toString(), end_time = origEnd.toString(), action_name = "Focus"
        )
        vm.openEditFromDetail(com.example.data.model.SpaceEntry(entry = entry, spaceName = "Work"))

        // Simulate date-only edit on Start preserving time including :42.450
        val newStartDateOnly = ZonedDateTime.ofInstant(origStart, ZoneOffset.UTC)
            .withDayOfMonth(6)
            .toInstant()
        vm.onFormStartInstantChanged(newStartDateOnly)
        val afterDateEdit = (vm.sheetState.value as EntrySheetState.Form).form
        assertEquals(Instant.parse("2026-12-06T09:15:42.450Z"), afterDateEdit.startInstant)
        assertEquals(origEnd, afterDateEdit.endInstant)

        // Deliberately changing End HH:mm resets only End to :00 while Start stays at :42.450
        val changedEnd = Instant.parse("2026-12-07T09:20:00Z")
        vm.onFormEndInstantChanged(changedEnd)
        val afterEndEdit = (vm.sheetState.value as EntrySheetState.Form).form
        assertEquals(Instant.parse("2026-12-06T09:15:42.450Z"), afterEndEdit.startInstant)
        assertEquals(Instant.parse("2026-12-07T09:20:00Z"), afterEndEdit.endInstant)
    }

    // ---- Feature 2: Entry Search in Floating Bottom Nav ----

    @Test
    @Config(sdk = [35], qualifiers = "w360dp-h740dp-420dpi")
    fun `req2 360dp floating controls readable with distinct touch targets and search opens focused`() {
        val entries = mutableListOf(
            EntryItem("e-past", "s1", "a1", "u1", EntryMode.RETROSPECT, "Morning Sprint", 1.0, "2026-12-05T08:00:00Z", "2026-12-05T09:00:00Z", action_name = "Work"),
            EntryItem("e-future", "s1", "a1", "u1", EntryMode.PROSPECT, "Sprint Planning", 1.0, "2026-12-09T14:00:00Z", "2026-12-09T15:00:00Z", action_name = "Work")
        )
        val api = FeatureFakeApi(
            spaces = mutableListOf(Space("s1", "Engineering")),
            actionsBySpace = mutableMapOf("s1" to mutableListOf(ActionItem("a1", "s1", "Work"))),
            entriesBySpace = mutableMapOf("s1" to entries)
        )
        val nowIso = "2026-12-07T10:00:00Z"
        val nowMs = Instant.parse(nowIso).toEpochMilli()
        val vm = buildVm(api, nowIso)
        var hostView: View? = null
        mountFullApp(vm, nowMs, widthDp = 360, heightDp = 740) { hostView = it }

        composeRule.waitUntil(3000) { !vm.timelineState.value.isLoading }
        composeRule.waitForIdle()

        val density = hostView!!.resources.displayMetrics.density
        val barBounds = composeRule.onNodeWithTag("bottom_controls_bar").fetchSemanticsNode().boundsInRoot
        val searchBounds = composeRule.onNodeWithTag("search_entries_button").fetchSemanticsNode().boundsInRoot
        val profileBounds = composeRule.onNodeWithTag("account_button").fetchSemanticsNode().boundsInRoot
        val spacesBounds = composeRule.onNodeWithTag("spaces_selector_button").fetchSemanticsNode().boundsInRoot
        val newBounds = composeRule.onNodeWithTag("new_entry_button").fetchSemanticsNode().boundsInRoot

        // Full-width "Search entries" text pill is gone; Search is now a compact 52dp circular button inline
        composeRule.onNodeWithText("Search entries").assertDoesNotExist()
        composeRule.onNodeWithText("Spaces").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Search entries").assertIsDisplayed()
        assertTrue(searchBounds.height >= 48f * density - 1f)
        assertEquals(searchBounds.width, searchBounds.height, 1f)
        assertEquals(profileBounds.height, searchBounds.height, 1f)
        assertEquals(spacesBounds.height, searchBounds.height, 1f)
        assertEquals(newBounds.height, searchBounds.height, 1f)
        assertTrue(abs(searchBounds.center.y - profileBounds.center.y) <= 2f)
        assertTrue(profileBounds.right < spacesBounds.left)
        assertTrue(spacesBounds.right < searchBounds.left)
        assertTrue(searchBounds.right < newBounds.left)

        // Back to now floats cleanly above the single-row controls without touching them
        vm.jumpToDate(LocalDate.of(2026, 12, 4))
        composeRule.waitUntil(3000) { !vm.timelineState.value.isLoading }
        composeRule.waitForIdle()
        val backBounds = composeRule.onNodeWithTag("back_to_now_button").fetchSemanticsNode().boundsInRoot
        assertTrue("Back to now should clear bottom controls (${backBounds.bottom} <= ${barBounds.top})", backBounds.bottom <= barBounds.top + 1f)
        vm.jumpToDate(LocalDate.of(2026, 12, 7))
        composeRule.waitForIdle()

        // Tapping compact search button opens drawer with input focused and 7-day range centered on viewed date (Dec 4..Dec 10)
        composeRule.onNodeWithTag("search_entries_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("search_entries_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("search_query_input").assertIsFocused()
        composeRule.onNodeWithTag("search_range_label").assertIsDisplayed()
        val searchSt = vm.searchState.value
        assertEquals(LocalDate.of(2026, 12, 4), searchSt.startDate)
        assertEquals(LocalDate.of(2026, 12, 10), searchSt.endDate)

        // Typing finds both past Retrospect and future Prospect entries without extra API fetches
        val reqCountBeforeTyping = api.pageRequests.size
        composeRule.onNodeWithTag("search_query_input").performTextInput("Sprint")
        composeRule.waitForIdle()
        assertEquals(reqCountBeforeTyping, api.pageRequests.size)
        composeRule.onNodeWithTag("search_result_e-future").assertIsDisplayed()
        composeRule.onNodeWithTag("search_result_e-past").assertIsDisplayed()
    }

    @Test
    fun `req2 range expansion paginates deduplicates caps 90d requests and distinguishes failed space from empty search`() {
        val pagedEntries = (0 until 125).map { idx ->
            EntryItem(
                id = "e-page-$idx",
                space_id = "s-ok",
                action_id = "a1",
                created_by = "u1",
                mode = EntryMode.RETROSPECT,
                label = "Milestone $idx",
                value = 1.0,
                start_time = "2026-10-15T10:00:00Z",
                end_time = "2026-10-15T10:15:00Z",
                action_name = "Work"
            )
        }.toMutableList()
        val api = FeatureFakeApi(
            spaces = mutableListOf(Space("s-ok", "Loaded Space"), Space("s-fail", "Broken Space")),
            actionsBySpace = mutableMapOf("s-ok" to mutableListOf(ActionItem("a1", "s-ok", "Work"))),
            entriesBySpace = mutableMapOf("s-ok" to pagedEntries, "s-fail" to mutableListOf())
        )
        val nowIso = "2026-12-07T10:00:00Z"
        val nowMs = Instant.parse(nowIso).toEpochMilli()
        val vm = buildVm(api, nowIso)
        mountFullApp(vm, nowMs)
        composeRule.waitUntil(3000) { !vm.timelineState.value.isLoading }

        api.failingSpaces.add("s-fail")
        vm.openEntrySearch()
        composeRule.waitUntil(3000) { !vm.searchState.value.isLoading }

        // Even with a query matching zero items, failed Space banner must be visible so failure != clean empty search
        vm.onSearchQueryChanged("NoSuchEntryAnywhere")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("search_partial_failure_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("search_failed_empty_results").assertIsDisplayed()

        // Expand to 140 days so API requests must be sliced <= 90 days and multi-page (>100) paginated & deduplicated
        api.pageRequests.clear()
        api.failingSpaces.clear()
        vm.onSearchQueryChanged("Milestone")
        vm.onSearchRangeChanged(LocalDate.of(2026, 8, 1), LocalDate.of(2026, 12, 18))
        composeRule.waitUntil(3000) { !vm.searchState.value.isLoading }
        composeRule.waitForIdle()

        assertEquals(125, vm.searchState.value.results.size)
        assertTrue(api.pageRequests.any { it.offset == 100 && it.limit == 100 })
        for (req in api.pageRequests) {
            val days = ChronoUnit.DAYS.between(Instant.parse(req.startIso), Instant.parse(req.endIso))
            assertTrue("API request exceeded 90d limit ($days days)", days <= 90L)
        }
        composeRule.onNodeWithTag("search_partial_failure_banner").assertDoesNotExist()
    }

    @Test
    fun `req2 show on timeline preserves zoom reveals Block space handles Off prompt and Back restores search state`() {
        val entriesOk = mutableListOf(
            EntryItem("e-blk-1", "s-blk", "a-b", "u1", EntryMode.RETROSPECT, "Deep Reading", 1.0, "2026-12-05T11:00:00Z", "2026-12-05T11:45:00Z", action_name = "Read")
        )
        val entriesOff = mutableListOf(
            EntryItem("e-off-1", "s-off", "a-o", "u1", EntryMode.RETROSPECT, "Secret Run", 1.0, "2026-12-05T15:00:00Z", "2026-12-05T15:30:00Z", action_name = "Run")
        )
        val entriesMany = (0 until 20).map { i ->
            EntryItem(
                id = "e-many-$i",
                space_id = "s-blk",
                action_id = "a-b",
                created_by = "u1",
                mode = EntryMode.RETROSPECT,
                label = "Item $i SearchKey",
                value = 1.0,
                start_time = ZonedDateTime.of(2026, 12, 6, 8 + (i % 10), i, 0, 0, ZoneOffset.UTC).toInstant().toString(),
                end_time = ZonedDateTime.of(2026, 12, 6, 8 + (i % 10), i + 10, 0, 0, ZoneOffset.UTC).toInstant().toString(),
                action_name = "Read"
            )
        }.toMutableList()
        entriesOk.addAll(entriesMany)

        val api = FeatureFakeApi(
            spaces = mutableListOf(Space("s-blk", "Block Space"), Space("s-off", "Hidden Space")),
            actionsBySpace = mutableMapOf(
                "s-blk" to mutableListOf(ActionItem("a-b", "s-blk", "Read")),
                "s-off" to mutableListOf(ActionItem("a-o", "s-off", "Run"))
            ),
            entriesBySpace = mutableMapOf("s-blk" to entriesOk, "s-off" to entriesOff)
        )
        val store = InMemorySpacePresentationStore().apply {
            saveMode("u1", "s-blk", SpaceDisplayMode.BLOCK)
            saveMode("u1", "s-off", SpaceDisplayMode.OFF)
        }
        val nowIso = "2026-12-07T10:00:00Z"
        val nowMs = Instant.parse(nowIso).toEpochMilli()
        val vm = buildVm(api, nowIso, store)
        var backDispatcher: OnBackPressedDispatcher? = null
        mountFullApp(vm, nowMs, onBackDispatcher = { backDispatcher = it })
        composeRule.waitUntil(3000) { !vm.timelineState.value.isLoading }
        composeRule.waitForIdle()

        // Custom zoom level must be preserved by Show on timeline
        vm.zoomByFactor(1.25, 0.5f)
        val zoomBeforeJump = vm.viewportState.value.dpPerSecond

        // Open search, select range & scroll down a long result list
        composeRule.onNodeWithTag("search_entries_button").performClick()
        composeRule.waitUntil(3000) { !vm.searchState.value.isLoading }
        composeRule.onNodeWithTag("search_query_input").performTextInput("SearchKey")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("search_results_list").performScrollToIndex(12)
        composeRule.waitForIdle()

        // Open result #12 into Details, then press Back -> restores query, range, and scroll position
        val targetId = vm.searchState.value.results[12].record.spaceEntry.entry.id
        composeRule.onNodeWithTag("search_result_$targetId").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertTrue(vm.sheetState.value is EntrySheetState.Detail)
        composeRule.runOnUiThread {
            val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            assertNotNull("Expected active ModalBottomSheet dialog", dialog)
            @Suppress("DEPRECATION")
            dialog!!.onBackPressed()
        }
        composeRule.waitForIdle()
        assertTrue(vm.searchState.value.isOpen)
        assertEquals("SearchKey", vm.searchState.value.query)
        assertTrue(
            "Expected savedScrollIndex > 0 but was ${vm.searchState.value.savedScrollIndex}, offset=${vm.searchState.value.savedScrollOffset}, results=${vm.searchState.value.results.size}",
            vm.searchState.value.savedScrollIndex > 0
        )

        // Now test Off space prompt: Cancel keeps Space OFF; Confirm sets Space ON and jumps preserving zoom
        composeRule.onNodeWithTag("search_clear_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithTag("search_query_input").performTextInput("Secret Run")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("search_result_e-off-1").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("show_on_timeline_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("show_hidden_space_confirm_view").assertIsDisplayed()
        composeRule.onNodeWithTag("cancel_show_hidden_space_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(SpaceDisplayMode.OFF, vm.timelineState.value.spaceModes["s-off"])

        composeRule.onNodeWithTag("show_on_timeline_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_show_hidden_space_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(SpaceDisplayMode.ON, vm.timelineState.value.spaceModes["s-off"])
        assertEquals(zoomBeforeJump, vm.viewportState.value.dpPerSecond, 0.0001)
        assertEquals("entry_e-off-1", vm.timelineState.value.highlightedItemId)

        // Test Block space reveal preserves Block mode & highlights containing block
        vm.openEntrySearch()
        composeRule.waitUntil(3000) { !vm.searchState.value.isLoading }
        vm.onSearchQueryChanged("Deep Reading")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("search_result_e-blk-1").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("show_on_timeline_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(3000) { vm.timelineState.value.highlightedItemId?.startsWith("block_s-blk_") == true }
        assertEquals(SpaceDisplayMode.BLOCK, vm.timelineState.value.spaceModes["s-blk"])
        assertTrue(vm.timelineState.value.highlightedItemId!!.startsWith("block_s-blk_"))
        assertEquals(zoomBeforeJump, vm.viewportState.value.dpPerSecond, 0.0001)
    }

    // ---- Feature 3: Smooth Scroll-Morphed Header Gradient & Settlement ----

    @Test
    fun `req3 header gradient morphs smoothly across midnight holds halfway reverses and avoids multi-day fling replay`() {
        val day6 = LocalDate.of(2026, 12, 6)
        val day7 = LocalDate.of(2026, 12, 7)
        val stops6 = listOf(
            DailyGradientStop(0f, Color.Red),
            DailyGradientStop(1f, Color.Red)
        )
        val stops7 = listOf(
            DailyGradientStop(0f, Color.Blue),
            DailyGradientStop(0.5f, Color.Green),
            DailyGradientStop(1f, Color.Blue)
        )
        val sum6 = DailySummaryState(date = day6, isLoading = false, gradientStops = stops6)
        val sum7 = DailySummaryState(date = day7, isLoading = false, gradientStops = stops7)
        val midnightMs = day7.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val spanMs = 8L * 3600L * 1000L

        // Settled mid-day away from midnight -> exact day 7 stops
        val midday = resolveScrollMorphedStops(
            topTimeMs = midnightMs + 10L * 3600_000L,
            spanMs = spanMs,
            zoneId = ZoneOffset.UTC,
            currentSummary = sum7,
            prevDaySummary = sum6,
            nextDaySummary = null,
            fallbackValidStops = stops7,
            suppressIntermediateMotion = false
        )
        assertEquals(Color.Blue, DailySummaryEngine.evaluateGradientColorAt(midday.stops, 0f))

        // Stopped exactly at midnight -> holds 50/50 blend between Day 6 (Red) and Day 7 (Blue at x=0)
        val atMidnight = resolveScrollMorphedStops(
            topTimeMs = midnightMs,
            spanMs = spanMs,
            zoneId = ZoneOffset.UTC,
            currentSummary = sum7,
            prevDaySummary = sum6,
            nextDaySummary = null,
            fallbackValidStops = stops7,
            suppressIntermediateMotion = false
        )
        assertEquals(0.5f, atMidnight.blendFraction, 0.01f)
        val halfColor = DailySummaryEngine.evaluateGradientColorAt(atMidnight.stops, 0f)
        val expectedHalfRedBlue = androidx.compose.ui.graphics.lerp(Color.Red, Color.Blue, 0.5f)
        assertEquals(expectedHalfRedBlue.red, halfColor.red, 0.02f)
        assertEquals(expectedHalfRedBlue.blue, halfColor.blue, 0.02f)

        // Reverse slightly earlier before midnight -> fraction drops below 0.5 immediately (more Red than Blue)
        val reversed = resolveScrollMorphedStops(
            topTimeMs = midnightMs - 15L * 60_000L,
            spanMs = spanMs,
            zoneId = ZoneOffset.UTC,
            currentSummary = sum7,
            prevDaySummary = sum6,
            nextDaySummary = null,
            fallbackValidStops = stops7,
            suppressIntermediateMotion = false
        )
        assertTrue(reversed.blendFraction < 0.5f)
        val reversedColor = DailySummaryEngine.evaluateGradientColorAt(reversed.stops, 0f)
        assertTrue(reversedColor.red > reversedColor.blue)

        // Destination still loading -> keeps previous valid gradient (no blank flash), then empty day settles to Background
        val emptyLoading = DailySummaryState(date = day7, isLoading = true, gradientStops = listOf(DailyGradientStop(0f, DuospectColors.Background), DailyGradientStop(1f, DuospectColors.Background)))
        val whileLoading = resolveScrollMorphedStops(
            topTimeMs = midnightMs + 3L * 3600_000L,
            spanMs = spanMs,
            zoneId = ZoneOffset.UTC,
            currentSummary = emptyLoading,
            prevDaySummary = sum6,
            nextDaySummary = null,
            fallbackValidStops = stops6,
            suppressIntermediateMotion = false
        )
        assertTrue(whileLoading.holdingLoadingDestination)
        assertEquals(Color.Red, DailySummaryEngine.evaluateGradientColorAt(whileLoading.stops, 0f))

        // Multi-day fling suppression keeps current destination stops instead of scrubbing through intermediate boundaries
        val suppressed = resolveScrollMorphedStops(
            topTimeMs = midnightMs,
            spanMs = spanMs,
            zoneId = ZoneOffset.UTC,
            currentSummary = sum7,
            prevDaySummary = sum6,
            nextDaySummary = null,
            fallbackValidStops = stops7,
            suppressIntermediateMotion = true
        )
        assertEquals(0f, suppressed.blendFraction, 0.001f)
        assertEquals(Color.Blue, DailySummaryEngine.evaluateGradientColorAt(suppressed.stops, 0f))
    }

    @Test
    fun `req3 same-day scroll does not trigger summary recomputation and jumpToDate settles on destination`() {
        val api = FeatureFakeApi(
            spaces = mutableListOf(Space("s1", "Life")),
            actionsBySpace = mutableMapOf("s1" to mutableListOf(ActionItem("a1", "s1", "Focus"))),
            entriesBySpace = mutableMapOf(
                "s1" to mutableListOf(
                    EntryItem("e1", "s1", "a1", "u1", EntryMode.RETROSPECT, "Today", 1.0, "2026-12-07T08:00:00Z", "2026-12-07T09:00:00Z", action_name = "Focus")
                )
            )
        )
        val nowIso = "2026-12-07T10:00:00Z"
        val nowMs = Instant.parse(nowIso).toEpochMilli()
        val vm = buildVm(api, nowIso)
        var capturedHeaderState: TimelineHeaderScrollState? = null
        mountFullApp(vm, nowMs, headerScrollOut = { capturedHeaderState = it })
        composeRule.waitUntil(3000) { !vm.timelineState.value.isLoading }
        composeRule.waitForIdle()

        assertNotNull(capturedHeaderState)

        // Same-day scroll and zoom trigger 0 dailySummaryComputations
        TimelineTraceCounters.enabled = true
        TimelineTraceCounters.reset()
        vm.scrollByViewportFraction(0.12)
        vm.zoomByFactor(1.10, 0.5f)
        composeRule.waitForIdle()
        assertEquals(0, TimelineTraceCounters.dailySummaryComputations.get())
        TimelineTraceCounters.enabled = false

        // Jump 10 days back to an empty day -> settles cleanly on destination date and neutral Background stops
        vm.jumpToDate(LocalDate.of(2026, 11, 27))
        composeRule.waitUntil(3000) { !vm.timelineState.value.isLoading }
        composeRule.waitForIdle()
        assertEquals(LocalDate.of(2026, 11, 27), vm.timelineState.value.activeDate)
        assertTrue(capturedHeaderState!!.lastRenderedStops.all { it.color == DuospectColors.Background })
    }

    @Test
    @Config(sdk = [35], qualifiers = "w360dp-h760dp-420dpi")
    fun `polish Req 2 and 3 shape of empty vs busy vs sleep day, visual overlap alignment, crisp date pill, and gesture pass-through`() {
        val date = LocalDate.of(2026, 12, 7)
        val utc = ZoneOffset.UTC
        val spaceColorMap = mapOf(
            "s-sleep" to SpaceColorPalette(primaryHex = "#9D6BFF", prospectHex = "#7E57C2", retrospectHex = "#B388FF"),
            "s-work" to SpaceColorPalette(primaryHex = "#2DD4BF", prospectHex = "#38BDF8", retrospectHex = "#14B8A6")
        )

        // 1. Empty day stays at near-black Background across all stops
        val emptySummary = DailySummaryEngine.compute(
            date = date,
            zoneId = utc,
            records = emptyList(),
            spaceModes = mapOf("s-sleep" to SpaceDisplayMode.ON, "s-work" to SpaceDisplayMode.ON),
            isLoading = false,
            spaceColorsById = spaceColorMap
        )
        assertTrue(emptySummary.gradientStops.all { it.color == DuospectColors.Background })

        // 2. Two side-by-side 8h Sleep entries + busy afternoon Work cluster -> localized peaks + quiet afternoon gap back to Background
        val sleepAndWorkEntries = mutableListOf(
            EntryItem("sleep-1", "s-sleep", "a-slp", "u1", EntryMode.RETROSPECT, "Sleep A", 8.0, "2026-12-07T00:00:00Z", "2026-12-07T08:00:00Z", action_name = "Sleep"),
            EntryItem("sleep-2", "s-sleep", "a-slp", "u1", EntryMode.PROSPECT, "Sleep B", 8.0, "2026-12-07T00:00:00Z", "2026-12-07T08:00:00Z", action_name = "Sleep"),
            EntryItem("work-1", "s-work", "a-wrk", "u1", EntryMode.RETROSPECT, "Deep Focus", 1.0, "2026-12-07T15:00:00Z", "2026-12-07T16:30:00Z", action_name = "Work"),
            EntryItem("work-2", "s-work", "a-wrk", "u1", EntryMode.PROSPECT, "Pair Review", 1.0, "2026-12-07T15:15:00Z", "2026-12-07T16:00:00Z", action_name = "Work")
        )
        val records = TimelineEngine.toTimelineRecords(
            sleepAndWorkEntries.map { com.example.data.model.SpaceEntry(it, if (it.space_id == "s-sleep") "Rest" else "Work") }
        )
        val busySummary = DailySummaryEngine.compute(
            date = date,
            zoneId = utc,
            records = records,
            spaceModes = mapOf("s-sleep" to SpaceDisplayMode.ON, "s-work" to SpaceDisplayMode.ON),
            isLoading = false,
            spaceColorsById = spaceColorMap
        )
        val sleepPeak = DailySummaryEngine.evaluateGradientColorAt(busySummary.gradientStops, 4f / 24f)
        val quietNoon = DailySummaryEngine.evaluateGradientColorAt(busySummary.gradientStops, 11.5f / 24f)
        val workPeak = DailySummaryEngine.evaluateGradientColorAt(busySummary.gradientStops, 15.5f / 24f)
        val quietNight = DailySummaryEngine.evaluateGradientColorAt(busySummary.gradientStops, 22f / 24f)
        assertTrue("Sleep peak should be lit", sleepPeak != DuospectColors.Background)
        assertTrue("Busy work cluster should be lit", workPeak != DuospectColors.Background)
        assertEquals("Quiet noon hours should fall back to near-black background", DuospectColors.Background, quietNoon)
        assertEquals("Quiet late evening hours should fall back to near-black background", DuospectColors.Background, quietNight)

        // 3. Mount narrow phone UI with side-by-side Sleep cards scrolled partially into the 14dp overlap zone:
        // Verify overlap geometry, crisp date pill, 1:1 card tap alignment, and scroll gesture pass-through through overlap!
        val api = FeatureFakeApi(
            spaces = mutableListOf(
                Space("s-sleep", "Rest", metadata = buildJsonObject { put("color", JsonPrimitive("#9D6BFF")) }),
                Space("s-work", "Work", metadata = buildJsonObject { put("color", JsonPrimitive("#2DD4BF")) })
            ),
            actionsBySpace = mutableMapOf(
                "s-sleep" to mutableListOf(ActionItem("a-slp", "s-sleep", "Sleep")),
                "s-work" to mutableListOf(ActionItem("a-wrk", "s-work", "Work"))
            ),
            entriesBySpace = mutableMapOf(
                "s-sleep" to sleepAndWorkEntries.subList(0, 2).toMutableList(),
                "s-work" to sleepAndWorkEntries.subList(2, 4).toMutableList()
            )
        )
        val vm = buildVm(api, nowIso = "2026-12-07T04:00:00Z")
        var hostView: View? = null
        mountFullApp(vm, Instant.parse("2026-12-07T04:00:00Z").toEpochMilli(), widthDp = 360, heightDp = 760) {
            hostView = it
        }
        composeRule.waitUntil(3000) { !vm.timelineState.value.isLoading && vm.timelineState.value.records.size == 4 }
        composeRule.waitForIdle()

        // Scroll viewport so Sleep cards (00:00..08:00) extend upward across the top 14dp overlap under DailySummaryBar
        vm.jumpToTimeMs(Instant.parse("2026-12-07T02:00:00Z").toEpochMilli())
        composeRule.waitForIdle()

        val density = hostView!!.resources.displayMetrics.density
        val headerBounds = composeRule.onNodeWithTag("daily_summary_bar").fetchSemanticsNode().boundsInRoot
        val canvasBounds = composeRule.onNodeWithTag("timeline_canvas").fetchSemanticsNode().boundsInRoot
        val datePillBounds = composeRule.onNodeWithTag("selected_date_label").fetchSemanticsNode().boundsInRoot

        // 14dp overlap between DailySummaryBar bottom and TimelineCanvas top, date pill stays crisp below headerBottom
        val overlapDp = (headerBounds.bottom - canvasBounds.top) / density
        assertEquals(DuospectHeaderTokens.FadeOverlap.value, overlapDp, 1.5f)
        assertTrue("Date pill must stay crisp below header fade (${datePillBounds.top} >= ${headerBounds.bottom})", datePillBounds.top >= headerBounds.bottom - 1f)

        // Gesture pass-through: start drag inside the overlapping band [canvasBounds.top .. headerBounds.bottom] -> scrolls timeline!
        val topBeforeDrag = vm.viewportState.value.topTimeMs
        val root = hostView!!
        val dragX = canvasBounds.left + canvasBounds.width * 0.45f
        val overlapY = (canvasBounds.top + headerBounds.bottom) / 2f
        val t0 = SystemClock.uptimeMillis()
        composeRule.runOnUiThread {
            root.dispatchTouchEvent(MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, dragX, overlapY, 0))
            root.dispatchTouchEvent(MotionEvent.obtain(t0, t0 + 16L, MotionEvent.ACTION_MOVE, dragX, overlapY - 40f, 0))
            root.dispatchTouchEvent(MotionEvent.obtain(t0, t0 + 32L, MotionEvent.ACTION_MOVE, dragX, overlapY - 80f, 0))
            root.dispatchTouchEvent(MotionEvent.obtain(t0, t0 + 130L, MotionEvent.ACTION_UP, dragX, overlapY - 80f, 0))
        }
        composeRule.waitForIdle()
        assertTrue("Drag starting inside header overlap band must scroll timeline", vm.viewportState.value.topTimeMs != topBeforeDrag)

        // Tapping a visible Sleep card just below headerBottom hits that exact card without any time shift
        val tapX = canvasBounds.left + (54f * density) + ((canvasBounds.width - 54f * density) * 0.25f)
        val tapY = headerBounds.bottom + 24f * density
        val tTap = SystemClock.uptimeMillis()
        composeRule.runOnUiThread {
            root.dispatchTouchEvent(MotionEvent.obtain(tTap, tTap, MotionEvent.ACTION_DOWN, tapX, tapY, 0))
            root.dispatchTouchEvent(MotionEvent.obtain(tTap, tTap + 20L, MotionEvent.ACTION_UP, tapX, tapY, 0))
        }
        composeRule.waitForIdle()
        assertTrue("Tapping visible Sleep card must open its details (was ${vm.sheetState.value})", vm.sheetState.value is EntrySheetState.Detail)
    }
}
