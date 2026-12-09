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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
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
import com.example.data.model.OperationSuccessResponse
import com.example.data.model.Profile
import com.example.data.model.Space
import com.example.data.model.SpaceMember
import com.example.data.repo.DuospectRepository
import com.example.domain.TimelineCoordinateMath
import com.example.domain.TimelineEngine
import com.example.ui.components.ActionManagerOverlay
import com.example.ui.components.EntryBottomSheets
import com.example.ui.components.SpaceManagerOverlay
import com.example.ui.screens.SignInScreen
import com.example.ui.screens.TimelineScreen
import com.example.ui.theme.DuospectTheme
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    var spaces: MutableList<Space> = mutableListOf(
        Space(id = "s1", name = "Personal", space_md = "Personal log", invite_code = "LIFE1234"),
        Space(id = "s2", name = "Partner", space_md = "", invite_code = "PART5678")
    )
    var inviteJoinableSpaces: MutableMap<String, Space> = mutableMapOf(
        "STUDIO99" to Space(id = "s-studio", name = "Studio", space_md = "Studio notes", invite_code = "STUDIO99")
    )
    var membersBySpace: MutableMap<String, MutableList<SpaceMember>> = mutableMapOf(
        "s1" to mutableListOf(SpaceMember(user_id = "u1", display_name = "Alex")),
        "s2" to mutableListOf(
            SpaceMember(user_id = "u1", display_name = "Alex"),
            SpaceMember(user_id = "u2", display_name = "Sam")
        )
    )
    var actionsBySpace: MutableMap<String, MutableList<ActionItem>> = mutableMapOf(
        "s1" to mutableListOf(ActionItem(id = "a1", space_id = "s1", name = "Running", unit = "km")),
        "s2" to mutableListOf()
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
    var failActionSaveMessage: String? = null
    var delayForDateIso: Pair<String, Long>? = null
    var nextIdCounter = 1

    override suspend fun getProfile() = Profile(id = "u1", display_name = "Alex")
    override suspend fun listSpaces() = spaces.toList()

    override suspend fun getSpace(spaceId: String): Space {
        return spaces.firstOrNull { it.id == spaceId }
            ?: throw ApiHttpException(404, "Space not found")
    }

    override suspend fun createSpace(name: String): Space {
        val id = "s-created-${nextIdCounter++}"
        val space = Space(
            id = id,
            name = name.trim(),
            space_md = "",
            invite_code = "NEW12345".take(8)
        )
        spaces.add(space)
        membersBySpace[id] = mutableListOf(SpaceMember(user_id = "u1", display_name = "Alex"))
        actionsBySpace[id] = mutableListOf()
        entriesBySpace[id] = mutableListOf()
        return space
    }

    override suspend fun updateSpace(payload: JsonObject): Space {
        val spaceId = payload["space_id"]?.jsonPrimitive?.content ?: throw ApiHttpException(400, "space_id required")
        val idx = spaces.indexOfFirst { it.id == spaceId }
        if (idx < 0) throw ApiHttpException(404, "Space not found")
        val existing = spaces[idx]
        val name = payload["name"]?.jsonPrimitive?.content
        val spaceMd = payload["space_md"]?.jsonPrimitive?.content
        val updatedMeta = if (payload.containsKey("metadata")) {
            payload["metadata"]?.jsonObject ?: JsonObject(emptyMap())
        } else {
            existing.metadata
        }
        val updated = existing.copy(
            name = name ?: existing.name,
            space_md = spaceMd ?: existing.space_md,
            metadata = updatedMeta
        )
        spaces[idx] = updated
        return updated
    }

    override suspend fun joinSpace(inviteCode: String): Space {
        val code = inviteCode.trim()
        val found = inviteJoinableSpaces[code]
            ?: spaces.firstOrNull { it.invite_code == code }
            ?: throw ApiHttpException(404, "No space matches invite code $code")
        if (spaces.none { it.id == found.id }) {
            spaces.add(found)
            membersBySpace.getOrPut(found.id) { mutableListOf() }.add(
                SpaceMember(user_id = "u1", display_name = "Alex")
            )
        }
        return found
    }

    override suspend fun leaveSpace(spaceId: String): OperationSuccessResponse {
        val removed = spaces.removeAll { it.id == spaceId }
        if (!removed) throw ApiHttpException(404, "Space not found")
        membersBySpace[spaceId]?.removeAll { it.user_id == "u1" }
        return OperationSuccessResponse(success = true)
    }

    override suspend fun listMembers(spaceId: String): List<SpaceMember> {
        return membersBySpace[spaceId].orEmpty().toList()
    }

    override suspend fun listActions(spaceId: String): List<ActionItem> {
        if (spaceId in failActionSpaces) {
            throw ApiHttpException(500, "Failed to load actions for $spaceId")
        }
        return actionsBySpace[spaceId].orEmpty().toList()
    }

    override suspend fun createAction(payload: JsonObject): ActionItem {
        failActionSaveMessage?.let { throw ApiHttpException(400, it) }
        val spaceId = payload["space_id"]?.jsonPrimitive?.content
            ?: throw ApiHttpException(400, "space_id required")
        val name = payload["name"]?.jsonPrimitive?.content?.trim().orEmpty()
        val existingList = actionsBySpace.getOrPut(spaceId) { mutableListOf() }
        if (existingList.any { it.name.equals(name, ignoreCase = true) }) {
            throw ApiHttpException(409, "An action with this name already exists in this space")
        }
        val unitEl = payload["unit"]
        val unit = if (unitEl == null || unitEl is JsonNull) null else unitEl.jsonPrimitive.content
        val md = payload["action_md"]?.jsonPrimitive?.content.orEmpty()
        val meta = payload["metadata"]?.jsonObject ?: JsonObject(emptyMap())
        val item = ActionItem(
            id = "a-created-${nextIdCounter++}",
            space_id = spaceId,
            name = name,
            unit = unit,
            action_md = md,
            metadata = meta
        )
        existingList.add(item)
        return item
    }

    override suspend fun updateAction(payload: JsonObject): ActionItem {
        failActionSaveMessage?.let { throw ApiHttpException(400, it) }
        val actionId = payload["action_id"]?.jsonPrimitive?.content
            ?: throw ApiHttpException(400, "action_id required")
        for ((_, list) in actionsBySpace) {
            val idx = list.indexOfFirst { it.id == actionId }
            if (idx >= 0) {
                val existing = list[idx]
                val newName = payload["name"]?.jsonPrimitive?.content?.trim() ?: existing.name
                if (list.any { it.id != actionId && it.name.equals(newName, ignoreCase = true) }) {
                    throw ApiHttpException(409, "An action with this name already exists in this space")
                }
                val newUnit = if (payload.containsKey("unit")) {
                    val u = payload["unit"]
                    if (u == null || u is JsonNull) null else u.jsonPrimitive.content
                } else {
                    existing.unit
                }
                val hasLinkedEntries = entriesBySpace.values.flatten().any { it.action_id == actionId }
                if (hasLinkedEntries && newUnit != existing.unit) {
                    throw ApiHttpException(400, "Cannot modify unit while entries already exist for this action")
                }
                val newMd = payload["action_md"]?.jsonPrimitive?.content ?: existing.action_md
                val newMeta = payload["metadata"]?.jsonObject ?: existing.metadata
                val updated = existing.copy(
                    name = newName,
                    unit = newUnit,
                    action_md = newMd,
                    metadata = newMeta
                )
                list[idx] = updated
                return updated
            }
        }
        throw ApiHttpException(404, "Action not found")
    }

    override suspend fun deleteAction(actionId: String): OperationSuccessResponse {
        val hasLinkedEntries = entriesBySpace.values.flatten().any { it.action_id == actionId }
        if (hasLinkedEntries) {
            throw ApiHttpException(409, "Cannot delete action while entries still reference it.")
        }
        for ((_, list) in actionsBySpace) {
            if (list.removeAll { it.id == actionId }) return OperationSuccessResponse(success = true)
        }
        throw ApiHttpException(404, "Action not found")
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
        val spaceId = payload["space_id"]?.jsonPrimitive?.content ?: "s1"
        val actionId = payload["action_id"]?.jsonPrimitive?.content ?: "a1"
        val action = actionsBySpace[spaceId]?.firstOrNull { it.id == actionId }
        val modeRaw = payload["mode"]?.jsonPrimitive?.content ?: "retrospect"
        val mode = EntryMode.entries.firstOrNull { it.apiValue == modeRaw } ?: EntryMode.RETROSPECT
        val labelEl = payload["label"]
        val label = if (labelEl == null || labelEl is JsonNull) null else labelEl.jsonPrimitive.content
        val value = payload["value"]?.jsonPrimitive?.doubleOrNull ?: 1.0
        val start = payload["start_time"]?.jsonPrimitive?.content ?: "2026-12-07T10:00:00Z"
        val end = payload["end_time"]?.jsonPrimitive?.content ?: "2026-12-07T10:30:00Z"
        val mdEl = payload["entry_md"]
        val entryMd = if (mdEl == null || mdEl is JsonNull) null else mdEl.jsonPrimitive.content
        val meta = payload["metadata"]?.jsonObject ?: JsonObject(emptyMap())
        val item = EntryItem(
            id = "e-new-${nextIdCounter++}",
            space_id = spaceId,
            action_id = actionId,
            created_by = "u1",
            mode = mode,
            label = label,
            value = value,
            start_time = start,
            end_time = end,
            entry_md = entryMd,
            metadata = meta,
            action_name = action?.name,
            action_unit = action?.unit,
            created_by_name = "Alex"
        )
        entriesBySpace.getOrPut(spaceId) { mutableListOf() }.add(item)
        return item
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

    override suspend fun deleteEntry(entryId: String): DeleteEntryResponse {
        for ((_, list) in entriesBySpace) {
            list.removeAll { it.id == entryId }
        }
        return DeleteEntryResponse(success = true, id = entryId)
    }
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
                        onActiveDateChanged = vm::onActiveDateChanged,
                        onJumpToDate = vm::jumpToDate,
                        onJumpToNow = vm::requestSmoothReturnToNow,
                        onZoomByFactor = vm::zoomByFactor,
                        onScrollByViewportFraction = vm::scrollByViewportFraction,
                        onRefresh = { vm.refreshTimeline(true) },
                        onNewEntryClick = vm::openNewEntrySheet,
                        onEntryClick = vm::openEntryDetail,
                        onSpaceBlockClick = vm::openSpaceBlockDetail,
                        onAmbiguousCandidatesClick = vm::openCandidatePicker,
                        onSetSpaceDisplayMode = vm::setSpaceDisplayMode,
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

        composeRule.onNodeWithTag("daily_summary_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("spaces_selector_button").assertIsDisplayed()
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
            spaces = mutableListOf(Space("s1", "Personal"), Space("s2", "Work"))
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
            spaces = mutableListOf(Space("s1", "Personal"))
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
        val a1 = ((vm.sheetState.value as EntrySheetState.Form).form.actionsState as ActionsLoadState.Loaded)
            .actions.first { it.id == "a1" }
        vm.onActionSuggestionSelected(a1)
        vm.updateForm { it.copy(valueText = "5", labelText = "Evening Tempo") }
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

    private fun mountFullSignedInApp(vm: DuospectViewModel, nowMs: Long) {
        composeRule.setContent {
            DuospectTheme {
                Box(modifier = Modifier.size(411.dp, 915.dp)) {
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

    @Test
    fun `acceptance workflow creates Cycling with unit and color, saves entry, updates timeline color, then clears color`() {
        val api = FakeDuospectApi().apply {
            spaces = mutableListOf(Space(id = "s-life", name = "Life", invite_code = "LIFE0001"))
            actionsBySpace = mutableMapOf(
                "s-life" to mutableListOf(
                    ActionItem(id = "a1", space_id = "s-life", name = "Running", unit = "km")
                )
            )
            entriesBySpace = mutableMapOf("s-life" to mutableListOf())
        }
        val nowIso = "2026-12-07T08:30:00Z"
        val nowMs = Instant.parse(nowIso).toEpochMilli()
        val vm = createViewModel(api, nowIso = nowIso)
        mountFullSignedInApp(vm, nowMs)

        composeRule.waitUntil(timeoutMillis = 3000) {
            !vm.timelineState.value.isLoading && vm.timelineState.value.spaces.size == 1
        }
        composeRule.waitForIdle()

        // 1. Open New Entry -> Life is preselected because there is only one Space
        composeRule.onNodeWithTag("new_entry_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3000) {
            (vm.sheetState.value as? EntrySheetState.Form)?.form?.actionsState is ActionsLoadState.Loaded
        }
        composeRule.waitForIdle()
        assertEquals("s-life", (vm.sheetState.value as EntrySheetState.Form).form.selectedSpaceId)

        // Enter draft label, value, notes, and times across steps, then return to Step 1
        val start = Instant.parse("2026-12-07T08:00:00Z")
        val end = Instant.parse("2026-12-07T09:00:00Z")
        composeRule.onNodeWithTag("entry_step_value_label").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("entry_label_input").performTextInput("River loop")
        vm.updateForm { it.copy(startInstant = start, endInstant = end, valueText = "25", valueManuallyEdited = true, entryMdText = "Windy") }
        composeRule.onNodeWithTag("entry_step_space_action").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // 2. Type missing Action "Cycling" and tap Create ‘Cycling’…
        composeRule.onNodeWithTag("action_autocomplete_input").performTextInput("Cycling")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("actions_no_match_box").assertIsDisplayed()
        composeRule.onNodeWithTag("create_action_suggestion_row").assertIsDisplayed()
        composeRule.onNodeWithTag("create_action_suggestion_row")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // 3. Action Manager opens in Create mode with Life and Cycling prefilled
        assertTrue(vm.actionManagerState.value is ActionManagerState.Open)
        composeRule.onNodeWithTag("action_manager_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("action_form_unit_input").performTextInput("km")
        composeRule.onNodeWithTag("color_swatch_#64A8FF").performClick()
        composeRule.onNodeWithTag("action_form_save_button").performClick()

        // 4. Returned directly to entry drawer with Cycling selected, unit km shown, draft preserved, entry NOT submitted yet
        composeRule.waitUntil(timeoutMillis = 3000) {
            vm.actionManagerState.value is ActionManagerState.Closed &&
                vm.sheetState.value is EntrySheetState.Form
        }
        composeRule.waitForIdle()
        val returnedForm = (vm.sheetState.value as EntrySheetState.Form).form
        assertEquals("s-life", returnedForm.selectedSpaceId)
        assertEquals("Cycling", returnedForm.actionQueryText)
        assertEquals("River loop", returnedForm.labelText)
        assertEquals("25", returnedForm.valueText)
        assertEquals(start, returnedForm.startInstant)
        assertEquals(end, returnedForm.endInstant)
        assertEquals("Windy", returnedForm.entryMdText)
        assertTrue(api.entriesBySpace["s-life"]!!.isEmpty())
        val cyclingId = returnedForm.selectedActionId!!
        composeRule.onNodeWithTag("selected_action_unit_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("selected_action_color_dot").assertIsDisplayed()

        // 5. Save the entry -> visible on timeline with #64A8FF
        composeRule.onNodeWithTag("save_entry_button")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(timeoutMillis = 3000) {
            vm.sheetState.value is EntrySheetState.Closed &&
                vm.timelineState.value.records.size == 1
        }
        composeRule.waitForIdle()
        val savedEntry = vm.timelineState.value.records.first().spaceEntry.entry
        assertEquals(cyclingId, savedEntry.action_id)
        assertEquals(Color(0xFF64A8FF), vm.timelineState.value.actionColorsById[cyclingId])
        composeRule.onNodeWithTag("timeline_entry_${savedEntry.id}").assertIsDisplayed()

        // 6. Change Cycling's color in Action Manager -> timeline color updates without rewriting entries
        val entriesBeforeColorEdit = api.entriesBySpace["s-life"]!!.toList()
        composeRule.onNodeWithTag("account_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("manage_actions_button")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(timeoutMillis = 3000) {
            (vm.actionManagerState.value as? ActionManagerState.Open)?.actionsState is ActionsLoadState.Loaded
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("action_manager_item_$cyclingId").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("action_detail_edit_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("color_swatch_#34D399").performClick()
        composeRule.onNodeWithTag("action_form_save_button").performClick()

        composeRule.waitUntil(timeoutMillis = 3000) {
            vm.timelineState.value.actionColorsById[cyclingId] == Color(0xFF34D399)
        }
        assertEquals(entriesBeforeColorEdit, api.entriesBySpace["s-life"])

        // 7. Clear Cycling's color -> falls back to monochrome (removed from actionColorsById)
        composeRule.onNodeWithTag("action_detail_edit_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("action_clear_color_button").performClick()
        composeRule.onNodeWithTag("action_form_save_button").performClick()

        composeRule.waitUntil(timeoutMillis = 3000) {
            !vm.timelineState.value.actionColorsById.containsKey(cyclingId)
        }
    }

    @Test
    fun `canceling or switching target space in create-and-return and free-text validation work cleanly`() {
        val api = FakeDuospectApi()
        val nowMs = Instant.parse("2026-12-07T08:30:00Z").toEpochMilli()
        val vm = createViewModel(api, nowIso = "2026-12-07T08:30:00Z")
        mountFullSignedInApp(vm, nowMs)

        composeRule.waitUntil(timeoutMillis = 3000) {
            vm.timelineState.value.spaces.size == 2 && !vm.timelineState.value.isLoading
        }

        // Open New Entry, select s1 ("Personal"), enter draft
        vm.openNewEntrySheet()
        vm.onFormSpaceSelected("s1")
        composeRule.waitUntil(timeoutMillis = 3000) {
            (vm.sheetState.value as? EntrySheetState.Form)?.form?.actionsState is ActionsLoadState.Loaded
        }
        vm.updateForm { it.copy(labelText = "Keep draft") }

        // Free text alone cannot be submitted
        vm.onActionQueryChanged("NonExistentAction")
        vm.submitForm()
        val invalidForm = (vm.sheetState.value as EntrySheetState.Form).form
        assertTrue(invalidForm.fieldErrors.containsKey("action"))
        assertEquals("Keep draft", invalidForm.labelText)

        // Open create-and-return, temporarily change space to s2, then cancel -> returns to original s1 and draft
        vm.openCreateActionFromEntryForm("Swim")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("action_form_space_s2").performClick()
        composeRule.onNodeWithTag("action_form_cancel_button").performClick()
        composeRule.waitForIdle()
        val restored = (vm.sheetState.value as EntrySheetState.Form).form
        assertEquals("s1", restored.selectedSpaceId)
        assertEquals("Keep draft", restored.labelText)
        assertNull(restored.selectedActionId)

        // Open create-and-return again, switch space to s2 and save -> returns with owning space s2 selected!
        vm.openCreateActionFromEntryForm("Swim")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("action_form_space_s2").performClick()
        composeRule.onNodeWithTag("action_form_save_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3000) {
            vm.actionManagerState.value is ActionManagerState.Closed &&
                vm.sheetState.value is EntrySheetState.Form
        }
        val switchedForm = (vm.sheetState.value as EntrySheetState.Form).form
        assertEquals("s2", switchedForm.selectedSpaceId)
        assertEquals("Swim", switchedForm.actionQueryText)
        assertEquals("Keep draft", switchedForm.labelText)

        // Changing Space back to s1 clears incompatible s2 action selection
        vm.onFormSpaceSelected("s1")
        val afterSpaceChange = (vm.sheetState.value as EntrySheetState.Form).form
        assertEquals("s1", afterSpaceChange.selectedSpaceId)
        assertNull(afterSpaceChange.selectedActionId)
        assertEquals("", afterSpaceChange.actionQueryText)
    }

    @Test
    fun `action manager handles duplicates across spaces, unrelated metadata, blocked delete, and blocked unit edit`() {
        val existingMeta = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"color":"#FBBF24","custom_tag":"track","nested":{"lap":4}}"""
        ).jsonObject
        val api = FakeDuospectApi().apply {
            actionsBySpace["s1"] = mutableListOf(
                ActionItem(
                    id = "a1",
                    space_id = "s1",
                    name = "Running",
                    unit = "km",
                    action_md = "Original",
                    metadata = existingMeta
                )
            )
            actionsBySpace["s2"] = mutableListOf()
        }
        val nowMs = Instant.parse("2026-12-07T08:30:00Z").toEpochMilli()
        val vm = createViewModel(api, nowIso = "2026-12-07T08:30:00Z")
        mountFullSignedInApp(vm, nowMs)

        composeRule.waitUntil(timeoutMillis = 3000) {
            vm.timelineState.value.spaces.size == 2 && !vm.timelineState.value.isLoading
        }

        vm.openActionManager("s1")
        composeRule.waitUntil(timeoutMillis = 3000) {
            (vm.actionManagerState.value as? ActionManagerState.Open)?.actionsState is ActionsLoadState.Loaded
        }

        // Duplicate name in same space s1 -> inline rejection
        vm.openActionCreateForm("s1")
        vm.updateActionForm { it.copy(nameText = "running") }
        vm.submitActionForm()
        composeRule.waitUntil(timeoutMillis = 3000) {
            val form = ((vm.actionManagerState.value as? ActionManagerState.Open)?.subScreen as? ActionManagerSubScreen.Form)?.form
            form != null && !form.isSubmitting && form.submitError != null
        }
        val dupForm = ((vm.actionManagerState.value as ActionManagerState.Open).subScreen as ActionManagerSubScreen.Form).form
        assertTrue(dupForm.fieldErrors.containsKey("name"))

        // Same name in different space s2 -> succeeds!
        vm.updateActionForm { it.copy(selectedSpaceId = "s2", nameText = "Running", fieldErrors = emptyMap(), submitError = null) }
        vm.submitActionForm()
        composeRule.waitUntil(timeoutMillis = 3000) {
            (vm.actionManagerState.value as? ActionManagerState.Open)?.subScreen is ActionManagerSubScreen.Detail
        }
        assertEquals(1, api.actionsBySpace["s2"]!!.size)

        // Switch back to s1 and open a1 (linked to entry e1)
        vm.selectActionManagerSpace("s1")
        composeRule.waitUntil(timeoutMillis = 3000) {
            val st = (vm.actionManagerState.value as? ActionManagerState.Open)?.actionsState
            st is ActionsLoadState.Loaded && st.actions.any { it.id == "a1" }
        }
        val running = api.actionsBySpace["s1"]!!.first()
        vm.openActionDetail(running)
        composeRule.waitForIdle()

        // Blocked deletion -> inline error, Action & entry remain intact
        composeRule.onNodeWithTag("action_detail_delete_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_delete_action_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(timeoutMillis = 3000) {
            val d = (vm.actionManagerState.value as? ActionManagerState.Open)?.subScreen as? ActionManagerSubScreen.Detail
            d?.deleteError != null
        }
        composeRule.onNodeWithTag("action_delete_error").assertIsDisplayed()
        assertEquals(1, api.actionsBySpace["s1"]!!.size)
        assertEquals(1, api.entriesBySpace["s1"]!!.size)

        // Blocked unit edit -> inline unit error + preserves other edits + revert unit saves nested metadata!
        composeRule.onNodeWithTag("action_detail_edit_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("action_form_unit_input").performTextClearance()
        composeRule.onNodeWithTag("action_form_unit_input").performTextInput("mi")
        composeRule.onNodeWithTag("color_swatch_#64A8FF").performClick()
        composeRule.onNodeWithTag("action_form_save_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3000) {
            val f = ((vm.actionManagerState.value as? ActionManagerState.Open)?.subScreen as? ActionManagerSubScreen.Form)?.form
            f != null && !f.isSubmitting && f.fieldErrors.containsKey("unit")
        }
        composeRule.onNodeWithTag("revert_unit_button").performClick()
        composeRule.onNodeWithTag("action_form_save_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3000) {
            (vm.actionManagerState.value as? ActionManagerState.Open)?.subScreen is ActionManagerSubScreen.Detail
        }
        val updatedMeta = api.actionsBySpace["s1"]!!.first().metadata
        assertEquals("#64A8FF", updatedMeta["color"]?.jsonPrimitive?.content)
        assertEquals("track", updatedMeta["custom_tag"]?.jsonPrimitive?.content)
        assertEquals(existingMeta["nested"], updatedMeta["nested"])
    }

    @Test
    fun `space manager supports empty state create, edit, join, members, and leave confirmation`() {
        val api = FakeDuospectApi().apply {
            spaces = mutableListOf()
            actionsBySpace = mutableMapOf()
            entriesBySpace = mutableMapOf()
        }
        val nowMs = Instant.parse("2026-12-07T08:30:00Z").toEpochMilli()
        val vm = createViewModel(api, nowIso = "2026-12-07T08:30:00Z")
        mountFullSignedInApp(vm, nowMs)

        composeRule.waitUntil(timeoutMillis = 3000) {
            vm.timelineState.value.hasNoSpaces
        }
        composeRule.waitForIdle()

        // Create space directly from no_spaces_state CTA
        composeRule.onNodeWithTag("no_spaces_state").assertIsDisplayed()
        composeRule.onNodeWithTag("empty_state_manage_spaces_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("create_space_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("create_space_name_input").performTextInput("Daily")
        composeRule.onNodeWithTag("submit_create_space_button").performSemanticsAction(SemanticsActions.OnClick)

        composeRule.waitUntil(timeoutMillis = 3000) {
            vm.timelineState.value.spaces.any { it.name == "Daily" } &&
                ((vm.spaceManagerState.value as? SpaceManagerState.Open)?.subScreen as? SpaceManagerSubScreen.Detail)?.membersState is SpaceMembersLoadState.Loaded
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("space_invite_code_text").assertIsDisplayed()
        composeRule.onNodeWithTag("space_members_list").assertIsDisplayed()

        // Edit space name & space_md
        composeRule.onNodeWithTag("edit_space_button").performClick()
        composeRule.onNodeWithTag("edit_space_name_input").performTextClearance()
        composeRule.onNodeWithTag("edit_space_name_input").performTextInput("Daily Life")
        composeRule.onNodeWithTag("edit_space_md_input").performTextInput("Track daily habits")
        composeRule.onNodeWithTag("save_space_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3000) {
            vm.timelineState.value.spaces.any { it.name == "Daily Life" }
        }

        // Back to list and join another space via 8-char invite code STUDIO99
        composeRule.onNodeWithTag("space_manager_back_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("join_space_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("join_space_code_input").performTextInput("STUDIO99")
        composeRule.onNodeWithTag("submit_join_space_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(timeoutMillis = 3000) {
            vm.timelineState.value.spaces.any { it.id == "s-studio" }
        }

        // Leave Studio with confirmation -> removed from Spaces & Leave button never labeled Delete
        composeRule.waitUntil(timeoutMillis = 3000) {
            (vm.spaceManagerState.value as? SpaceManagerState.Open)?.subScreen is SpaceManagerSubScreen.Detail
        }
        composeRule.onNodeWithTag("leave_space_button").assertTextContains("Leave space")
        composeRule.onNodeWithTag("leave_space_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_leave_space_button").performSemanticsAction(SemanticsActions.OnClick)

        composeRule.waitUntil(timeoutMillis = 3000) {
            vm.timelineState.value.spaces.none { it.id == "s-studio" }
        }
        assertFalse(vm.timelineState.value.hasNoSpaces)
        assertEquals("Daily Life", vm.timelineState.value.spaces.single().name)
    }

    @Test
    fun `space manager edits Primary, Prospect, and Retrospect colors while preserving unrelated metadata and updates timeline palette`() {
        val existingMeta = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"theme":"calm","colors":{"extra_badge":"keep"}}"""
        ).jsonObject
        val api = FakeDuospectApi().apply {
            spaces = mutableListOf(
                Space(
                    id = "s1",
                    name = "Personal",
                    space_md = "Personal log",
                    invite_code = "LIFE1234",
                    metadata = existingMeta
                )
            )
        }
        val nowMs = Instant.parse("2026-12-07T08:30:00Z").toEpochMilli()
        val vm = createViewModel(api, nowIso = "2026-12-07T08:30:00Z")
        mountFullSignedInApp(vm, nowMs)

        composeRule.waitUntil(timeoutMillis = 3000) {
            vm.timelineState.value.spaces.isNotEmpty() && !vm.timelineState.value.isLoading
        }
        composeRule.runOnUiThread {
            vm.openSpaceManager()
            vm.openSpaceDetail(vm.timelineState.value.spaces.first())
        }
        composeRule.waitUntil(timeoutMillis = 3000) {
            ((vm.spaceManagerState.value as? SpaceManagerState.Open)?.subScreen as? SpaceManagerSubScreen.Detail)?.membersState is SpaceMembersLoadState.Loaded
        }

        composeRule.onNodeWithTag("edit_space_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("space_color_section_primary").assertExists()
        composeRule.onNodeWithTag("space_color_section_prospect").assertExists()
        composeRule.onNodeWithTag("space_color_section_retrospect").assertExists()

        // Enter Primary, Prospect, and Retrospect hex colors via inputs
        composeRule.onNodeWithTag("space_color_hex_input_primary").performTextInput("64a8ff")
        composeRule.onNodeWithTag("space_color_hex_input_prospect").performTextInput("34d399")
        composeRule.onNodeWithTag("space_color_hex_input_retrospect").performTextInput("fbbf24")
        composeRule.onNodeWithTag("save_space_button").performClick()

        composeRule.waitUntil(timeoutMillis = 3000) {
            ((vm.spaceManagerState.value as? SpaceManagerState.Open)?.subScreen is SpaceManagerSubScreen.Detail) &&
                vm.timelineState.value.spaceColorsById["s1"]?.primaryHex == "#64A8FF"
        }

        val saved = api.spaces.first { it.id == "s1" }
        assertEquals("calm", saved.metadata?.get("theme")?.jsonPrimitive?.content)
        val colors = saved.metadata?.get("colors")?.jsonObject!!
        assertEquals("#64A8FF", colors["primary"]?.jsonPrimitive?.content)
        assertEquals("#34D399", colors["prospect"]?.jsonPrimitive?.content)
        assertEquals("#FBBF24", colors["retrospect"]?.jsonPrimitive?.content)
        assertEquals("keep", colors["extra_badge"]?.jsonPrimitive?.content)

        val palette = vm.timelineState.value.spaceColorsById["s1"]!!
        assertEquals("#64A8FF", palette.primaryHex)
        assertEquals("#34D399", palette.prospectHex)
        assertEquals("#FBBF24", palette.retrospectHex)
    }

    @Test
    fun `polish Req 5 and 6 four-step drawer preselection, measurement values, save without Notes, step jump preservation, and discard confirm`() {
        val api = FakeDuospectApi().apply {
            spaces = mutableListOf(
                Space(id = "s1", name = "Personal"),
                Space(id = "s2", name = "Work")
            )
            actionsBySpace = mutableMapOf(
                "s1" to mutableListOf(
                    ActionItem(id = "a-km", space_id = "s1", name = "Running", unit = "km"),
                    ActionItem(id = "a-count", space_id = "s1", name = "Check-in", unit = null)
                ),
                "s2" to mutableListOf(
                    ActionItem(id = "a-work-km", space_id = "s2", name = "Commute", unit = "km"),
                    ActionItem(id = "a-work-done", space_id = "s2", name = "Standup", unit = null)
                )
            )
            entriesBySpace = mutableMapOf("s1" to mutableListOf(), "s2" to mutableListOf())
        }
        val nowIso = "2026-12-07T10:00:00Z"
        val nowMs = Instant.parse(nowIso).toEpochMilli()
        val vm = createViewModel(api, nowIso = nowIso)
        mountFullSignedInApp(vm, nowMs)

        composeRule.waitUntil(3000) { vm.timelineState.value.spaces.size == 2 && !vm.timelineState.value.isLoading }
        composeRule.waitForIdle()

        // 1. Open New Entry -> select Space s2 + measurement Action Commute (km)
        composeRule.onNodeWithTag("new_entry_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("entry_step_space_action").assertExists()
        vm.onFormSpaceSelected("s2")
        composeRule.waitUntil(3000) {
            ((vm.sheetState.value as? EntrySheetState.Form)?.form?.actionsState as? ActionsLoadState.Loaded)?.actions?.size == 2
        }
        val standup = ((vm.sheetState.value as EntrySheetState.Form).form.actionsState as ActionsLoadState.Loaded)
            .actions.first { it.id == "a-work-done" }
        val commute = ((vm.sheetState.value as EntrySheetState.Form).form.actionsState as ActionsLoadState.Loaded)
            .actions.first { it.id == "a-work-km" }

        // Selecting unitless Action fills "1"; switching to measurement Action leaves value blank
        vm.onActionSuggestionSelected(standup)
        assertEquals("1", (vm.sheetState.value as EntrySheetState.Form).form.valueText)
        vm.onActionSuggestionSelected(commute)
        assertEquals("", (vm.sheetState.value as EntrySheetState.Form).form.valueText)

        // Jump straight to Step 3 (Value & Label), enter measurement, save directly without visiting Notes
        composeRule.onNodeWithTag("entry_step_value_label").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("entry_value_input").performTextInput("12.5")
        composeRule.onNodeWithTag("save_entry_button").assertExists()
        composeRule.onNodeWithTag("save_entry_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(3000) {
            vm.sheetState.value is EntrySheetState.Closed && api.entriesBySpace["s2"]!!.size == 1
        }
        assertEquals(12.5, api.entriesBySpace["s2"]!!.first().value, 0.001)

        // 2. Reopen New Entry -> last successfully used Space s2 is preselected!
        composeRule.onNodeWithTag("new_entry_button").performClick()
        composeRule.waitUntil(3000) {
            (vm.sheetState.value as? EntrySheetState.Form)?.form?.actionsState is ActionsLoadState.Loaded
        }
        assertEquals("s2", (vm.sheetState.value as EntrySheetState.Form).form.selectedSpaceId)
        vm.onActionSuggestionSelected(commute)

        // Step 2: Time & Mode -> zero-duration supported, start moving across now updates mode UNTIL manual choice
        composeRule.onNodeWithTag("entry_step_time_mode").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val futureStart = Instant.parse("2026-12-07T14:00:00Z")
        val pastStart = Instant.parse("2026-12-07T07:00:00Z")
        vm.onFormStartInstantChanged(futureStart)
        vm.onFormEndInstantChanged(futureStart) // 0s zero-duration instant
        composeRule.waitForIdle()
        assertEquals(EntryMode.PROSPECT, (vm.sheetState.value as EntrySheetState.Form).form.mode)
        composeRule.onNodeWithText("0s (instant)").assertIsDisplayed()

        // Moving back across now auto-updates to RETROSPECT
        vm.onFormStartInstantChanged(pastStart)
        assertEquals(EntryMode.RETROSPECT, (vm.sheetState.value as EntrySheetState.Form).form.mode)

        // Explicitly choose PROSPECT -> subsequent crossing of now MUST NOT overwrite manual choice
        composeRule.onNodeWithTag("mode_button_prospect").performSemanticsAction(SemanticsActions.OnClick)
        vm.onFormStartInstantChanged(futureStart)
        vm.onFormStartInstantChanged(pastStart)
        assertEquals(EntryMode.PROSPECT, (vm.sheetState.value as EntrySheetState.Form).form.mode)

        // Step 3: enter Value & Label
        composeRule.onNodeWithTag("entry_next_step_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("entry_value_input").performTextInput("4.2")
        composeRule.onNodeWithTag("entry_label_input").performTextInput("Evening bike")

        // Step 4: Notes ("Notes" visible label for entry_md) + collapsed Metadata
        composeRule.onNodeWithTag("entry_next_step_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Notes").assertIsDisplayed()
        composeRule.onNodeWithTag("entry_metadata_input").assertDoesNotExist()
        composeRule.onNodeWithTag("entry_notes_input").performTextInput("Steady tailwind")
        composeRule.onNodeWithTag("metadata_accordion_toggle").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("entry_metadata_input").performTextInput("""{"wind":"light"}""")

        // Move back and forth across steps -> all inputs preserved
        composeRule.onNodeWithTag("entry_back_step_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithTag("entry_back_step_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithTag("entry_step_notes_metadata").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val preserved = (vm.sheetState.value as EntrySheetState.Form).form
        assertEquals("4.2", preserved.valueText)
        assertEquals("Evening bike", preserved.labelText)
        assertEquals("Steady tailwind", preserved.entryMdText)
        assertEquals("""{"wind":"light"}""", preserved.metadataText)
        assertEquals(EntryMode.PROSPECT, preserved.mode)

        // Missing required field jumps user to earliest invalid step (SPACE_ACTION) with inline explanation
        vm.onClearSelectedAction()
        composeRule.onNodeWithTag("save_entry_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val afterInvalid = (vm.sheetState.value as EntrySheetState.Form).form
        assertEquals(EntryFormStep.SPACE_ACTION, afterInvalid.currentStep)
        assertTrue(afterInvalid.fieldErrors.containsKey("action"))

        // Closing dirty draft shows compact inline discard confirmation (no stacked sheets)
        composeRule.onNodeWithTag("entry_drawer_close_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("discard_draft_confirm_view").assertIsDisplayed()
        composeRule.onNodeWithTag("keep_editing_draft_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals("Evening bike", (vm.sheetState.value as EntrySheetState.Form).form.labelText)

        composeRule.onNodeWithTag("entry_drawer_close_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_discard_draft_button").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(EntrySheetState.Closed, vm.sheetState.value)
    }
}
