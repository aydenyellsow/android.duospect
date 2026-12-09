package com.example.ui

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import org.junit.Assert.assertEquals
import com.example.data.repo.DuospectRepository
import com.example.ui.screens.TimelineScreen
import com.example.ui.theme.DuospectTheme
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger

private class BenchSessionStore(initial: OAuthSession? = null) : SessionStore {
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

private class BenchDuospectApi(
    private val entries: List<EntryItem>
) : DuospectApi {
    val entriesRequests = AtomicInteger(0)
    val spacesRequests = AtomicInteger(0)
    val actionsRequests = AtomicInteger(0)

    override suspend fun getProfile() = Profile(id = "u1", display_name = "Alex")
    override suspend fun listSpaces(): List<Space> {
        spacesRequests.incrementAndGet()
        return listOf(Space(id = "s1", name = "Personal"), Space(id = "s2", name = "Work"))
    }
    override suspend fun getSpace(spaceId: String) = Space(id = spaceId, name = if (spaceId == "s1") "Personal" else "Work")
    override suspend fun createSpace(name: String) = Space(id = "s-new", name = name, invite_code = "ABCD1234")
    override suspend fun updateSpace(payload: JsonObject) = Space(id = "s1", name = "Space", space_md = "")
    override suspend fun joinSpace(inviteCode: String) = Space(id = "s-joined", name = "Joined")
    override suspend fun leaveSpace(spaceId: String) = OperationSuccessResponse(success = true)
    override suspend fun listMembers(spaceId: String) = listOf(SpaceMember(user_id = "u1", display_name = "Alex"))
    override suspend fun listActions(spaceId: String): List<ActionItem> {
        actionsRequests.incrementAndGet()
        return listOf(
            ActionItem(
                id = "a1",
                space_id = spaceId,
                name = "Focus",
                unit = "min",
                metadata = kotlinx.serialization.json.buildJsonObject {
                    put("color", kotlinx.serialization.json.JsonPrimitive("#64A8FF"))
                }
            )
        )
    }
    override suspend fun createAction(payload: JsonObject) = ActionItem(id = "a-new", space_id = "s1", name = "Focus")
    override suspend fun updateAction(payload: JsonObject) = ActionItem(id = "a1", space_id = "s1", name = "Focus")
    override suspend fun deleteAction(actionId: String) = OperationSuccessResponse(success = true)

    override suspend fun listEntriesPage(
        spaceId: String,
        startIso: String,
        endIso: String,
        limit: Int,
        offset: Int
    ): List<EntryItem> {
        entriesRequests.incrementAndGet()
        val wStart = Instant.parse(startIso)
        val wEnd = Instant.parse(endIso)
        val matching = entries.filter { item ->
            item.space_id == spaceId && run {
                val s = Instant.parse(item.start_time)
                val e = Instant.parse(item.end_time)
                !e.isBefore(wStart) && !s.isAfter(wEnd)
            }
        }
        if (offset >= matching.size) return emptyList()
        return matching.subList(offset, minOf(matching.size, offset + limit))
    }

    override suspend fun createEntry(payload: JsonObject): EntryItem = entries.first()
    override suspend fun updateEntry(payload: JsonObject): EntryItem = entries.first()
    override suspend fun deleteEntry(entryId: String) = DeleteEntryResponse(success = true, id = entryId)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h915dp-420dpi")
class TimelinePerformanceBenchmarkTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sixEntryFixture(): List<EntryItem> = listOf(
        EntryItem("f1", "s1", "a1", "u1", EntryMode.RETROSPECT, "Focus block", 60.0, "2026-12-07T17:00:00Z", "2026-12-07T18:00:00Z"),
        EntryItem("f2", "s1", "a1", "u1", EntryMode.RETROSPECT, "Read notes", 5.0, "2026-12-07T17:10:00Z", "2026-12-07T17:15:00Z"),
        EntryItem("f3", "s1", "a1", "u1", EntryMode.RETROSPECT, "Write draft", 5.0, "2026-12-07T17:15:00Z", "2026-12-07T17:20:00Z"),
        EntryItem("f4", "s2", "a1", "u1", EntryMode.PROSPECT, "Design review", 20.0, "2026-12-07T17:30:00Z", "2026-12-07T17:50:00Z"),
        EntryItem("f5", "s1", "a1", "u1", EntryMode.RETROSPECT, "Quick call", 5.0, "2026-12-07T17:30:00Z", "2026-12-07T17:35:00Z"),
        EntryItem("f6", "s2", "a1", "u1", EntryMode.PROSPECT, "Save idea", 1.0, "2026-12-07T17:32:00Z", "2026-12-07T17:33:00Z"),
        EntryItem("f7-midnight", "s1", "a1", "u1", EntryMode.PROSPECT, "Overnight", 120.0, "2026-12-07T23:30:00Z", "2026-12-08T01:30:00Z")
    )

    private fun denseHundredsFixture(): List<EntryItem> {
        val list = mutableListOf<EntryItem>()
        list.add(
            EntryItem("long-2h", "s1", "a1", "u1", EntryMode.PROSPECT, "Deep Work", 120.0, "2026-12-07T16:32:00Z", "2026-12-07T18:32:00Z")
        )
        for (i in 1..10) {
            val sp = if (i % 2 == 0) "s2" else "s1"
            list.add(EntryItem("col1700-$i", sp, "a1", "u1", EntryMode.RETROSPECT, "Exact 17:00 #$i", 1.0, "2026-12-07T17:00:00Z", "2026-12-07T17:00:05Z"))
            list.add(EntryItem("col1730-$i", sp, "a1", "u1", EntryMode.PROSPECT, "Exact 17:30 #$i", 1.0, "2026-12-07T17:30:00Z", "2026-12-07T17:30:08Z"))
        }
        for (i in 1..8) {
            list.add(EntryItem("zero1800-$i", "s1", "a1", "u1", EntryMode.RETROSPECT, "Ping #$i", 0.0, "2026-12-07T18:00:00Z", "2026-12-07T18:00:00Z"))
        }
        val base = Instant.parse("2026-12-07T16:30:00Z")
        for (i in 0 until 300) {
            val s = base.plusSeconds(i * 30L)
            val sp = if (i % 3 == 0) "s2" else "s1"
            list.add(EntryItem("sec-$i", sp, "a1", "u1", EntryMode.RETROSPECT, "Sec #$i", 5.0, s.toString(), s.plusSeconds(5L).toString()))
        }
        list.add(EntryItem("midnight", "s1", "a1", "u1", EntryMode.PROSPECT, "Overnight", 120.0, "2026-12-07T23:30:00Z", "2026-12-08T01:30:00Z"))
        return list
    }

    private fun dispatchSingleMoveSequence(
        rootView: View,
        startX: Float,
        startY: Float,
        deltasY: List<Float>
    ): Pair<List<Double>, Int> {
        val frameTimes = mutableListOf<Double>()
        var layoutPasses = 0
        val listener = ViewTreeObserver.OnGlobalLayoutListener { layoutPasses++ }
        rootView.viewTreeObserver.addOnGlobalLayoutListener(listener)

        var t = SystemClock.uptimeMillis()
        val downTime = t
        var curY = startY
        val down = MotionEvent.obtain(downTime, t, MotionEvent.ACTION_DOWN, startX, curY, 0)
        rootView.dispatchTouchEvent(down)
        down.recycle()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()

        for (dy in deltasY) {
            t += 16L
            curY += dy
            val move = MotionEvent.obtain(downTime, t, MotionEvent.ACTION_MOVE, startX, curY, 0)
            val f0 = System.nanoTime()
            rootView.dispatchTouchEvent(move)
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.waitForIdle()
            frameTimes.add((System.nanoTime() - f0) / 1_000_000.0)
            move.recycle()
        }

        t += 16L
        val up = MotionEvent.obtain(downTime, t, MotionEvent.ACTION_UP, startX, curY, 0)
        rootView.dispatchTouchEvent(up)
        up.recycle()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()

        rootView.viewTreeObserver.removeOnGlobalLayoutListener(listener)
        return frameTimes to layoutPasses
    }

    private fun dispatchPinchSequence(
        rootView: View,
        cx: Float,
        cy: Float,
        halfSpans: List<Float>
    ): Pair<List<Double>, Int> {
        val frameTimes = mutableListOf<Double>()
        var layoutPasses = 0
        val listener = ViewTreeObserver.OnGlobalLayoutListener { layoutPasses++ }
        rootView.viewTreeObserver.addOnGlobalLayoutListener(listener)

        var t = SystemClock.uptimeMillis()
        val downTime = t
        val props = arrayOf(
            MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER },
            MotionEvent.PointerProperties().apply { id = 1; toolType = MotionEvent.TOOL_TYPE_FINGER }
        )
        fun coords(span: Float) = arrayOf(
            MotionEvent.PointerCoords().apply { x = cx; y = cy - span; pressure = 1f; size = 1f },
            MotionEvent.PointerCoords().apply { x = cx; y = cy + span; pressure = 1f; size = 1f }
        )

        val d0 = MotionEvent.obtain(downTime, t, MotionEvent.ACTION_DOWN, cx, cy - halfSpans.first(), 0)
        rootView.dispatchTouchEvent(d0)
        d0.recycle()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()

        t += 16L
        val d1 = MotionEvent.obtain(
            downTime, t,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            2, props, coords(halfSpans.first()), 0, 0, 1f, 1f, 0, 0, 0, 0
        )
        rootView.dispatchTouchEvent(d1)
        d1.recycle()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()

        for (span in halfSpans.drop(1)) {
            t += 16L
            val mv = MotionEvent.obtain(
                downTime, t, MotionEvent.ACTION_MOVE,
                2, props, coords(span), 0, 0, 1f, 1f, 0, 0, 0, 0
            )
            val f0 = System.nanoTime()
            rootView.dispatchTouchEvent(mv)
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.waitForIdle()
            frameTimes.add((System.nanoTime() - f0) / 1_000_000.0)
            mv.recycle()
        }

        t += 16L
        val u1 = MotionEvent.obtain(
            downTime, t,
            MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            2, props, coords(halfSpans.last()), 0, 0, 1f, 1f, 0, 0, 0, 0
        )
        rootView.dispatchTouchEvent(u1)
        u1.recycle()
        t += 16L
        val u0 = MotionEvent.obtain(downTime, t, MotionEvent.ACTION_UP, cx, cy - halfSpans.last(), 0)
        rootView.dispatchTouchEvent(u0)
        u0.recycle()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()

        rootView.viewTreeObserver.removeOnGlobalLayoutListener(listener)
        return frameTimes to layoutPasses
    }

    private fun runBenchmark(
        fixtureName: String,
        entries: List<EntryItem>,
        initialSpaceModes: Map<String, com.example.domain.SpaceDisplayMode> = emptyMap()
    ) {
        val api = BenchDuospectApi(entries)
        val store = BenchSessionStore(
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
        val nowMs = Instant.parse("2026-12-07T17:15:00Z").toEpochMilli()
        val vm = DuospectViewModel(
            oauthManager = oauth,
            repository = DuospectRepository(api),
            clockNowMillis = { nowMs },
            zoneProvider = { ZoneId.of("UTC") }
        )

        var hostView: View? = null
        val screenCompositionCalls = AtomicInteger(0)
        composeRule.setContent {
            hostView = LocalView.current
            DuospectTheme {
                Box(modifier = Modifier.size(411.dp, 915.dp)) {
                    val timeline by vm.timelineState.collectAsState()
                    val viewport by vm.viewportState.collectAsState()
                    SideEffect { screenCompositionCalls.incrementAndGet() }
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
                }
            }
        }

        composeRule.waitUntil(timeoutMillis = 5000) {
            !vm.timelineState.value.isLoading && vm.timelineState.value.records.isNotEmpty()
        }
        initialSpaceModes.forEach { (sid, mode) ->
            vm.setSpaceDisplayMode(sid, mode)
        }
        composeRule.waitForIdle()

        val root = hostView!!
        val cx = root.width * 0.55f
        val cy = root.height * 0.55f
        val initialNet = api.entriesRequests.get()

        // Warmup 5 scroll steps
        dispatchSingleMoveSequence(root, cx, cy, listOf(-20f, -20f, 20f, 20f))

        // 1) Vertical scroll (30 frames)
        val netBeforeScroll = api.entriesRequests.get()
        val actBeforeScroll = api.actionsRequests.get()
        val compBeforeScroll = screenCompositionCalls.get()
        val scrollDeltas = List(15) { -32f } + List(15) { 32f }
        val (scrollTimes, _) = dispatchSingleMoveSequence(root, cx, cy, scrollDeltas)
        val compScroll = screenCompositionCalls.get() - compBeforeScroll
        val netScroll = api.entriesRequests.get() - netBeforeScroll
        assertEquals(0, api.actionsRequests.get() - actBeforeScroll)

        // 2) Pinch zoom inside loaded window (24 frames)
        val netBeforePinch = api.entriesRequests.get()
        val actBeforePinch = api.actionsRequests.get()
        val compBeforePinch = screenCompositionCalls.get()
        val spans = (0..12).map { 140f + it * 18f } + (1..12).map { 356f - it * 16f }
        val (pinchTimes, _) = dispatchPinchSequence(root, cx, cy, spans)
        val compPinch = screenCompositionCalls.get() - compBeforePinch
        val netPinch = api.entriesRequests.get() - netBeforePinch
        assertEquals(0, api.actionsRequests.get() - actBeforePinch)

        // 3) Midnight crossing (scroll across 00:00 in both directions)
        val dec7Late = Instant.parse("2026-12-07T23:45:00Z").toEpochMilli()
        vm.jumpToTimeMs(dec7Late)
        composeRule.waitForIdle()
        val netBeforeMidnight = api.entriesRequests.get()
        val compBeforeMidnight = screenCompositionCalls.get()
        val midnightDeltas = List(12) { -48f } + List(12) { 48f }
        val (midnightTimes, _) = dispatchSingleMoveSequence(root, cx, cy, midnightDeltas)
        val compMidnight = screenCompositionCalls.get() - compBeforeMidnight
        val netMidnight = api.entriesRequests.get() - netBeforeMidnight

        val all = scrollTimes + pinchTimes + midnightTimes
        val sortedAll = all.sorted()
        val p95 = sortedAll[(sortedAll.size * 0.95).toInt().coerceAtMost(sortedAll.lastIndex)]
        val slow = all.count { it > 16.6 }
        println(
            "PERF_BENCHMARK [$fixtureName]: " +
                "net(init=$initialNet,scroll=$netScroll,pinch=$netPinch,midnight=$netMidnight) | " +
                "recompositions(scroll=$compScroll,pinch=$compPinch,midnight=$compMidnight) | " +
                "scroll(avg=${"%.2f".format(scrollTimes.average())}ms,max=${"%.2f".format(scrollTimes.maxOrNull() ?: 0.0)}ms) | " +
                "pinch(avg=${"%.2f".format(pinchTimes.average())}ms,max=${"%.2f".format(pinchTimes.maxOrNull() ?: 0.0)}ms) | " +
                "midnight(avg=${"%.2f".format(midnightTimes.average())}ms,max=${"%.2f".format(midnightTimes.maxOrNull() ?: 0.0)}ms) | " +
                "p95=${"%.2f".format(p95)}ms slowOver16_6ms=$slow/${all.size}"
        )
    }

    @Test
    fun benchmark_six_entry_fixture() {
        runBenchmark("six_entry_fixture", sixEntryFixture())
    }

    @Test
    fun benchmark_hundreds_seconds_long_fixture() {
        runBenchmark("hundreds_seconds_long_fixture", denseHundredsFixture())
    }

    @Test
    fun benchmark_hundreds_block_mode_fixture() {
        runBenchmark(
            fixtureName = "hundreds_block_mode_fixture",
            entries = denseHundredsFixture(),
            initialSpaceModes = mapOf(
                "s1" to com.example.domain.SpaceDisplayMode.BLOCK,
                "s2" to com.example.domain.SpaceDisplayMode.ON
            )
        )
    }
}
