package com.example.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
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
import com.example.data.repo.DuospectRepository
import com.example.domain.TimelineTraceCounters
import com.example.ui.screens.TimelineScreen
import com.example.ui.theme.DuospectTheme
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger

private class TraceSessionStore(initial: OAuthSession? = null) : SessionStore {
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

private class TraceFakeApi(
    private val entries: List<EntryItem>,
    var delayMillisForPrefix: Pair<String, Long>? = null
) : DuospectApi {
    val entriesRequests = AtomicInteger(0)

    override suspend fun getProfile() = Profile(id = "u1", display_name = "Alex")
    override suspend fun listSpaces(): List<Space> =
        listOf(Space(id = "s1", name = "Personal"), Space(id = "s2", name = "Work"))

    override suspend fun getSpace(spaceId: String) = Space(id = spaceId, name = if (spaceId == "s1") "Personal" else "Work")
    override suspend fun createSpace(name: String) = Space(id = "s-new", name = name)
    override suspend fun updateSpace(payload: JsonObject) = Space(id = "s1", name = "Personal")
    override suspend fun joinSpace(inviteCode: String) = Space(id = "s-new", name = "Joined")
    override suspend fun leaveSpace(spaceId: String) = OperationSuccessResponse(success = true)
    override suspend fun listMembers(spaceId: String) = listOf(SpaceMember(user_id = "u1", display_name = "Alex"))
    override suspend fun listActions(spaceId: String): List<ActionItem> = listOf(
        ActionItem(
            id = "a1",
            space_id = spaceId,
            name = "Focus",
            unit = "min",
            metadata = buildJsonObject { put("color", JsonPrimitive("#64A8FF")) }
        )
    )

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
        delayMillisForPrefix?.let { (prefix, ms) ->
            if (startIso.startsWith(prefix)) delay(ms)
        }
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

    override suspend fun createEntry(payload: JsonObject) = entries.first()
    override suspend fun updateEntry(payload: JsonObject) = entries.first()
    override suspend fun deleteEntry(entryId: String) = DeleteEntryResponse(success = true, id = entryId)
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h915dp-420dpi")
class ScrollJitterTraceTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var drawBitmap: Bitmap
    private lateinit var drawCanvas: Canvas

    @Before
    fun setup() {
        TimelineTraceCounters.enabled = true
        TimelineTraceCounters.reset()
        drawBitmap = Bitmap.createBitmap(1100, 2450, Bitmap.Config.ARGB_8888)
        drawCanvas = Canvas(drawBitmap)
    }

    @After
    fun teardown() {
        composeRule.mainClock.autoAdvance = true
        TimelineTraceCounters.enabled = false
        TimelineTraceCounters.reset()
        if (::drawBitmap.isInitialized) drawBitmap.recycle()
    }

    /** Advances exactly ONE 16ms frame without draining animations to completion, then renders Canvas. */
    private fun stepOneFrame(root: View): Double {
        val f0 = System.nanoTime()
        composeRule.mainClock.advanceTimeBy(16L)
        composeRule.runOnUiThread {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            root.draw(drawCanvas)
        }
        return (System.nanoTime() - f0) / 1_000_000.0
    }

    private fun buildDec7DenseWithDec8Empty(): List<EntryItem> {
        val list = mutableListOf<EntryItem>()
        val base = Instant.parse("2026-12-07T16:30:00Z")
        for (i in 0 until 280) {
            val s = base.plusSeconds(i * 90L)
            val sp = if (i % 3 == 0) "s2" else "s1"
            val mode = if (i % 4 == 0) EntryMode.PROSPECT else EntryMode.RETROSPECT
            list.add(
                EntryItem(
                    id = "d7-$i",
                    space_id = sp,
                    action_id = "a1",
                    created_by = "u1",
                    mode = mode,
                    label = "Session #$i",
                    value = 5.0,
                    start_time = s.toString(),
                    end_time = s.plusSeconds(45L).toString(),
                    action_name = "Focus",
                    action_unit = "min"
                )
            )
        }
        for (i in 1..8) {
            list.add(
                EntryItem(
                    id = "d7-ov-$i",
                    space_id = if (i % 2 == 0) "s2" else "s1",
                    action_id = "a1",
                    created_by = "u1",
                    mode = EntryMode.RETROSPECT,
                    label = "Burst $i",
                    value = 1.0,
                    start_time = "2026-12-07T23:10:00Z",
                    end_time = "2026-12-07T23:10:15Z",
                    action_name = "Focus",
                    action_unit = "min"
                )
            )
        }
        list.add(
            EntryItem(
                id = "ov-midnight",
                space_id = "s1",
                action_id = "a1",
                created_by = "u1",
                mode = EntryMode.PROSPECT,
                label = "Overnight Block",
                value = 60.0,
                start_time = "2026-12-07T23:30:00Z",
                end_time = "2026-12-08T00:30:00Z",
                action_name = "Focus",
                action_unit = "min"
            )
        )
        return list
    }

    private fun mountAtDec8(
        entries: List<EntryItem>,
        nowIso: String = "2026-12-08T10:30:00Z",
        delayForDec7Ms: Long? = null,
        wrapAck: ((Long, Double, Boolean, (Long, Double, Boolean) -> Unit) -> Unit)? = null
    ): Triple<DuospectViewModel, TraceFakeApi, () -> View> {
        val api = TraceFakeApi(
            entries = entries,
            delayMillisForPrefix = delayForDec7Ms?.let { "2026-12-07" to it }
        )
        val oauth = OAuthManager(
            httpClient = OkHttpClient(),
            sessionStore = TraceSessionStore(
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
        val vm = DuospectViewModel(
            oauthManager = oauth,
            repository = DuospectRepository(api),
            clockNowMillis = { nowMs },
            zoneProvider = { ZoneId.of("UTC") }
        )
        var hostView: View? = null
        composeRule.setContent {
            hostView = LocalView.current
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
                        onViewportGestureUpdate = { top, dp, active ->
                            if (wrapAck != null) {
                                wrapAck(top, dp, active, vm::onViewportGestureUpdate)
                            } else {
                                vm.onViewportGestureUpdate(top, dp, active)
                            }
                        },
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
        composeRule.waitUntil(5000) {
            !vm.timelineState.value.isLoading
        }
        composeRule.waitForIdle()
        composeRule.runOnUiThread { hostView!!.draw(drawCanvas) }
        return Triple(vm, api) { hostView!! }
    }

    private fun countReversalsDescending(samples: List<Long>): Pair<Int, Long> {
        var reversals = 0
        var maxBackwardJump = 0L
        for (i in 1 until samples.size) {
            val delta = samples[i] - samples[i - 1]
            if (delta > 1_000L) {
                reversals++
                if (delta > maxBackwardJump) maxBackwardJump = delta
            }
        }
        return reversals to maxBackwardJump
    }

    private fun performDownwardDragToEarlier(
        root: View,
        stepDy: Float,
        steps: Int,
        stepMs: Long = 16L,
        releaseAfter: Boolean = true
    ): List<Double> {
        val frameTimes = mutableListOf<Double>()
        val cx = root.width * 0.45f
        var cy = root.height * 0.25f
        var t = SystemClock.uptimeMillis()
        val downTime = t
        val down = MotionEvent.obtain(downTime, t, MotionEvent.ACTION_DOWN, cx, cy, 0)
        composeRule.runOnUiThread { root.dispatchTouchEvent(down) }
        down.recycle()
        stepOneFrame(root)

        repeat(steps) {
            t += stepMs
            cy += stepDy
            val mv = MotionEvent.obtain(downTime, t, MotionEvent.ACTION_MOVE, cx, cy, 0)
            val f0 = System.nanoTime()
            composeRule.runOnUiThread { root.dispatchTouchEvent(mv) }
            composeRule.mainClock.advanceTimeBy(stepMs)
            composeRule.runOnUiThread {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                root.draw(drawCanvas)
            }
            frameTimes.add((System.nanoTime() - f0) / 1_000_000.0)
            mv.recycle()
        }

        if (releaseAfter) {
            t += stepMs
            val up = MotionEvent.obtain(downTime, t, MotionEvent.ACTION_UP, cx, cy, 0)
            composeRule.runOnUiThread { root.dispatchTouchEvent(up) }
            up.recycle()
            frameTimes.add(stepOneFrame(root))
        }
        return frameTimes
    }

    @Test
    fun verify_empty_slow_drag_dense_fling_across_midnight_and_touch_stop() {
        val (vm, api, getRoot) = mountAtDec8(
            buildDec7DenseWithDec8Empty(),
            nowIso = "2026-12-08T10:30:00Z",
            delayForDec7Ms = null
        )
        composeRule.waitUntil(3000) {
            vm.timelineState.value.records.size >= 280
        }
        composeRule.waitForIdle()
        val boundsBefore = composeRule.onNodeWithTag("timeline_canvas").fetchSemanticsNode().boundsInRoot
        val root = getRoot()
        composeRule.mainClock.autoAdvance = false

        // --- A) Slow drag and release in EMPTY Dec 8 stretch ---
        TimelineTraceCounters.reset()
        api.entriesRequests.set(0)
        val slowTimesEmpty = performDownwardDragToEarlier(root, stepDy = 24f, steps = 10, stepMs = 45L, releaseAfter = true)
        val releaseSampleIdx = TimelineTraceCounters.snapshotSamples().lastIndex
        repeat(8) { stepOneFrame(root) }
        val slowEmptySamples = TimelineTraceCounters.snapshotSamples()
        val preRel = slowEmptySamples.getOrNull(releaseSampleIdx - 1)?.topTimeMs
        val postRel1 = slowEmptySamples.getOrNull(releaseSampleIdx)?.topTimeMs
        val postRel2 = slowEmptySamples.getOrNull(releaseSampleIdx + 1)?.topTimeMs
        val (slowEmptyRev, slowEmptyMaxRevMs) = countReversalsDescending(slowEmptySamples.map { it.topTimeMs })
        println(
            "TRACE_AFTER_EMPTY_SLOW_DRAG: preRel=$preRel postRel1=$postRel1 postRel2=$postRel2 final=${slowEmptySamples.lastOrNull()?.topTimeMs} " +
                "reversals=$slowEmptyRev maxReverseMs=$slowEmptyMaxRevMs " +
                "avgFrameMs=${"%.2f".format(slowTimesEmpty.average())} maxFrameMs=${"%.2f".format(slowTimesEmpty.maxOrNull() ?: 0.0)} " +
                "summaryCalcs=${TimelineTraceCounters.dailySummaryComputations.get()} " +
                "blockBuilds=${TimelineTraceCounters.spaceBlockBuilds.get()} " +
                "cacheMisses=${TimelineTraceCounters.layoutCacheMisses.get()} " +
                "textMeasures=${TimelineTraceCounters.textMeasurements.get()} " +
                "fetches=${api.entriesRequests.get()}"
        )
        assertEquals("Empty slow drag must have zero reversals", 0, slowEmptyRev)
        assertEquals(0, api.entriesRequests.get())

        // --- B) Fast fling across midnight into Dec 7 dense ---
        TimelineTraceCounters.reset()
        api.entriesRequests.set(0)
        val flingFrameTimes = mutableListOf<Double>()
        repeat(1) {
            flingFrameTimes += performDownwardDragToEarlier(root, stepDy = 135f, steps = 6, stepMs = 16L, releaseAfter = true)
            repeat(45) {
                flingFrameTimes += stepOneFrame(root)
            }
        }
        val flingSamples = TimelineTraceCounters.snapshotSamples().map { it.topTimeMs }
        val (flingRev, flingMaxRevMs) = countReversalsDescending(flingSamples)
        val sortedFling = flingFrameTimes.sorted()
        val flingP95 = sortedFling[(sortedFling.size * 0.95).toInt().coerceAtMost(sortedFling.lastIndex)]
        val textMeasuresFling = TimelineTraceCounters.textMeasurements.get()
        println(
            "TRACE_AFTER_CROSS_MIDNIGHT_TO_DENSE_FLING: frames=${flingFrameTimes.size} drawnFrames=${flingSamples.size} " +
                "endDate=${vm.timelineState.value.activeDate} reversals=$flingRev maxReverseMs=$flingMaxRevMs " +
                "avgFrameMs=${"%.2f".format(flingFrameTimes.average())} p95=${"%.2f".format(flingP95)} maxFrameMs=${"%.2f".format(flingFrameTimes.maxOrNull() ?: 0.0)} " +
                "summaryCalcs=${TimelineTraceCounters.dailySummaryComputations.get()} " +
                "blockBuilds=${TimelineTraceCounters.spaceBlockBuilds.get()} " +
                "cacheMisses=${TimelineTraceCounters.layoutCacheMisses.get()} " +
                "textMeasures=$textMeasuresFling " +
                "fetches=${api.entriesRequests.get()}"
        )
        assertEquals("Cross-midnight dense fling must have zero reversals", 0, flingRev)
        assertEquals(LocalDate.of(2026, 12, 7), vm.timelineState.value.activeDate)
        assertTrue("Expected textMeasures <= 1000 with 2048 caches, got $textMeasuresFling", textMeasuresFling <= 1000)

        // Allow the initial fling gesture to settle so Back to now gently reveals
        repeat(60) { stepOneFrame(root) }
        assertTrue(
            "Expected Back to now to reveal once Part B fling settled",
            composeRule.onAllNodesWithTag("back_to_now_button").fetchSemanticsNodes().isNotEmpty()
        )

        // Ensure canvas bounds stayed completely anchored across date changes & Back to now appearance
        val boundsAfter = composeRule.onNodeWithTag("timeline_canvas").fetchSemanticsNode().boundsInRoot
        assertEquals(boundsBefore, boundsAfter)

        // --- C) Dense Touch-to-stop active fling ---
        TimelineTraceCounters.reset()
        performDownwardDragToEarlier(root, stepDy = 140f, steps = 6, stepMs = 16L, releaseAfter = true)
        repeat(4) { stepOneFrame(root) }
        val topBeforeStop = TimelineTraceCounters.snapshotSamples().lastOrNull()?.topTimeMs ?: 0L
        val cx = root.width * 0.45f
        val cy = root.height * 0.50f
        var t = SystemClock.uptimeMillis()
        val stopDown = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, cx, cy, 0)
        composeRule.runOnUiThread { root.dispatchTouchEvent(stopDown) }
        stopDown.recycle()
        val holdSamples = mutableListOf<Pair<Long, Boolean>>()
        repeat(6) {
            stepOneFrame(root)
            TimelineTraceCounters.snapshotSamples().lastOrNull()?.let { holdSamples.add(it.topTimeMs to it.isGestureActive) }
        }
        // Back to now remains steady during subsequent fling and touch-to-stop while position stays frozen
        assertTrue(composeRule.onAllNodesWithTag("back_to_now_button").fetchSemanticsNodes().isNotEmpty())
        assertTrue("Expected all held samples to keep exact stop timestamp", holdSamples.all { it.first == topBeforeStop && it.second })

        t += 100L
        val stopUp = MotionEvent.obtain(t, t, MotionEvent.ACTION_UP, cx, cy, 0)
        composeRule.runOnUiThread { root.dispatchTouchEvent(stopUp) }
        stopUp.recycle()
        repeat(4) { stepOneFrame(root) }
        val allStopSamples = TimelineTraceCounters.snapshotSamples().map { it.topTimeMs }
        val (stopRev, stopMaxRevMs) = countReversalsDescending(allStopSamples)
        println(
            "TRACE_AFTER_DENSE_TOUCH_STOP_FLING: topBeforeStop=$topBeforeStop holdSamples=$holdSamples " +
                "finalTop=${allStopSamples.lastOrNull()} reversals=$stopRev maxReverseMs=$stopMaxRevMs"
        )
        assertEquals("Touch-to-stop fling must have zero reversals", 0, stopRev)
        assertEquals(topBeforeStop, allStopSamples.lastOrNull())
        assertEquals(EntrySheetState.Closed, vm.sheetState.value)
    }

    @Test
    fun regression_delayed_viewport_ack_after_finger_release_never_reverses() {
        val pendingAcks = mutableListOf<Triple<Long, Double, Boolean>>()
        var passthrough = true
        var ackCallback: ((Long, Double, Boolean) -> Unit)? = null
        val (vm, _, getRoot) = mountAtDec8(
            buildDec7DenseWithDec8Empty(),
            nowIso = "2026-12-08T09:00:00Z",
            delayForDec7Ms = null,
            wrapAck = { top, dp, active, real ->
                ackCallback = real
                if (passthrough) real(top, dp, active) else pendingAcks.add(Triple(top, dp, active))
            }
        )
        val root = getRoot()
        composeRule.waitUntil(3000) { !vm.timelineState.value.isLoading }
        composeRule.mainClock.autoAdvance = false

        TimelineTraceCounters.reset()
        passthrough = false
        performDownwardDragToEarlier(root, stepDy = 24f, steps = 8, stepMs = 45L, releaseAfter = true)
        val topAtRelease = TimelineTraceCounters.snapshotSamples().lastOrNull()?.topTimeMs!!
        // Step multiple frames BEFORE delayed ack reaches the ViewModel
        repeat(4) { stepOneFrame(root) }
        val topAfterDelayedRelease = TimelineTraceCounters.snapshotSamples().lastOrNull()?.topTimeMs!!
        assertTrue("Pending acks should be queued", pendingAcks.isNotEmpty())
        composeRule.runOnUiThread {
            pendingAcks.forEach { (top, dp, act) -> ackCallback?.invoke(top, dp, act) }
            pendingAcks.clear()
            passthrough = true
        }
        repeat(4) { stepOneFrame(root) }
        val samplesDelayed = TimelineTraceCounters.snapshotSamples().map { it.topTimeMs }
        val (revDelayed, maxRevDelayed) = countReversalsDescending(samplesDelayed)
        println(
            "TRACE_AFTER_DELAYED_ACK: topAtRelease=$topAtRelease topAfterDelayedRelease=$topAfterDelayedRelease " +
                "finalTop=${samplesDelayed.lastOrNull()} reversals=$revDelayed maxReverseMs=$maxRevDelayed"
        )
        assertEquals("Delayed viewport ack must cause zero reversals", 0, revDelayed)
        assertEquals(topAtRelease, topAfterDelayedRelease)
        assertEquals(topAtRelease, samplesDelayed.lastOrNull())
    }

    @Test
    fun regression_previous_day_data_delivery_during_fling_preserves_anchor_and_date() {
        val (vm, api, getRoot) = mountAtDec8(
            buildDec7DenseWithDec8Empty(),
            nowIso = "2026-12-08T09:30:00Z",
            delayForDec7Ms = 120L
        )
        val root = getRoot()
        composeRule.waitUntil(3000) { !vm.timelineState.value.isLoading }
        composeRule.mainClock.autoAdvance = false

        val boundsBefore = composeRule.onNodeWithTag("timeline_canvas").fetchSemanticsNode().boundsInRoot
        // Pre-position at Dec 8 07:00 UTC (07:00 - 6h buffer = 01:00 Dec 8 -> Dec 7 NOT fetched yet)
        composeRule.runOnUiThread {
            vm.jumpToTimeMs(Instant.parse("2026-12-08T07:00:00Z").toEpochMilli())
        }
        repeat(3) { stepOneFrame(root) }

        TimelineTraceCounters.reset()
        api.entriesRequests.set(0)
        val datesObserved = mutableListOf<LocalDate>()
        performDownwardDragToEarlier(root, stepDy = 155f, steps = 8, stepMs = 16L, releaseAfter = true)

        // Step 10 fling frames across midnight while Dec 7 load is in-flight
        repeat(10) {
            stepOneFrame(root)
            datesObserved.add(vm.timelineState.value.activeDate)
        }
        // Complete Dec 7 paginated network delay (s1 p0 + s1 p1 + s2 = 240ms) MID-FLING and keep stepping
        composeRule.runOnUiThread {
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(320))
        }
        repeat(18) {
            stepOneFrame(root)
            datesObserved.add(vm.timelineState.value.activeDate)
        }

        val loadSamples = TimelineTraceCounters.snapshotSamples().map { it.topTimeMs }
        val (loadRev, loadMaxRevMs) = countReversalsDescending(loadSamples)
        val dateTransitions = datesObserved.zipWithNext().filter { it.first != it.second }
        val boundsAfter = composeRule.onNodeWithTag("timeline_canvas").fetchSemanticsNode().boundsInRoot
        println(
            "TRACE_AFTER_LOADING_MIDNIGHT_CROSS: reversals=$loadRev maxReverseMs=$loadMaxRevMs " +
                "dates=${datesObserved.distinct()} transitions=$dateTransitions " +
                "finalDate=${vm.timelineState.value.activeDate} loadedRecords=${vm.timelineState.value.records.size} " +
                "summaryCalcs=${TimelineTraceCounters.dailySummaryComputations.get()} " +
                "blockBuilds=${TimelineTraceCounters.spaceBlockBuilds.get()} " +
                "cacheMisses=${TimelineTraceCounters.layoutCacheMisses.get()} " +
                "textMeasures=${TimelineTraceCounters.textMeasurements.get()} " +
                "fetches=${api.entriesRequests.get()}"
        )
        assertEquals("Midnight crossing while previous day loads must have zero reversals", 0, loadRev)
        assertEquals(LocalDate.of(2026, 12, 7), vm.timelineState.value.activeDate)
        assertTrue(
            "activeDate must never flip back to Dec 8 once Dec 7 is reached; transitions=$dateTransitions",
            dateTransitions.none { it.first == LocalDate.of(2026, 12, 7) && it.second == LocalDate.of(2026, 12, 8) }
        )
        assertTrue("Expected Dec 7 dense entries delivered mid-fling, got ${vm.timelineState.value.records.size}", vm.timelineState.value.records.size >= 280)
        assertEquals("Canvas bounds must not shift during midnight cross & data load", boundsBefore, boundsAfter)
        assertTrue("Expected non-duplicated Dec 7 fetch (<=4 requests), got ${api.entriesRequests.get()}", api.entriesRequests.get() <= 4)
    }

    @Test
    fun polish_scroll_physics_checks_empty_and_dense() {
        val (vm, _, getRoot) = mountAtDec8(
            buildDec7DenseWithDec8Empty(),
            nowIso = "2026-12-08T10:30:00Z",
            delayForDec7Ms = null
        )
        composeRule.waitUntil(3000) { vm.timelineState.value.records.size >= 280 }
        composeRule.waitForIdle()
        val root = getRoot()
        composeRule.mainClock.autoAdvance = false

        fun runPhysicsSuite(label: String) {
            val cx = root.width * 0.45f
            val cy0 = root.height * 0.30f

            // 1. Slow drag and hold (pause >= 90ms before lift) -> tracks 1:1 with zero post-lift drift
            TimelineTraceCounters.reset()
            var t = SystemClock.uptimeMillis()
            val slowDownTime = t
            val dSlow = MotionEvent.obtain(slowDownTime, t, MotionEvent.ACTION_DOWN, cx, cy0, 0)
            composeRule.runOnUiThread { root.dispatchTouchEvent(dSlow) }
            dSlow.recycle()
            stepOneFrame(root)
            var cy = cy0
            repeat(10) {
                t += 16L
                cy += 18f
                val mv = MotionEvent.obtain(slowDownTime, t, MotionEvent.ACTION_MOVE, cx, cy, 0)
                composeRule.runOnUiThread { root.dispatchTouchEvent(mv) }
                mv.recycle()
                stepOneFrame(root)
            }
            val topBeforePause = TimelineTraceCounters.snapshotSamples().last().topTimeMs
            // Pause finger completely still for 96ms (6 frames) before ACTION_UP
            t += 96L
            val upPaused = MotionEvent.obtain(slowDownTime, t, MotionEvent.ACTION_UP, cx, cy, 0)
            composeRule.runOnUiThread { root.dispatchTouchEvent(upPaused) }
            upPaused.recycle()
            repeat(8) { stepOneFrame(root) }
            val topAfterPausedLift = TimelineTraceCounters.snapshotSamples().last().topTimeMs
            assertEquals("$label slow drag-and-hold must stop cleanly on lift", topBeforePause, topAfterPausedLift)

            // 2. Light flick vs fast flick travel distance + monotonic deceleration
            TimelineTraceCounters.reset()
            performDownwardDragToEarlier(root, stepDy = 45f, steps = 4, stepMs = 16L, releaseAfter = true)
            val lightReleaseTop = TimelineTraceCounters.snapshotSamples().last().topTimeMs
            repeat(24) { stepOneFrame(root) }
            val lightSamples = TimelineTraceCounters.snapshotSamples().map { it.topTimeMs }
            val lightEndTop = lightSamples.last()
            val lightCoastMs = lightReleaseTop - lightEndTop
            val (lightRev, _) = countReversalsDescending(lightSamples)

            TimelineTraceCounters.reset()
            performDownwardDragToEarlier(root, stepDy = 135f, steps = 6, stepMs = 16L, releaseAfter = true)
            val fastReleaseTop = TimelineTraceCounters.snapshotSamples().last().topTimeMs
            repeat(24) { stepOneFrame(root) }
            val fastSamples = TimelineTraceCounters.snapshotSamples().map { it.topTimeMs }
            val fastEndTop = fastSamples.last()
            val fastCoastMs = fastReleaseTop - fastEndTop
            val (fastRev, _) = countReversalsDescending(fastSamples)

            assertEquals("$label light flick must have 0 reversals", 0, lightRev)
            assertEquals("$label fast flick must have 0 reversals", 0, fastRev)
            assertTrue("$label light flick should coast (>0ms), got $lightCoastMs", lightCoastMs > 0L)
            assertTrue("$label fast flick ($fastCoastMs ms) must travel farther than light ($lightCoastMs ms)", fastCoastMs > lightCoastMs)

            // 3. Catch active fling and reverse direction in the SAME gesture (plus must NOT open New Entry)
            TimelineTraceCounters.reset()
            performDownwardDragToEarlier(root, stepDy = 130f, steps = 6, stepMs = 16L, releaseAfter = true)
            repeat(3) { stepOneFrame(root) }
            val caughtTop = TimelineTraceCounters.snapshotSamples().last().topTimeMs
            t = SystemClock.uptimeMillis()
            val catchDownTime = t
            var revY = root.height * 0.55f
            val catchDown = MotionEvent.obtain(catchDownTime, t, MotionEvent.ACTION_DOWN, cx, revY, 0)
            composeRule.runOnUiThread { root.dispatchTouchEvent(catchDown) }
            catchDown.recycle()
            repeat(3) { stepOneFrame(root) }
            val heldAfterCatch = TimelineTraceCounters.snapshotSamples().last().topTimeMs
            assertEquals("$label catching fling must freeze timeline immediately", caughtTop, heldAfterCatch)

            // Reverse direction upward in same gesture
            repeat(8) {
                t += 16L
                revY -= 42f
                val mvRev = MotionEvent.obtain(catchDownTime, t, MotionEvent.ACTION_MOVE, cx, revY, 0)
                composeRule.runOnUiThread { root.dispatchTouchEvent(mvRev) }
                mvRev.recycle()
                stepOneFrame(root)
            }
            val topAfterReverse = TimelineTraceCounters.snapshotSamples().last().topTimeMs
            assertTrue("$label reversing drag must move forward in time", topAfterReverse > caughtTop)
            t += 80L // pause and lift cleanly
            val revUp = MotionEvent.obtain(catchDownTime, t, MotionEvent.ACTION_UP, cx, revY, 0)
            composeRule.runOnUiThread { root.dispatchTouchEvent(revUp) }
            revUp.recycle()
            repeat(4) { stepOneFrame(root) }
            assertEquals("$label catch-and-reverse must never open New Entry", EntrySheetState.Closed, vm.sheetState.value)

            // 4. Pinch-to-one-finger transition (2 fingers pinch -> lift 1 -> continue pan + lift)
            val dpBeforePinch = vm.viewportState.value.dpPerSecond
            val source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            val props = arrayOf(
                MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER },
                MotionEvent.PointerProperties().apply { id = 1; toolType = MotionEvent.TOOL_TYPE_FINGER }
            )
            fun single(yA: Float) = arrayOf(
                MotionEvent.PointerCoords().apply { x = cx; y = yA; pressure = 1f; size = 1f }
            )
            fun two(yA: Float, yB: Float) = arrayOf(
                MotionEvent.PointerCoords().apply { x = cx; y = yA; pressure = 1f; size = 1f },
                MotionEvent.PointerCoords().apply { x = cx; y = yB; pressure = 1f; size = 1f }
            )
            t = SystemClock.uptimeMillis()
            val pinchDownTime = t
            val p0Down = MotionEvent.obtain(
                pinchDownTime, t, MotionEvent.ACTION_DOWN,
                1, props, single(root.height * 0.35f), 0, 0, 1f, 1f, 0, 0, source, 0
            )
            composeRule.runOnUiThread { root.dispatchTouchEvent(p0Down) }
            p0Down.recycle()
            stepOneFrame(root)
            t += 16L
            val p1Down = MotionEvent.obtain(
                pinchDownTime, t,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                2, props, two(root.height * 0.35f, root.height * 0.55f), 0, 0, 1f, 1f, 0, 0, source, 0
            )
            composeRule.runOnUiThread { root.dispatchTouchEvent(p1Down) }
            p1Down.recycle()
            stepOneFrame(root)
            // Spread fingers apart slightly (zoom in)
            t += 16L
            val pSpread = MotionEvent.obtain(
                pinchDownTime, t, MotionEvent.ACTION_MOVE,
                2, props, two(root.height * 0.28f, root.height * 0.62f), 0, 0, 1f, 1f, 0, 0, source, 0
            )
            composeRule.runOnUiThread { root.dispatchTouchEvent(pSpread) }
            pSpread.recycle()
            stepOneFrame(root)
            val topAtPointerUp = TimelineTraceCounters.snapshotSamples().last().topTimeMs
            // Release pointer 1 -> transition to 1 finger
            t += 16L
            val p1Up = MotionEvent.obtain(
                pinchDownTime, t,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                2, props, two(root.height * 0.28f, root.height * 0.62f), 0, 0, 1f, 1f, 0, 0, source, 0
            )
            composeRule.runOnUiThread { root.dispatchTouchEvent(p1Up) }
            p1Up.recycle()
            stepOneFrame(root)
            val topImmediatelyAfterPointerUp = TimelineTraceCounters.snapshotSamples().last().topTimeMs
            val jumpMs = kotlin.math.abs(topImmediatelyAfterPointerUp - topAtPointerUp)
            assertTrue("$label pinch-to-1-finger release jump too large: $jumpMs ms", jumpMs <= 60_000L)
            // Pan with remaining 1 finger & release
            var singleY = root.height * 0.28f
            repeat(4) {
                t += 16L
                singleY += 32f
                val mv1 = MotionEvent.obtain(
                    pinchDownTime, t, MotionEvent.ACTION_MOVE,
                    1, props, single(singleY), 0, 0, 1f, 1f, 0, 0, source, 0
                )
                composeRule.runOnUiThread { root.dispatchTouchEvent(mv1) }
                mv1.recycle()
                stepOneFrame(root)
            }
            t += 80L
            val p0Up = MotionEvent.obtain(
                pinchDownTime, t, MotionEvent.ACTION_UP,
                1, props, single(singleY), 0, 0, 1f, 1f, 0, 0, source, 0
            )
            composeRule.runOnUiThread { root.dispatchTouchEvent(p0Up) }
            p0Up.recycle()
            repeat(3) { stepOneFrame(root) }
            val dpAfterPinch = TimelineTraceCounters.snapshotSamples().last().dpPerSecond
            assertTrue("$label pinch should zoom in from $dpBeforePinch, got $dpAfterPinch", dpAfterPinch > dpBeforePinch)
            assertEquals(EntrySheetState.Closed, vm.sheetState.value)

            println(
                "PHYSICS_SUITE[$label]: slowHoldDriftMs=${topAfterPausedLift - topBeforePause} " +
                    "lightCoastMs=$lightCoastMs fastCoastMs=$fastCoastMs " +
                    "catchHoldDriftMs=${heldAfterCatch - caughtTop} reverseDeltaMs=${topAfterReverse - caughtTop} " +
                    "pinchToOneJumpMs=$jumpMs dpBefore=$dpBeforePinch dpAfter=$dpAfterPinch"
            )
        }

        // Run suite on EMPTY Dec 8 morning
        runPhysicsSuite("EMPTY_DEC8")

        // Jump into DENSE Dec 7 evening (17:00 UTC) at default zoom and repeat suite
        composeRule.runOnUiThread {
            vm.zoomByFactor(0.65)
            vm.jumpToTimeMs(Instant.parse("2026-12-07T17:00:00Z").toEpochMilli())
        }
        repeat(4) { stepOneFrame(root) }
        runPhysicsSuite("DENSE_DEC7")
    }
}
