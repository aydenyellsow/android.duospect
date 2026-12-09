package com.example.ui

import android.content.Context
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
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
import com.example.data.prefs.SharedPreferencesSpacePresentationStore
import com.example.data.prefs.SpacePresentationStore
import com.example.data.repo.DuospectRepository
import com.example.domain.SpaceDisplayMode
import com.example.domain.TimelineCoordinateMath
import com.example.domain.TimelineTraceCounters
import com.example.ui.components.ActionManagerOverlay
import com.example.ui.components.DuospectHeaderTokens
import com.example.ui.components.EntryBottomSheets
import com.example.ui.components.SpaceManagerOverlay
import com.example.ui.screens.TimelineScreen
import com.example.ui.theme.DuospectMotion
import com.example.ui.theme.DuospectTheme
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

private class RevSessionStore(initial: OAuthSession? = null) : SessionStore {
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

private class RevFakeApi(
    var spaces: MutableList<Space>,
    var actionsBySpace: MutableMap<String, MutableList<ActionItem>>,
    var entriesBySpace: MutableMap<String, MutableList<EntryItem>>,
    var profileId: String = "u1"
) : DuospectApi {
    val fetchedWindows = mutableListOf<String>()
    val createdEntryPayloads = mutableListOf<JsonObject>()
    var delayForDateIso: Pair<String, Long>? = null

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
        fetchedWindows.add("$spaceId:$startIso..$endIso")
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
        createdEntryPayloads.add(payload)
        return entriesBySpace.values.flatten().firstOrNull() ?: EntryItem(
            id = "e-created",
            space_id = spaces.first().id,
            action_id = "a1",
            created_by = "u1",
            mode = EntryMode.RETROSPECT,
            label = null,
            value = 1.0,
            start_time = "2026-12-07T08:00:00Z",
            end_time = "2026-12-07T08:30:00Z"
        )
    }
    override suspend fun updateEntry(payload: JsonObject): EntryItem = entriesBySpace.values.flatten().first()

    override suspend fun deleteEntry(entryId: String): DeleteEntryResponse {
        entriesBySpace.values.forEach { list -> list.removeAll { it.id == entryId } }
        return DeleteEntryResponse(success = true, id = entryId)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h915dp-420dpi")
class DuospectRevisionRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun buildVm(
        api: RevFakeApi,
        nowIso: String,
        userId: String = "u1",
        store: SpacePresentationStore = InMemorySpacePresentationStore(),
        zoneId: ZoneId = ZoneId.of("UTC")
    ): DuospectViewModel {
        val oauth = OAuthManager(
            httpClient = OkHttpClient(),
            sessionStore = RevSessionStore(
                OAuthSession(
                    accessToken = "tok",
                    refreshToken = "ref",
                    expiresAtEpochSec = (System.currentTimeMillis() / 1000L) + 3600L,
                    clientId = "c1",
                    tokenEndpoint = "https://example.com/token",
                    userId = userId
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
            zoneProvider = { zoneId }
        )
    }

    private fun mountApp(
        vm: DuospectViewModel,
        nowMs: Long,
        widthDp: Int = 411,
        heightDp: Int = 915,
        fontScale: Float = 1.0f,
        onBackDispatcher: (OnBackPressedDispatcher) -> Unit = {},
        onHostView: (View) -> Unit = {}
    ) {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher?.let(onBackDispatcher)
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale)) {
                onHostView(LocalView.current)
                DuospectTheme {
                    Box(modifier = Modifier.size(widthDp.dp, heightDp.dp)) {
                        val timeline by vm.timelineState.collectAsState()
                        val viewport by vm.viewportState.collectAsState()
                        val sheet by vm.sheetState.collectAsState()
                        val actionMgr by vm.actionManagerState.collectAsState()
                        val spaceMgr by vm.spaceManagerState.collectAsState()
                        val formSpaceId = (sheet as? EntrySheetState.Form)?.form?.selectedSpaceId

                        TimelineScreen(
                            state = timeline,
                            viewportState = viewport,
                            profile = Profile(id = "u1", display_name = "Alex"),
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
                            onSignOut = vm::signOut,
                            onDismissNotice = vm::dismissNotice,
                            onOpenActionManager = { vm.openActionManager() },
                            onOpenSpaceManager = { vm.openSpaceManager() }
                        )

                        EntryBottomSheets(
                            sheetState = sheet,
                            spaces = timeline.spaces,
                            actionColorsById = timeline.actionColorsById,
                            recentUsageByActionId = vm.recentUsageByActionForSpace(formSpaceId),
                            currentUserId = "u1",
                            zoneId = timeline.zoneId,
                            onDismiss = vm::closeSheet,
                            onCandidateSelected = vm::openEntryDetail,
                            onEditRequested = vm::openEditFromDetail,
                            onDeleteConfirmed = vm::deleteEntry,
                            onSpaceSelected = vm::onFormSpaceSelected,
                            onRetryActions = vm::retryLoadActions,
                            onActionQueryChanged = vm::onActionQueryChanged,
                            onActionFieldFocusChanged = vm::onActionFieldFocusChanged,
                            onActionSuggestionsDismissed = vm::onActionSuggestionsDismissed,
                            onActionSuggestionSelected = vm::onActionSuggestionSelected,
                            onClearSelectedAction = vm::onClearSelectedAction,
                            onCreateActionFromQuery = vm::openCreateActionFromEntryForm,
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

                        SpaceManagerOverlay(
                            state = spaceMgr,
                            spaces = timeline.spaces,
                            currentUserId = "u1",
                            onClose = vm::closeSpaceManager,
                            onRefreshSpaces = vm::refreshSpacesInManager,
                            onOpenDetail = vm::openSpaceDetail,
                            onRetryDetail = vm::retrySpaceDetailLoad,
                            onBackToList = vm::backToSpaceList,
                            onOpenCreateDialog = vm::openCreateSpaceDialog,
                            onOpenJoinDialog = vm::openJoinSpaceDialog,
                            onDismissDialog = vm::dismissSpaceDialog,
                            onUpdateCreateName = vm::updateCreateSpaceName,
                            onSubmitCreateSpace = vm::submitCreateSpace,
                            onUpdateJoinCode = vm::updateJoinInviteCode,
                            onSubmitJoinSpace = vm::submitJoinSpace,
                            onOpenEdit = vm::openEditSpaceForm,
                            onUpdateEditForm = vm::updateEditSpaceForm,
                            onCancelEdit = vm::cancelEditSpace,
                            onSubmitEdit = vm::submitEditSpace,
                            onLeaveSpaceConfirmed = vm::leaveSpaceConfirmed,
                            onOpenActionsForSpace = { sid ->
                                vm.closeSpaceManager()
                                vm.openActionManager(sid)
                            }
                        )

                        ActionManagerOverlay(
                            state = actionMgr,
                            spaces = timeline.spaces,
                            onClose = vm::closeActionManager,
                            onSelectSpace = vm::selectActionManagerSpace,
                            onRetryLoad = vm::retryActionManagerLoad,
                            onSearchChanged = vm::updateActionManagerSearch,
                            onOpenDetail = vm::openActionDetail,
                            onBackToList = vm::backToActionManagerList,
                            onOpenCreate = vm::openActionCreateForm,
                            onOpenEdit = vm::openActionEditForm,
                            onUpdateForm = vm::updateActionForm,
                            onSubmitForm = vm::submitActionForm,
                            onDeleteConfirmed = vm::deleteActionConfirmed,
                            onOpenSpaceManager = {
                                vm.closeActionManager()
                                vm.openSpaceManager()
                            }
                        )
                    }
                }
            }
        }
    }

    @Test
    fun `bottom controls centering, Section 6 multi-space Block-On toggle, block sheet delete, and all-Off recovery`() {
        val entriesA = mutableListOf(
            EntryItem("a-p1", "sA", "a-plan", "u1", EntryMode.PROSPECT, "Morning Plan", 1.0, "2026-12-06T09:00:00Z", "2026-12-06T10:00:00Z", action_name = "Planning", created_by_name = "Alex"),
            EntryItem("a-r1", "sA", "a-deep", "u1", EntryMode.RETROSPECT, "Deep Work", 45.0, "2026-12-06T09:30:00Z", "2026-12-06T10:15:00Z", action_name = "Focus", action_unit = "min", created_by_name = "Alex"),
            EntryItem("a-r2", "sA", "a-deep", "u1", EntryMode.RETROSPECT, "Quick Sync", 5.0, "2026-12-06T11:00:00Z", "2026-12-06T11:05:00Z", action_name = "Focus", action_unit = "min", created_by_name = "Alex"),
            EntryItem("a-zero", "sA", "a-deep", "u1", EntryMode.PROSPECT, "Instant Check", 0.0, "2026-12-06T12:00:00Z", "2026-12-06T12:00:00Z", action_name = "Focus", created_by_name = "Alex")
        )
        val entriesB = mutableListOf(
            EntryItem("b-1", "sB", "b-act", "u1", EntryMode.PROSPECT, "Partner Overlap", 1.0, "2026-12-06T09:45:00Z", "2026-12-06T10:30:00Z", action_name = "Errands", created_by_name = "Alex")
        )
        val api = RevFakeApi(
            spaces = mutableListOf(Space("sA", "Space A"), Space("sB", "Space B")),
            actionsBySpace = mutableMapOf(
                "sA" to mutableListOf(
                    ActionItem("a-plan", "sA", "Planning", metadata = buildJsonObject { put("color", JsonPrimitive("#64A8FF")) }),
                    ActionItem("a-deep", "sA", "Focus", "min", metadata = buildJsonObject { put("color", JsonPrimitive("#34D399")) })
                ),
                "sB" to mutableListOf(
                    ActionItem("b-act", "sB", "Errands")
                )
            ),
            entriesBySpace = mutableMapOf("sA" to entriesA, "sB" to entriesB)
        )

        val nowMs = Instant.parse("2026-12-06T10:00:00Z").toEpochMilli()
        val vm = buildVm(api, nowIso = "2026-12-06T10:00:00Z")
        var backDispatcher: OnBackPressedDispatcher? = null
        mountApp(vm, nowMs, onBackDispatcher = { backDispatcher = it })

        composeRule.waitUntil(3000) {
            !vm.timelineState.value.isLoading && vm.timelineState.value.records.size == 5
        }
        composeRule.waitForIdle()

        // 1. Verify bottom 3 controls and exact horizontal centering of Spaces pill
        val barBounds = composeRule.onNodeWithTag("bottom_controls_bar").fetchSemanticsNode().boundsInRoot
        val spacesBounds = composeRule.onNodeWithTag("spaces_selector_button").fetchSemanticsNode().boundsInRoot
        assertTrue(abs(spacesBounds.center.x - barBounds.center.x) <= 2f)
        composeRule.onNodeWithTag("account_button").assert(
            androidx.compose.ui.test.SemanticsMatcher("accessible Profile label") { node ->
                node.config[SemanticsProperties.ContentDescription].contains("Profile")
            }
        )
        composeRule.onNodeWithContentDescription("New entry").assertIsDisplayed()

        // 2. Open Space Selector -> verify 3-way TalkBack states and Manage spaces row -> turn sB Off
        composeRule.onNodeWithTag("spaces_selector_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("space_selector_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("selector_manage_spaces_row").assertIsDisplayed()
        composeRule.onNodeWithTag("space_mode_sA_on").assertIsSelected()
        composeRule.onNodeWithTag("space_mode_sA_block").assertIsNotSelected()
        composeRule.onNodeWithTag("space_mode_sB_off").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("space_mode_sB_off").assertIsSelected()

        // Daily gradient summary keeps zero visible labels while TalkBack reads Prospect 1h and Retrospect 50m
        composeRule.onNodeWithTag("summary_prospect_label", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("summary_retrospect_label", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("daily_summary_bar").assert(
            androidx.compose.ui.test.SemanticsMatcher("TalkBack reads Prospect 1h, Retrospect 50m") { node ->
                val desc = node.config[SemanticsProperties.ContentDescription].joinToString(" ")
                desc.contains("Prospect 1h") && desc.contains("Retrospect 50m")
            }
        )

        // Capture viewport before toggling sA On -> Block
        val savedTopMs = vm.viewportState.value.topTimeMs
        val savedZoom = vm.viewportState.value.dpPerSecond

        // Switch sA to Block
        composeRule.onNodeWithTag("space_mode_sA_block").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("space_mode_sA_block").assertIsSelected()

        composeRule.runOnUiThread { backDispatcher?.onBackPressed() }
        composeRule.waitForIdle()

        assertEquals(savedTopMs, vm.viewportState.value.topTimeMs)
        assertEquals(savedZoom, vm.viewportState.value.dpPerSecond, 1e-6)
        composeRule.onNodeWithTag("daily_summary_bar").assert(
            androidx.compose.ui.test.SemanticsMatcher("TalkBack keeps Prospect 1h, Retrospect 50m in Block mode") { node ->
                val desc = node.config[SemanticsProperties.ContentDescription].joinToString(" ")
                desc.contains("Prospect 1h") && desc.contains("Retrospect 50m")
            }
        )

        val b1Start = Instant.parse("2026-12-06T09:00:00Z").toEpochMilli()
        val b2Start = Instant.parse("2026-12-06T11:00:00Z").toEpochMilli()
        val bZeroStart = Instant.parse("2026-12-06T12:00:00Z").toEpochMilli()
        composeRule.onNodeWithTag("timeline_block_sA_$b1Start").assertIsDisplayed()
        composeRule.onNodeWithTag("timeline_block_sA_$b2Start").assertIsDisplayed()
        composeRule.onNodeWithTag("timeline_block_sA_$bZeroStart").assertIsDisplayed()
        composeRule.onNodeWithTag("timeline_entry_b-1").assertDoesNotExist()

        // Tap first block -> Space block sheet shows Space A, range, and underlying chronological entries
        composeRule.onNodeWithTag("timeline_block_sA_$b1Start").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("space_block_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("block_entry_item_a-p1").assertIsDisplayed()
        composeRule.onNodeWithTag("block_entry_item_a-r1").assertIsDisplayed()

        // Tap a-p1 inside block sheet -> opens ordinary Detail sheet -> Delete deletes ONLY a-p1
        composeRule.onNodeWithTag("block_entry_item_a-p1").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("entry_detail_title").assertTextContains("Morning Plan")
        composeRule.onNodeWithTag("delete_entry_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_delete_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(3000) {
            vm.sheetState.value is EntrySheetState.Closed &&
                vm.timelineState.value.records.none { it.spaceEntry.entry.id == "a-p1" }
        }
        assertTrue(vm.timelineState.value.records.any { it.spaceEntry.entry.id == "a-r1" })

        // Switch sA to On and sB to On -> a-r1/a-r2 and b-1 appear independently
        composeRule.onNodeWithTag("spaces_selector_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("space_mode_sA_on").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithTag("space_mode_sB_on").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.runOnUiThread { backDispatcher?.onBackPressed() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("timeline_entry_a-r1").assertIsDisplayed()
        composeRule.onNodeWithTag("timeline_entry_b-1").assertIsDisplayed()

        // Switch BOTH sA and sB to Off -> all_spaces_hidden_state (distinct from no_spaces_state), reopen via button
        composeRule.onNodeWithTag("spaces_selector_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("space_mode_sA_off").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithTag("space_mode_sB_off").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.runOnUiThread { backDispatcher?.onBackPressed() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("all_spaces_hidden_state").assertIsDisplayed()
        composeRule.onNodeWithTag("no_spaces_state").assertDoesNotExist()
        composeRule.onNodeWithText("All Spaces are hidden").assertIsDisplayed()

        composeRule.onNodeWithTag("all_spaces_hidden_reopen_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("space_selector_sheet").assertIsDisplayed()
    }

    @Test
    fun `summary suppresses zero during slow load, date jump preserves time and zoom, and Back to now avoids premature activation`() {
        val api = RevFakeApi(
            spaces = mutableListOf(Space("sA", "Space A")),
            actionsBySpace = mutableMapOf("sA" to mutableListOf(ActionItem("a1", "sA", "Focus"))),
            entriesBySpace = mutableMapOf(
                "sA" to mutableListOf(
                    EntryItem("dec6", "sA", "a1", "u1", EntryMode.PROSPECT, "Loaded Dec 6", 1.0, "2026-12-06T10:00:00Z", "2026-12-06T11:30:00Z"),
                    EntryItem("dec15", "sA", "a1", "u1", EntryMode.RETROSPECT, "Now Day", 1.0, "2026-12-15T14:00:00Z", "2026-12-15T15:00:00Z")
                )
            )
        ).apply {
            delayForDateIso = "2026-12-06" to 450L
        }

        val nowIso = "2026-12-15T14:30:00Z"
        val nowMs = Instant.parse(nowIso).toEpochMilli()
        val vm = buildVm(api, nowIso = nowIso)
        var hostView: View? = null
        mountApp(vm, nowMs) { hostView = it }

        composeRule.waitUntil(3000) { !vm.timelineState.value.isLoading }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("selected_date_label").assertTextContains("Dec 15", substring = true)
        composeRule.onNodeWithTag("back_to_now_button").assertDoesNotExist()

        // 1. Open inline calendar and dismiss outside -> viewport untouched
        val topBeforeCancel = vm.viewportState.value.topTimeMs
        composeRule.onNodeWithTag("selected_date_label").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_calendar_panel").assertIsDisplayed()
        composeRule.onNodeWithTag("calendar_dismiss_scrim").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_calendar_panel").assertDoesNotExist()
        assertEquals(topBeforeCancel, vm.viewportState.value.topTimeMs)

        // 2. Jump via jumpToDate to Dec 6 (simulating confirmed date pick) -> summary shows "…" while loading, then "Prospect 1h 30m"
        val savedZoom = vm.viewportState.value.dpPerSecond
        val fetchesBefore = api.fetchedWindows.size
        composeRule.runOnUiThread { vm.jumpToDate(LocalDate.of(2026, 12, 6)) }
        composeRule.waitForIdle()
        // While Dec 6 chunk is delayed (450ms), TalkBack summary indicates loading rather than 0m
        composeRule.onNodeWithTag("daily_summary_bar").assert(
            androidx.compose.ui.test.SemanticsMatcher("TalkBack indicates loading") { node ->
                val desc = node.config[SemanticsProperties.ContentDescription].joinToString(" ")
                desc.contains("loading") && !desc.contains("Prospect 0m")
            }
        )
        // Contextual Back to now becomes visible immediately after date jump away from Dec 15
        composeRule.onNodeWithTag("back_to_now_button").assertIsDisplayed()

        composeRule.runOnUiThread {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                .idleFor(java.time.Duration.ofMillis(600))
        }
        composeRule.waitUntil(3000) { !vm.timelineState.value.isLoading }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("daily_summary_bar").assert(
            androidx.compose.ui.test.SemanticsMatcher("TalkBack reads Prospect 1h 30m after load") { node ->
                val desc = node.config[SemanticsProperties.ContentDescription].joinToString(" ")
                desc.contains("Prospect 1h 30m")
            }
        )
        composeRule.onNodeWithTag("selected_date_label").assertTextContains("Dec 6", substring = true)
        assertEquals(savedZoom, vm.viewportState.value.dpPerSecond, 1e-6)
        val fetchesAfterLoad = api.fetchedWindows.size
        assertTrue(fetchesAfterLoad > fetchesBefore)

        // Local time of day should stay identical to pre-jump top time
        val expectedTopZdt = Instant.ofEpochMilli(topBeforeCancel).atZone(ZoneId.of("UTC"))
        val actualTopZdt = Instant.ofEpochMilli(vm.viewportState.value.topTimeMs).atZone(ZoneId.of("UTC"))
        assertEquals(expectedTopZdt.toLocalTime(), actualTopZdt.toLocalTime())

        // Scrolling slightly within already-loaded Dec 6 makes ZERO extra network fetches
        vm.scrollByViewportFraction(0.15)
        composeRule.waitForIdle()
        assertEquals(fetchesAfterLoad, api.fetchedWindows.size)

        // 3. Tap "Back to now" -> multi-day jump (Dec 6 -> Dec 15) returns smoothly without fetching intermediate days (Dec 8..13)
        api.fetchedWindows.clear()
        composeRule.onNodeWithTag("back_to_now_button").performClick()
        composeRule.waitUntil(3000) {
            vm.viewportState.value.pendingJump == null &&
                Instant.ofEpochMilli(vm.viewportState.value.topTimeMs).atZone(ZoneId.of("UTC")).toLocalDate() == LocalDate.of(2026, 12, 15)
        }
        composeRule.waitForIdle()
        assertEquals(savedZoom, vm.viewportState.value.dpPerSecond, 1e-6)
        composeRule.onNodeWithTag("back_to_now_button").assertDoesNotExist()
        assertTrue(api.fetchedWindows.none { it.contains("2026-12-10") || it.contains("2026-12-11") })

        // 4. Touch drag away from now (past and future): Back to now stays HIDDEN while finger is still down!
        val root = hostView!!
        val cx = root.width * 0.55f
        val startY = root.height * 0.45f
        var t = SystemClock.uptimeMillis()
        val downT = t
        val downEv = MotionEvent.obtain(downT, t, MotionEvent.ACTION_DOWN, cx, startY, 0)
        root.dispatchTouchEvent(downEv)
        downEv.recycle()
        composeRule.mainClock.advanceTimeByFrame()

        // Huge drag downward (+1400px -> pulls past into view, moving "now" far below viewport) WITHOUT lifting finger
        var curY = startY
        repeat(10) {
            t += 16L
            curY += 140f
            val mv = MotionEvent.obtain(downT, t, MotionEvent.ACTION_MOVE, cx, curY, 0)
            root.dispatchTouchEvent(mv)
            mv.recycle()
            composeRule.mainClock.advanceTimeByFrame()
        }
        composeRule.waitForIdle()
        // Finger is STILL touching -> Back to now MUST NOT appear under the touching finger!
        composeRule.onNodeWithTag("back_to_now_button").assertDoesNotExist()

        t += 16L
        val upEv = MotionEvent.obtain(downT, t, MotionEvent.ACTION_UP, cx, curY, 0)
        root.dispatchTouchEvent(upEv)
        upEv.recycle()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitUntil(3000) {
            runCatching { composeRule.onNodeWithTag("back_to_now_button").assertIsDisplayed(); true }.getOrDefault(false)
        }

        // Return to now from past
        composeRule.onNodeWithTag("back_to_now_button").performClick()
        composeRule.waitUntil(3000) {
            vm.viewportState.value.pendingJump == null &&
                runCatching { composeRule.onNodeWithTag("back_to_now_button").assertDoesNotExist(); true }.getOrDefault(false)
        }

        // 5. Touch drag upward (-1400px -> scrolls forward into the future, moving "now" above viewport) WITHOUT lifting finger
        t = SystemClock.uptimeMillis()
        val futDownT = t
        curY = root.height * 0.75f
        val futDown = MotionEvent.obtain(futDownT, t, MotionEvent.ACTION_DOWN, cx, curY, 0)
        root.dispatchTouchEvent(futDown)
        futDown.recycle()
        composeRule.mainClock.advanceTimeByFrame()

        repeat(10) {
            t += 16L
            curY -= 140f
            val mv = MotionEvent.obtain(futDownT, t, MotionEvent.ACTION_MOVE, cx, curY, 0)
            root.dispatchTouchEvent(mv)
            mv.recycle()
            composeRule.mainClock.advanceTimeByFrame()
        }
        composeRule.waitForIdle()
        // Finger still down -> must NOT show yet
        composeRule.onNodeWithTag("back_to_now_button").assertDoesNotExist()

        t += 16L
        val futUp = MotionEvent.obtain(futDownT, t, MotionEvent.ACTION_UP, cx, curY, 0)
        root.dispatchTouchEvent(futUp)
        futUp.recycle()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitUntil(3000) {
            runCatching { composeRule.onNodeWithTag("back_to_now_button").assertIsDisplayed(); true }.getOrDefault(false)
        }

        composeRule.onNodeWithTag("back_to_now_button").performClick()
        composeRule.waitUntil(3000) {
            vm.viewportState.value.pendingJump == null &&
                runCatching { composeRule.onNodeWithTag("back_to_now_button").assertDoesNotExist(); true }.getOrDefault(false)
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "w360dp-h800dp-420dpi")
    fun `narrow phone large font entry detail sheet wraps long text, flags placeholder zero, expands metadata, and keeps footer inside screen`() {
        val longEntry = EntryItem(
            id = "e-long",
            space_id = "s1",
            action_id = "a1",
            created_by = "u1",
            mode = EntryMode.RETROSPECT,
            label = "Very long multi-word entry title that wraps gracefully across multiple lines on narrow screens",
            value = 0.0,
            start_time = "2026-12-06T23:10:05Z",
            end_time = "2026-12-07T01:25:15Z",
            entry_md = List(14) { idx ->
                "Paragraph $idx: Detailed reflection notes discussing pacing, recovery, and next steps."
            }.joinToString("\n\n"),
            metadata = buildJsonObject {
                put("placeholder", JsonPrimitive(true))
                put("source", JsonPrimitive("watch-sync"))
            },
            action_name = "Running",
            action_unit = "km",
            created_by_name = "Alex"
        )
        val noLabelEntry = EntryItem(
            id = "e-nolabel",
            space_id = "s1",
            action_id = "a1",
            created_by = "u1",
            mode = EntryMode.PROSPECT,
            label = null,
            value = 3.0,
            start_time = "2026-12-07T02:00:00Z",
            end_time = "2026-12-07T02:00:12Z",
            action_name = "Running",
            action_unit = "km",
            created_by_name = "Alex"
        )
        val api = RevFakeApi(
            spaces = mutableListOf(Space("s1", "Personal")),
            actionsBySpace = mutableMapOf("s1" to mutableListOf(ActionItem("a1", "s1", "Running", "km"))),
            entriesBySpace = mutableMapOf("s1" to mutableListOf(longEntry, noLabelEntry))
        )
        val nowMs = Instant.parse("2026-12-07T00:15:00Z").toEpochMilli()
        val vm = buildVm(api, nowIso = "2026-12-07T00:15:00Z")

        var hostView: View? = null
        mountApp(vm, nowMs, widthDp = 360, heightDp = 800, fontScale = 1.6f) { hostView = it }

        composeRule.waitUntil(3000) { !vm.timelineState.value.isLoading && vm.timelineState.value.records.size == 2 }
        composeRule.runOnUiThread {
            vm.openEntryDetail(vm.timelineState.value.records.first { it.spaceEntry.entry.id == "e-long" }.spaceEntry)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("entry_detail_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("entry_detail_title").assertTextContains("Very long multi-word", substring = true)
        composeRule.onNodeWithTag("entry_detail_context").assertTextContains("Personal · Running", substring = false)
        composeRule.onNodeWithTag("entry_value_placeholder_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("entry_detail_value").assertTextContains("0 km", substring = false)

        // Metadata starts collapsed, then expands to pretty JSON + Copy button
        composeRule.onNodeWithTag("entry_metadata_json").assertDoesNotExist()
        composeRule.onNodeWithTag("entry_metadata_toggle").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("entry_metadata_json").assertExists()
        composeRule.onNodeWithTag("copy_metadata_button").assertExists()

        // Pinned footer stays completely inside screen height even with long notes + fontScale = 1.6f
        val rootHeightPx = hostView!!.height.toFloat()
        val footerBounds = composeRule.onNodeWithTag("entry_detail_footer").fetchSemanticsNode().boundsInRoot
        val editBounds = composeRule.onNodeWithTag("edit_entry_button").fetchSemanticsNode().boundsInRoot
        val deleteBounds = composeRule.onNodeWithTag("delete_entry_button").fetchSemanticsNode().boundsInRoot
        assertTrue(footerBounds.bottom <= rootHeightPx + 1f)
        assertTrue(editBounds.bottom <= rootHeightPx + 1f)
        assertTrue(deleteBounds.bottom <= rootHeightPx + 1f)
        composeRule.onNodeWithTag("edit_entry_button").assertIsDisplayed()
        composeRule.onNodeWithTag("delete_entry_button").assertIsDisplayed()

        // Inspect unlabelled entry -> falls back to Action name without duplicating it in context
        composeRule.runOnUiThread {
            vm.openEntryDetail(vm.timelineState.value.records.first { it.spaceEntry.entry.id == "e-nolabel" }.spaceEntry)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("entry_detail_title").assertTextContains("Running", substring = false)
        composeRule.onNodeWithTag("entry_detail_context").assertTextContains("Personal", substring = false)
    }

    @Test
    fun `space presentation modes persist across launches per account and new spaces default to On`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = SharedPreferencesSpacePresentationStore(ctx)
        val api1 = RevFakeApi(
            spaces = mutableListOf(Space("s1", "One"), Space("s2", "Two")),
            actionsBySpace = mutableMapOf("s1" to mutableListOf(), "s2" to mutableListOf()),
            entriesBySpace = mutableMapOf("s1" to mutableListOf(), "s2" to mutableListOf()),
            profileId = "acct-alpha"
        )
        val vm1 = buildVm(api1, nowIso = "2026-12-07T08:00:00Z", userId = "acct-alpha", store = store)
        composeRule.waitUntil(3000) { vm1.timelineState.value.spaces.size == 2 && !vm1.timelineState.value.isLoading }
        vm1.setSpaceDisplayMode("s1", SpaceDisplayMode.BLOCK)
        vm1.setSpaceDisplayMode("s2", SpaceDisplayMode.OFF)

        // Simulate relaunch with newly joined s3
        val apiRelaunch = RevFakeApi(
            spaces = mutableListOf(Space("s1", "One"), Space("s2", "Two"), Space("s3", "Three")),
            actionsBySpace = mutableMapOf("s1" to mutableListOf(), "s2" to mutableListOf(), "s3" to mutableListOf()),
            entriesBySpace = mutableMapOf("s1" to mutableListOf(), "s2" to mutableListOf(), "s3" to mutableListOf()),
            profileId = "acct-alpha"
        )
        val vmAlpha2 = buildVm(apiRelaunch, nowIso = "2026-12-07T08:00:00Z", userId = "acct-alpha", store = SharedPreferencesSpacePresentationStore(ctx))
        composeRule.waitUntil(3000) { vmAlpha2.timelineState.value.spaces.size == 3 && !vmAlpha2.timelineState.value.isLoading }
        assertEquals(SpaceDisplayMode.BLOCK, vmAlpha2.timelineState.value.spaceModes["s1"])
        assertEquals(SpaceDisplayMode.OFF, vmAlpha2.timelineState.value.spaceModes["s2"])
        assertEquals(SpaceDisplayMode.ON, vmAlpha2.timelineState.value.spaceModes["s3"])

        // Different account starts with On defaults independently
        val apiBeta = RevFakeApi(
            spaces = apiRelaunch.spaces,
            actionsBySpace = apiRelaunch.actionsBySpace,
            entriesBySpace = apiRelaunch.entriesBySpace,
            profileId = "acct-beta"
        )
        val vmBeta = buildVm(apiBeta, nowIso = "2026-12-07T08:00:00Z", userId = "acct-beta", store = SharedPreferencesSpacePresentationStore(ctx))
        composeRule.waitUntil(3000) { vmBeta.timelineState.value.spaces.size == 3 && !vmBeta.timelineState.value.isLoading }
        assertEquals(SpaceDisplayMode.ON, vmBeta.timelineState.value.spaceModes["s1"])
        assertEquals(SpaceDisplayMode.ON, vmBeta.timelineState.value.spaceModes["s2"])
        assertEquals(SpaceDisplayMode.ON, vmBeta.timelineState.value.spaceModes["s3"])
    }

    @Test
    fun `frosted circular controls, rounded date pill, pass-through touches, and Back to now hysteresis + pinch stability work cleanly`() {
        val nowMs = Instant.parse("2026-12-07T08:00:00Z").toEpochMilli()
        val entryNearBottom = EntryItem(
            id = "e-gap-test",
            space_id = "s1",
            action_id = "a1",
            created_by = "u1",
            mode = EntryMode.RETROSPECT,
            label = "Between Controls Target",
            value = 10.0,
            start_time = "2026-12-07T12:30:00Z",
            end_time = "2026-12-07T13:20:00Z",
            action_name = "Focus",
            action_unit = "min"
        )
        val api = RevFakeApi(
            spaces = mutableListOf(Space("s1", "Personal", metadata = JsonObject(emptyMap()))),
            actionsBySpace = mutableMapOf("s1" to mutableListOf(ActionItem("a1", "s1", "Focus", "min"))),
            entriesBySpace = mutableMapOf("s1" to mutableListOf(entryNearBottom))
        )
        val vm = buildVm(api, nowIso = "2026-12-07T08:00:00Z")
        var hostView: View? = null
        mountApp(vm, nowMs) { hostView = it }

        composeRule.waitUntil(3000) { vm.timelineState.value.records.size == 1 && !vm.timelineState.value.isLoading }
        composeRule.waitForIdle()

        // 1. Top gradient field has zero visible text labels/bars, preserves TalkBack description
        composeRule.onNodeWithTag("daily_summary_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("daily_summary_gradient", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("summary_prospect_label").assertDoesNotExist()
        composeRule.onNodeWithTag("summary_retrospect_label").assertDoesNotExist()

        // 2. Date pill sits upper-right INSIDE timeline_canvas with >= 48dp height
        val canvasBounds = composeRule.onNodeWithTag("timeline_canvas").fetchSemanticsNode().boundsInRoot
        val dateBounds = composeRule.onNodeWithTag("selected_date_label").fetchSemanticsNode().boundsInRoot
        assertTrue(dateBounds.top >= canvasBounds.top)
        assertTrue(dateBounds.right <= canvasBounds.right)
        assertTrue(dateBounds.left > canvasBounds.center.x)
        val densityPx = hostView!!.resources.displayMetrics.density
        assertTrue(dateBounds.height >= 48f * densityPx - 1f)

        // 3. Four single-row floating controls have equal height (52dp), wider centered Spaces pill with visible text, Profile, Search & New entry circular
        val barBounds = composeRule.onNodeWithTag("bottom_controls_bar").fetchSemanticsNode().boundsInRoot
        val profileBounds = composeRule.onNodeWithTag("account_button").fetchSemanticsNode().boundsInRoot
        val spacesBounds = composeRule.onNodeWithTag("spaces_selector_button").fetchSemanticsNode().boundsInRoot
        val searchBounds = composeRule.onNodeWithTag("search_entries_button").fetchSemanticsNode().boundsInRoot
        val newBounds = composeRule.onNodeWithTag("new_entry_button").fetchSemanticsNode().boundsInRoot
        assertEquals(profileBounds.width, profileBounds.height, 1f)
        assertEquals(searchBounds.width, searchBounds.height, 1f)
        assertEquals(newBounds.width, newBounds.height, 1f)
        assertEquals(profileBounds.width, searchBounds.width, 1f)
        assertEquals(profileBounds.width, newBounds.width, 1f)
        assertEquals(profileBounds.height, spacesBounds.height, 1f)
        assertEquals(spacesBounds.height, newBounds.height, 1f)
        assertTrue("Spaces pill should be wider than circular Profile button", spacesBounds.width > profileBounds.width + 10f)
        composeRule.onNodeWithTag("spaces_selector_button").assertTextContains("Spaces")
        composeRule.onNodeWithContentDescription("Search entries").assertIsDisplayed()
        assertTrue(profileBounds.height >= 48f * densityPx - 1f)
        assertTrue(abs(spacesBounds.center.x - barBounds.center.x) <= 2f)
        assertTrue(spacesBounds.right < searchBounds.left)
        assertTrue(searchBounds.right < newBounds.left)

        // Touch in the gap between Profile and Spaces via root view reaches the timeline_canvas underneath!
        val gapX = (profileBounds.right + spacesBounds.left) / 2f
        val gapRootY = spacesBounds.center.y
        val rootViewForGap = hostView!!
        val gapT = SystemClock.uptimeMillis()
        val gapDown = MotionEvent.obtain(gapT, gapT, MotionEvent.ACTION_DOWN, gapX, gapRootY, 0)
        val gapUp = MotionEvent.obtain(gapT, gapT + 20L, MotionEvent.ACTION_UP, gapX, gapRootY, 0)
        composeRule.runOnUiThread {
            rootViewForGap.dispatchTouchEvent(gapDown)
            rootViewForGap.dispatchTouchEvent(gapUp)
        }
        gapDown.recycle()
        gapUp.recycle()
        composeRule.waitForIdle()
        // entryNearBottom spans 12:30..13:20 (right behind the bottom area at 08:00+4.5h)
        composeRule.onNodeWithText("Between Controls Target").assertIsDisplayed()
        vm.closeSheet()
        composeRule.waitForIdle()

        // 4. Back to now: reveals after initial gesture settles outside reveal margin,
        // stays steady during subsequent drag & pinch, and obeys hysteresis before dismissing
        val root = hostView!!
        val cx = root.width * 0.45f
        var t = SystemClock.uptimeMillis()
        var cy = root.height * 0.25f
        val d0 = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, cx, cy, 0)
        composeRule.runOnUiThread { root.dispatchTouchEvent(d0) }
        d0.recycle()
        composeRule.mainClock.advanceTimeByFrame()
        repeat(10) {
            t += 16L
            cy += 140f
            val mv = MotionEvent.obtain(d0.downTime, t, MotionEvent.ACTION_MOVE, cx, cy, 0)
            composeRule.runOnUiThread { root.dispatchTouchEvent(mv) }
            mv.recycle()
            composeRule.mainClock.advanceTimeByFrame()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("back_to_now_button").assertDoesNotExist() // waiting for initial gesture settle
        t += 16L
        val u0 = MotionEvent.obtain(d0.downTime, t, MotionEvent.ACTION_UP, cx, cy, 0)
        composeRule.runOnUiThread { root.dispatchTouchEvent(u0) }
        u0.recycle()
        composeRule.waitUntil(3000) {
            runCatching { composeRule.onNodeWithTag("back_to_now_button").assertIsDisplayed(); true }.getOrDefault(false)
        }
        // Canvas bounds never resize when Back to now animates in
        assertEquals(canvasBounds, composeRule.onNodeWithTag("timeline_canvas").fetchSemanticsNode().boundsInRoot)

        // Subsequent drag keeps Back to now visible steadily
        t = SystemClock.uptimeMillis()
        val dDrag = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, cx, root.height * 0.4f, 0)
        composeRule.runOnUiThread { root.dispatchTouchEvent(dDrag) }
        dDrag.recycle()
        composeRule.mainClock.advanceTimeByFrame()
        val mDrag = MotionEvent.obtain(dDrag.downTime, t + 16L, MotionEvent.ACTION_MOVE, cx, root.height * 0.4f + 60f, 0)
        composeRule.runOnUiThread { root.dispatchTouchEvent(mDrag) }
        mDrag.recycle()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("back_to_now_button").assertIsDisplayed()

        // Subsequent two-finger pinch while now remains outside ALSO keeps Back to now visible steadily
        val props = arrayOf(
            MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER },
            MotionEvent.PointerProperties().apply { id = 1; toolType = MotionEvent.TOOL_TYPE_FINGER }
        )
        fun two(yA: Float, yB: Float) = arrayOf(
            MotionEvent.PointerCoords().apply { x = cx; y = yA; pressure = 1f; size = 1f },
            MotionEvent.PointerCoords().apply { x = cx; y = yB; pressure = 1f; size = 1f }
        )
        val pDown = MotionEvent.obtain(
            dDrag.downTime, t + 32L,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            2, props, two(root.height * 0.4f + 60f, root.height * 0.6f), 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0
        )
        composeRule.runOnUiThread { root.dispatchTouchEvent(pDown) }
        pDown.recycle()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("back_to_now_button").assertIsDisplayed()

        val pUp1 = MotionEvent.obtain(
            dDrag.downTime, t + 48L,
            MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            2, props, two(root.height * 0.4f + 60f, root.height * 0.6f), 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0
        )
        composeRule.runOnUiThread { root.dispatchTouchEvent(pUp1) }
        pUp1.recycle()
        val pUp0 = MotionEvent.obtain(dDrag.downTime, t + 64L, MotionEvent.ACTION_UP, cx, root.height * 0.4f + 60f, 0)
        composeRule.runOnUiThread { root.dispatchTouchEvent(pUp0) }
        pUp0.recycle()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("back_to_now_button").assertIsDisplayed()

        // Hysteresis check: move now just inside viewport bottom (5% from bottom < 12% dismiss margin) -> stays visible
        val spanMs = vm.viewportState.value.visibleDurationMs()
        composeRule.runOnUiThread { vm.jumpToTimeMs(nowMs - (spanMs * 0.95).toLong()) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("back_to_now_button").assertIsDisplayed()

        // Move now past dismissal margin (30% from top -> well inside 12%..88%) -> dismisses cleanly
        composeRule.runOnUiThread { vm.jumpToTimeMs(nowMs - (spanMs * 0.30).toLong()) }
        composeRule.waitUntil(3000) {
            runCatching { composeRule.onNodeWithTag("back_to_now_button").assertDoesNotExist(); true }.getOrDefault(false)
        }
    }

    @Test
    fun `polish Req 1 header height tokens 88dp vs 56dp, cached gradient within day, and post-header zoom bounds`() {
        val entries = mutableListOf(
            EntryItem("e1", "s1", "a1", "u1", EntryMode.RETROSPECT, "Morning", 1.0, "2026-12-07T08:00:00Z", "2026-12-07T09:00:00Z", action_name = "Focus")
        )
        val api = RevFakeApi(
            spaces = mutableListOf(Space("s1", "Life")),
            actionsBySpace = mutableMapOf("s1" to mutableListOf(ActionItem("a1", "s1", "Focus"))),
            entriesBySpace = mutableMapOf("s1" to entries)
        )
        val nowIso = "2026-12-07T10:00:00Z"
        val nowMs = Instant.parse(nowIso).toEpochMilli()
        val vmStandard = buildVm(api, nowIso = nowIso)
        var hostStandard: View? = null
        mountApp(vmStandard, nowMs, widthDp = 411, heightDp = 915) { hostStandard = it }

        composeRule.waitUntil(3000) { !vmStandard.timelineState.value.isLoading }
        composeRule.waitForIdle()

        val densityPx = hostStandard!!.resources.displayMetrics.density
        val headerBounds = composeRule.onNodeWithTag("daily_summary_bar").fetchSemanticsNode().boundsInRoot
        val canvasBounds = composeRule.onNodeWithTag("timeline_canvas").fetchSemanticsNode().boundsInRoot
        assertEquals(DuospectHeaderTokens.DefaultHeight.value * densityPx, headerBounds.height, 2f)
        val overlapDp = (headerBounds.bottom - canvasBounds.top) / densityPx
        assertEquals(DuospectHeaderTokens.FadeOverlap.value, overlapDp, 1.5f)
        assertTrue("Overlap should sit in 12..16dp range (was $overlapDp)", overlapDp in 12f..16f)
        assertTrue(
            "Viewport height should reflect actual post-header timeline area (${canvasBounds.height / densityPx}dp)",
            abs(vmStandard.viewportState.value.viewportHeightDp - (canvasBounds.height / densityPx)) <= 1.5f
        )

        // Zoom bounds (5.5h .. 11h) measured against actual post-header viewport height
        val vpDp = vmStandard.viewportState.value.viewportHeightDp
        vmStandard.zoomByFactor(10.0, 0.5f)
        assertEquals(5.5, (vpDp / vmStandard.viewportState.value.dpPerSecond) / 3600.0, 0.05)
        vmStandard.zoomByFactor(0.1, 0.5f)
        assertEquals(11.0, (vpDp / vmStandard.viewportState.value.dpPerSecond) / 3600.0, 0.05)

        // Same-day scroll and pinch do not recompute daily summary gradient stops
        TimelineTraceCounters.enabled = true
        TimelineTraceCounters.reset()
        vmStandard.scrollByViewportFraction(0.10)
        vmStandard.zoomByFactor(1.15, 0.5f)
        composeRule.waitForIdle()
        assertEquals(0, TimelineTraceCounters.dailySummaryComputations.get())
        TimelineTraceCounters.enabled = false

        // Short screen breakpoint check via token
        assertEquals(88.dp, DuospectHeaderTokens.DefaultHeight)
        assertEquals(56.dp, DuospectHeaderTokens.ShortScreenHeight)
        assertEquals(DuospectHeaderTokens.ShortScreenHeight, DuospectHeaderTokens.resolveHeaderHeight(560.dp))
        assertEquals(DuospectHeaderTokens.DefaultHeight, DuospectHeaderTokens.resolveHeaderHeight(640.dp))
    }

    @Test
    @Config(sdk = [35], qualifiers = "w360dp-h560dp-420dpi")
    fun `polish Req 1 short screen below 640dp reduces header height to 56dp`() {
        val api = RevFakeApi(
            spaces = mutableListOf(Space("s1", "Life")),
            actionsBySpace = mutableMapOf("s1" to mutableListOf(ActionItem("a1", "s1", "Focus"))),
            entriesBySpace = mutableMapOf("s1" to mutableListOf())
        )
        val nowIso = "2026-12-07T10:00:00Z"
        val nowMs = Instant.parse(nowIso).toEpochMilli()
        val vmShort = buildVm(api, nowIso = nowIso)
        var hostShort: View? = null
        mountApp(vmShort, nowMs, widthDp = 360, heightDp = 560) { hostShort = it }
        composeRule.waitUntil(3000) { !vmShort.timelineState.value.isLoading }
        composeRule.waitForIdle()
        val densityPx = hostShort!!.resources.displayMetrics.density
        val shortHeaderBounds = composeRule.onNodeWithTag("daily_summary_bar").fetchSemanticsNode().boundsInRoot
        assertEquals(DuospectHeaderTokens.ShortScreenHeight.value * densityPx, shortHeaderBounds.height, 2f)
    }

    @Test
    fun `polish Req 4 empty time tap yesterday 18_30 Retrospect, tomorrow 09_00 Prospect, at now Retrospect, zero writes`() {
        val existing = EntryItem(
            id = "e-keep",
            space_id = "s1",
            action_id = "a1",
            created_by = "u1",
            mode = EntryMode.RETROSPECT,
            label = "Existing Block",
            value = 1.0,
            start_time = "2026-12-07T08:00:00Z",
            end_time = "2026-12-07T09:00:00Z",
            action_name = "Focus"
        )
        val api = RevFakeApi(
            spaces = mutableListOf(Space("s1", "Life")),
            actionsBySpace = mutableMapOf("s1" to mutableListOf(ActionItem("a1", "s1", "Focus"))),
            entriesBySpace = mutableMapOf("s1" to mutableListOf(existing))
        )
        val nowIso = "2026-12-07T12:00:00Z"
        val nowMs = Instant.parse(nowIso).toEpochMilli()
        val vm = buildVm(api, nowIso = nowIso)
        var hostView: View? = null
        mountApp(vm, nowMs) { hostView = it }

        composeRule.waitUntil(3000) { !vm.timelineState.value.isLoading }
        composeRule.waitForIdle()

        val density = hostView!!.resources.displayMetrics.density
        val canvasBounds = composeRule.onNodeWithTag("timeline_canvas").fetchSemanticsNode().boundsInRoot

        fun tapCanvasAtInstant(targetIso: String) {
            val targetMs = Instant.parse(targetIso).toEpochMilli()
            // Position target roughly in the middle of the timeline so we tap empty vertical space safely
            val spanMs = vm.viewportState.value.visibleDurationMs()
            vm.jumpToTimeMs(targetMs - spanMs / 2L)
            composeRule.waitForIdle()
            val topMs = vm.viewportState.value.topTimeMs
            val pxPerMs = (vm.viewportState.value.dpPerSecond * density) / 1000.0
            val tapYLocal = TimelineCoordinateMath.timeToY(targetMs, topMs, pxPerMs)
            val tapXRoot = canvasBounds.left + canvasBounds.width * 0.65f
            val tapYRoot = canvasBounds.top + tapYLocal
            val t = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, tapXRoot, tapYRoot, 0)
            val up = MotionEvent.obtain(t, t + 24L, MotionEvent.ACTION_UP, tapXRoot, tapYRoot, 0)
            composeRule.runOnUiThread {
                hostView!!.dispatchTouchEvent(down)
                hostView!!.dispatchTouchEvent(up)
            }
            down.recycle()
            up.recycle()
            composeRule.waitForIdle()
        }

        // 1. Tap yesterday 18:30 -> Retrospect draft with ~18:30 instant and ZERO server writes
        tapCanvasAtInstant("2026-12-06T18:30:00Z")
        val yestForm = (vm.sheetState.value as EntrySheetState.Form).form
        assertEquals(EntryMode.RETROSPECT, yestForm.mode)
        assertTrue(abs(yestForm.startInstant.toEpochMilli() - Instant.parse("2026-12-06T18:30:00Z").toEpochMilli()) <= 120_000L)
        assertTrue(api.createdEntryPayloads.isEmpty())
        vm.closeSheet()
        composeRule.waitForIdle()

        // 2. Tap tomorrow 09:00 -> Prospect draft with ~09:00 instant
        tapCanvasAtInstant("2026-12-08T09:00:00Z")
        val tmrwForm = (vm.sheetState.value as EntrySheetState.Form).form
        assertEquals(EntryMode.PROSPECT, tmrwForm.mode)
        assertTrue(abs(tmrwForm.startInstant.toEpochMilli() - Instant.parse("2026-12-08T09:00:00Z").toEpochMilli()) <= 120_000L)
        vm.closeSheet()
        composeRule.waitForIdle()

        // 3. Direct call / tap right at now -> Retrospect, and floating New entry button -> now + Retrospect
        vm.openNewEntryAtTime(nowMs)
        val atNowForm = (vm.sheetState.value as EntrySheetState.Form).form
        assertEquals(EntryMode.RETROSPECT, atNowForm.mode)
        assertEquals(Instant.ofEpochMilli(nowMs), atNowForm.startInstant)
        vm.closeSheet()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("new_entry_button").performClick()
        composeRule.waitForIdle()
        val fabForm = (vm.sheetState.value as EntrySheetState.Form).form
        assertEquals(EntryMode.RETROSPECT, fabForm.mode)
        assertEquals(Instant.ofEpochMilli(nowMs), fabForm.startInstant)
        vm.closeSheet()
        composeRule.waitForIdle()

        // 4. Existing entry keeps its detail tap behavior (08:00..09:00 dec 7)
        vm.jumpToTimeMs(Instant.parse("2026-12-07T07:00:00Z").toEpochMilli())
        composeRule.waitForIdle()
        val entryBounds = composeRule.onNodeWithTag("timeline_entry_e-keep").fetchSemanticsNode().boundsInRoot
        val tHit = SystemClock.uptimeMillis()
        val dHit = MotionEvent.obtain(tHit, tHit, MotionEvent.ACTION_DOWN, entryBounds.center.x, entryBounds.center.y, 0)
        val uHit = MotionEvent.obtain(tHit, tHit + 20L, MotionEvent.ACTION_UP, entryBounds.center.x, entryBounds.center.y, 0)
        composeRule.runOnUiThread {
            hostView!!.dispatchTouchEvent(dHit)
            hostView!!.dispatchTouchEvent(uHit)
        }
        dHit.recycle()
        uHit.recycle()
        composeRule.waitForIdle()
        assertTrue(vm.sheetState.value is EntrySheetState.Detail)
        vm.closeSheet()

        // 5. Drag gesture on empty space NEVER creates draft
        val tDrag = SystemClock.uptimeMillis()
        val cx = canvasBounds.left + canvasBounds.width * 0.7f
        val dDrag = MotionEvent.obtain(tDrag, tDrag, MotionEvent.ACTION_DOWN, cx, canvasBounds.center.y, 0)
        val mDrag = MotionEvent.obtain(tDrag, tDrag + 16L, MotionEvent.ACTION_MOVE, cx, canvasBounds.center.y + 80f, 0)
        val uDrag = MotionEvent.obtain(tDrag, tDrag + 32L, MotionEvent.ACTION_UP, cx, canvasBounds.center.y + 80f, 0)
        composeRule.runOnUiThread {
            hostView!!.dispatchTouchEvent(dDrag)
            hostView!!.dispatchTouchEvent(mDrag)
            hostView!!.dispatchTouchEvent(uDrag)
        }
        dDrag.recycle()
        mDrag.recycle()
        uDrag.recycle()
        composeRule.waitForIdle()
        assertEquals(EntrySheetState.Closed, vm.sheetState.value)
        assertTrue(api.createdEntryPayloads.isEmpty())
    }

    @Test
    fun `polish Req 6 and 7 trimmed copy, calendar plus accessible label, and reduced motion helper`() {
        val api = RevFakeApi(
            spaces = mutableListOf(Space("s1", "Life")),
            actionsBySpace = mutableMapOf("s1" to mutableListOf(ActionItem("a1", "s1", "Focus"))),
            entriesBySpace = mutableMapOf("s1" to mutableListOf())
        )
        val nowMs = Instant.parse("2026-12-07T09:00:00Z").toEpochMilli()
        val vm = buildVm(api, nowIso = "2026-12-07T09:00:00Z")
        mountApp(vm, nowMs)
        composeRule.waitUntil(3000) { !vm.timelineState.value.isLoading }
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription("New entry").assertIsDisplayed()
        composeRule.onNodeWithTag("spaces_selector_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("space_selector_sheet").assertIsDisplayed()
        composeRule.onNodeWithText("Show individual entries (On), continuous blocks (Block), or hide (Off).").assertDoesNotExist()
        composeRule.onNodeWithText("Life").assertIsDisplayed()

        // Reduced motion collapses transition durations cleanly to 0ms
        assertEquals(200, DuospectMotion.effectiveDurationMs(DuospectMotion.STEP_DURATION_MS, reducedMotion = false))
        assertEquals(0, DuospectMotion.effectiveDurationMs(DuospectMotion.STEP_DURATION_MS, reducedMotion = true))
    }
}
