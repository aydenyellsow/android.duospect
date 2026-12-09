package com.example.ui

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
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
import com.example.ui.components.FrostedGlassMode
import com.example.ui.components.TimelineHeaderScrollState
import com.example.ui.screens.TimelineScreen
import com.example.ui.theme.DuospectTheme
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import okhttp3.OkHttpClient
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.ZoneOffset

private class RibbonTestSessionStore(initial: OAuthSession) : SessionStore {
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

private class RibbonTestFakeApi(
    private val spaces: List<Space>,
    private val actionsBySpace: Map<String, List<ActionItem>>,
    private val entriesBySpace: Map<String, List<EntryItem>>
) : DuospectApi {
    override suspend fun getProfile() = Profile(id = "u1", display_name = "Alex")
    override suspend fun listSpaces() = spaces
    override suspend fun getSpace(spaceId: String) = spaces.first { it.id == spaceId }
    override suspend fun createSpace(name: String) = Space("s-new", name)
    override suspend fun updateSpace(payload: JsonObject) = spaces.first()
    override suspend fun joinSpace(inviteCode: String) = Space("s-j", "Joined")
    override suspend fun leaveSpace(spaceId: String) = OperationSuccessResponse(true)
    override suspend fun listMembers(spaceId: String) = listOf(SpaceMember("u1", "Alex"))
    override suspend fun listActions(spaceId: String) = actionsBySpace[spaceId].orEmpty()
    override suspend fun createAction(payload: JsonObject) = actionsBySpace.values.flatten().first()
    override suspend fun updateAction(payload: JsonObject) = actionsBySpace.values.flatten().first()
    override suspend fun deleteAction(actionId: String) = OperationSuccessResponse(true)
    override suspend fun listEntriesPage(spaceId: String, startIso: String, endIso: String, limit: Int, offset: Int): List<EntryItem> {
        val wStart = Instant.parse(startIso)
        val wEnd = Instant.parse(endIso)
        val matching = entriesBySpace[spaceId].orEmpty().filter {
            val s = Instant.parse(it.start_time)
            val e = Instant.parse(it.end_time)
            !e.isBefore(wStart) && !s.isAfter(wEnd)
        }
        return if (offset >= matching.size) emptyList() else matching.subList(offset, minOf(matching.size, offset + limit))
    }
    override suspend fun createEntry(payload: JsonObject) = entriesBySpace.values.flatten().first()
    override suspend fun updateEntry(payload: JsonObject) = entriesBySpace.values.flatten().first()
    override suspend fun deleteEntry(entryId: String) = DeleteEntryResponse(true, entryId)
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h760dp-420dpi")
class HeaderRibbonRenderTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `rendered ribbon occupies lower third with quiet dark upper header dark mid gap and seam-free overlap`() {
        val twoClusters = listOf(
            EntryItem("e1", "s-green", "a1", "u1", EntryMode.RETROSPECT, "Morning Cluster", 1.0, "2026-12-07T07:00:00Z", "2026-12-07T10:30:00Z", action_name = "Deep Work"),
            EntryItem("e2", "s-green", "a1", "u1", EntryMode.RETROSPECT, "Mid-morning Sync", 1.0, "2026-12-07T08:00:00Z", "2026-12-07T09:45:00Z", action_name = "Deep Work"),
            EntryItem("e3", "s-green", "a1", "u1", EntryMode.PROSPECT, "Afternoon Session", 1.0, "2026-12-07T15:30:00Z", "2026-12-07T19:00:00Z", action_name = "Deep Work"),
            EntryItem("e4", "s-green", "a1", "u1", EntryMode.PROSPECT, "Late Push", 1.0, "2026-12-07T16:30:00Z", "2026-12-07T18:15:00Z", action_name = "Deep Work")
        )
        val api = RibbonTestFakeApi(
            spaces = listOf(
                Space(
                    id = "s-green",
                    name = "Focus",
                    metadata = buildJsonObject {
                        put("colors", buildJsonObject {
                            put("primary", JsonPrimitive("#10B981"))
                            put("prospect", JsonPrimitive("#2DD4BF"))
                            put("retrospect", JsonPrimitive("#14B8A6"))
                        })
                    }
                )
            ),
            actionsBySpace = mapOf(
                "s-green" to listOf(
                    ActionItem("a1", "s-green", "Deep Work", metadata = buildJsonObject { put("color", JsonPrimitive("#34D399")) })
                )
            ),
            entriesBySpace = mapOf("s-green" to twoClusters)
        )
        val nowMs = Instant.parse("2026-12-07T09:00:00Z").toEpochMilli()
        val oauth = OAuthManager(
            httpClient = OkHttpClient(),
            sessionStore = RibbonTestSessionStore(
                OAuthSession("tok", "ref", (System.currentTimeMillis() / 1000L) + 3600L, "c1", "https://example.com/token", userId = "u1")
            ),
            apiBaseUrl = "https://example.com",
            fallbackAuthBaseUrl = "https://example.com",
            redirectUri = "duospect://oauth/callback"
        )
        val vm = DuospectViewModel(
            oauthManager = oauth,
            repository = DuospectRepository(api),
            spacePresentationStore = InMemorySpacePresentationStore(),
            clockNowMillis = { nowMs },
            zoneProvider = { ZoneOffset.UTC }
        )

        var hostView: View? = null
        composeRule.setContent {
            hostView = LocalView.current
            DuospectTheme {
                Box(modifier = Modifier.size(360.dp, 760.dp)) {
                    val state by vm.timelineState.collectAsState()
                    val viewport by vm.viewportState.collectAsState()
                    val headerScrollState = remember {
                        TimelineHeaderScrollState(viewport.topTimeMs, viewport.visibleDurationMs())
                    }
                    TimelineScreen(
                        state = state,
                        viewportState = viewport,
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
                        onDismissNotice = {},
                        headerScrollState = headerScrollState,
                        frostedGlassMode = FrostedGlassMode.TRANSLUCENT_FALLBACK
                    )
                }
            }
        }
        composeRule.waitUntil(3000) { !vm.timelineState.value.isLoading }
        composeRule.runOnUiThread { vm.jumpToTimeMs(Instant.parse("2026-12-07T08:30:00Z").toEpochMilli()) }
        composeRule.waitForIdle()

        val root = hostView!!
        val density = root.resources.displayMetrics.density
        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        composeRule.runOnUiThread {
            root.draw(android.graphics.Canvas(bmp))
        }
        try {
            // 1. Upper header (20dp across morning cluster X=08:45) remains calm near-black (#09090B)
            val upperY = (20f * density).toInt()
            val morningX = ((8.75f / 24f) * bmp.width).toInt()
            val upperPixel = bmp.getPixel(morningX, upperY)
            assertTrue("Upper header should stay dark (#09090B), was #${Integer.toHexString(upperPixel)}", AndroidColor.green(upperPixel) < 20)

            // 2. Lower-third ribbon spine (~61dp at 08:45 & 17:15) is clearly lit green-teal
            val spineY = (61f * density).toInt()
            val afternoonX = ((17.25f / 24f) * bmp.width).toInt()
            val morningSpine = bmp.getPixel(morningX, spineY)
            val afternoonSpine = bmp.getPixel(afternoonX, spineY)
            assertTrue("Morning swell spine must be visibly lit green", AndroidColor.green(morningSpine) > 70)
            assertTrue("Afternoon swell spine must be visibly lit teal", AndroidColor.green(afternoonSpine) > 65)

            // 3. Midday quiet gap (~13:00 at spineY) returns completely to dark near-black
            val gapX = ((13.0f / 24f) * bmp.width).toInt()
            val gapPixel = bmp.getPixel(gapX, spineY)
            assertTrue("Midday gap between clusters must fall back to #09090B", AndroidColor.green(gapPixel) < 22 && AndroidColor.red(gapPixel) < 20)

            // 4. Overlap fade band (76..86dp) stays dark over empty gutter (25dp left margin) with NO white seam artifact
            val gutterX = (16f * density).toInt()
            for (yDp in 74..86 step 2) {
                val p = bmp.getPixel(gutterX, (yDp * density).toInt())
                val brightness = maxOf(AndroidColor.red(p), AndroidColor.green(p), AndroidColor.blue(p))
                assertTrue("Fade overlap gutter at ${yDp}dp must have zero white seam (rgb max=$brightness)", brightness < 32)
            }
        } finally {
            bmp.recycle()
        }
    }
}
