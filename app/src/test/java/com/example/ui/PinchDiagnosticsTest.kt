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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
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
import com.example.domain.TimelineCoordinateMath
import com.example.domain.TimelineTraceCounters
import com.example.ui.components.FrostedGlassMode
import com.example.ui.screens.TimelineScreen
import com.example.ui.theme.DuospectTheme
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

private class PinchSessionStore(initial: OAuthSession? = null) : SessionStore {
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

private class PinchFakeApi(
    private val entries: List<EntryItem>
) : DuospectApi {
    override suspend fun getProfile() = Profile(id = "u1", display_name = "Alex")
    override suspend fun listSpaces(): List<Space> = listOf(
        Space(id = "s1", name = "Personal"),
        Space(id = "s2", name = "Work")
    )

    override suspend fun getSpace(spaceId: String) = listSpaces().first { it.id == spaceId }
    override suspend fun createSpace(name: String) = Space(id = "s-new", name = name)
    override suspend fun updateSpace(payload: JsonObject) = listSpaces().first()
    override suspend fun joinSpace(inviteCode: String) = Space(id = "s-j", name = "Joined")
    override suspend fun leaveSpace(spaceId: String) = OperationSuccessResponse(success = true)
    override suspend fun listMembers(spaceId: String) = listOf(SpaceMember("u1", "Alex"))
    override suspend fun listActions(spaceId: String) = listOf(
        ActionItem(
            id = "a1",
            space_id = spaceId,
            name = "Focus",
            unit = "min",
            metadata = buildJsonObject { put("color", JsonPrimitive("#64A8FF")) }
        )
    )

    override suspend fun createAction(payload: JsonObject) = listActions("s1").first()
    override suspend fun updateAction(payload: JsonObject) = listActions("s1").first()
    override suspend fun deleteAction(actionId: String) = OperationSuccessResponse(success = true)
    override suspend fun listEntriesPage(
        spaceId: String,
        startIso: String,
        endIso: String,
        limit: Int,
        offset: Int
    ): List<EntryItem> {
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
class PinchDiagnosticsTest {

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

    private fun buildDenseEntries(): List<EntryItem> {
        val list = mutableListOf<EntryItem>()
        list.add(EntryItem("long-work", "s1", "a1", "u1", EntryMode.PROSPECT, "Architecture", 120.0, "2026-12-07T16:30:00Z", "2026-12-07T19:00:00Z"))
        val base = Instant.parse("2026-12-07T16:00:00Z")
        for (i in 0 until 240) {
            val s = base.plusSeconds(i * 60L)
            list.add(
                EntryItem(
                    id = "d-$i",
                    space_id = if (i % 3 == 0) "s2" else "s1",
                    action_id = "a1",
                    created_by = "u1",
                    mode = if (i % 4 == 0) EntryMode.PROSPECT else EntryMode.RETROSPECT,
                    label = "Task #$i",
                    value = 1.0,
                    start_time = s.toString(),
                    end_time = s.plusSeconds(20L).toString(),
                    action_name = "Focus",
                    action_unit = "min"
                )
            )
        }
        return list
    }

    private fun stepOneFrame(root: View): Double {
        val f0 = System.nanoTime()
        composeRule.mainClock.advanceTimeBy(16L)
        composeRule.runOnUiThread {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            root.draw(drawCanvas)
        }
        return (System.nanoTime() - f0) / 1_000_000.0
    }

    @Test
    fun trace_dense_pinch_slow_reversal_limits_and_pointer_lift() {
        runDensePinchScenario(FrostedGlassMode.BLUR_GLASS, "BLUR_GLASS")
    }

    @Test
    fun trace_dense_pinch_with_translucent_fallback() {
        runDensePinchScenario(FrostedGlassMode.TRANSLUCENT_FALLBACK, "TRANSLUCENT_FALLBACK")
    }

    private fun runDensePinchScenario(frostedGlassMode: FrostedGlassMode, label: String) {
        val api = PinchFakeApi(buildDenseEntries())
        val oauth = OAuthManager(
            httpClient = OkHttpClient(),
            sessionStore = PinchSessionStore(
                OAuthSession("tok", "ref", (System.currentTimeMillis() / 1000L) + 3600L, "c1", "https://example.com/token", "u1")
            ),
            apiBaseUrl = "https://example.com",
            fallbackAuthBaseUrl = "https://example.com",
            redirectUri = "duospect://oauth/callback"
        )
        val nowMs = Instant.parse("2026-12-07T18:00:00Z").toEpochMilli()
        val vm = DuospectViewModel(
            oauthManager = oauth,
            repository = DuospectRepository(api),
            clockNowMillis = { nowMs },
            zoneProvider = { ZoneId.of("UTC") }
        )

        var hostView: View? = null
        var densityScale = 2.625f
        composeRule.setContent {
            hostView = LocalView.current
            densityScale = LocalDensity.current.density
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
                        onDismissNotice = vm::dismissNotice,
                        frostedGlassMode = frostedGlassMode
                    )
                }
            }
        }
        composeRule.waitUntil(5000) { !vm.timelineState.value.isLoading && vm.timelineState.value.records.size >= 240 }
        composeRule.waitForIdle()
        val root = hostView!!
        composeRule.runOnUiThread { root.draw(drawCanvas) }

        val canvasBounds = composeRule.onNodeWithTag("timeline_canvas").fetchSemanticsNode().boundsInRoot
        val cx = canvasBounds.center.x
        // Midpoint inside timeline_canvas in screen/root coords:
        val canvasHeight = canvasBounds.height
        val cy = canvasBounds.top + canvasHeight * 0.45f
        val localMidY = cy - canvasBounds.top

        composeRule.mainClock.autoAdvance = false
        TimelineTraceCounters.reset()

        val initialSample = run {
            stepOneFrame(root)
            TimelineTraceCounters.snapshotSamples().last()
        }
        val initialPxPerMs = (initialSample.dpPerSecond * densityScale) / 1000.0
        val expectedMidTimeMs = TimelineCoordinateMath.yToTimeMs(localMidY, initialSample.topTimeMs, initialPxPerMs)
        val hour18Ms = Instant.parse("2026-12-07T18:00:00Z").toEpochMilli()

        var t = SystemClock.uptimeMillis()
        val downTime = t
        val source = android.view.InputDevice.SOURCE_TOUCHSCREEN
        val props = arrayOf(
            MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER },
            MotionEvent.PointerProperties().apply { id = 1; toolType = MotionEvent.TOOL_TYPE_FINGER }
        )
        fun singleCoord(px: Float, py: Float) = arrayOf(
            MotionEvent.PointerCoords().apply { x = px; y = py; pressure = 1f; size = 1f }
        )
        fun twoCoords(y0: Float, y1: Float) = arrayOf(
            MotionEvent.PointerCoords().apply { x = cx; y = y0; pressure = 1f; size = 1f },
            MotionEvent.PointerCoords().apply { x = cx; y = y1; pressure = 1f; size = 1f }
        )

        val frameTimes = mutableListOf<Double>()
        var y0 = cy - 60f
        val y1 = cy + 160f // intentionally asymmetric around cy!

        // 1. Finger 0 down + small drag beyond touchSlop, then Finger 1 down
        val d0 = MotionEvent.obtain(downTime, t, MotionEvent.ACTION_DOWN, 1, props, singleCoord(cx, y0), 0, 0, 1f, 1f, 0, 0, source, 0)
        composeRule.runOnUiThread { root.dispatchTouchEvent(d0) }
        d0.recycle()
        frameTimes += stepOneFrame(root)

        t += 16L
        y0 += 35f
        val preMove = MotionEvent.obtain(downTime, t, MotionEvent.ACTION_MOVE, 1, props, singleCoord(cx, y0), 0, 0, 1f, 1f, 0, 0, source, 0)
        composeRule.runOnUiThread { root.dispatchTouchEvent(preMove) }
        preMove.recycle()
        frameTimes += stepOneFrame(root)

        val sampleBeforePtrDown = TimelineTraceCounters.snapshotSamples().last()

        // 2nd finger touches down at y1 (centroid shifts from y0 to (y0 + y1)/2)
        t += 16L
        val d1 = MotionEvent.obtain(
            downTime, t,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            2, props, twoCoords(y0, y1), 0, 0, 1f, 1f, 0, 0, source, 0
        )
        composeRule.runOnUiThread { root.dispatchTouchEvent(d1) }
        d1.recycle()
        frameTimes += stepOneFrame(root)
        val sampleAfterPtrDown = TimelineTraceCounters.snapshotSamples().last()

        val ptrDownHour18BeforeY = TimelineCoordinateMath.timeToY(
            hour18Ms,
            sampleBeforePtrDown.topTimeMs,
            (sampleBeforePtrDown.dpPerSecond * densityScale) / 1000.0
        )
        val ptrDownHour18AfterY = TimelineCoordinateMath.timeToY(
            hour18Ms,
            sampleAfterPtrDown.topTimeMs,
            (sampleAfterPtrDown.dpPerSecond * densityScale) / 1000.0
        )

        val midYScreen = (y0 + y1) / 2f
        val midYLocal = midYScreen - canvasBounds.top
        val midRefAfterPtrDown = TimelineCoordinateMath.yToTimeMs(
            midYLocal,
            sampleAfterPtrDown.topTimeMs,
            (sampleAfterPtrDown.dpPerSecond * densityScale) / 1000.0
        )

        fun countColumnShuffles(
            prev: List<com.example.domain.RenderedCardPlacement>,
            curr: List<com.example.domain.RenderedCardPlacement>
        ): Int {
            val prevMap = prev.associateBy { it.id }
            var changes = 0
            for (c in curr) {
                val p = prevMap[c.id] ?: continue
                if (p.columnIndex != c.columnIndex || p.columnCount != c.columnCount || abs(p.leftFraction - c.leftFraction) > 1e-4f) {
                    changes++
                }
            }
            return changes
        }

        val ptrDownColShuffles = countColumnShuffles(sampleBeforePtrDown.cards, sampleAfterPtrDown.cards)

        // 2. Slow pinch IN (expanding span -> zooming in to 5.5h limit)
        var maxPinchInDriftMs = 0L
        var maxPinchOutDriftMs = 0L
        var clampedColShuffles = 0
        var totalColShuffles = ptrDownColShuffles
        var span = (y1 - y0) / 2f
        repeat(18) {
            span += 24f
            t += 16L
            val mv = MotionEvent.obtain(
                downTime, t, MotionEvent.ACTION_MOVE,
                2, props, twoCoords(midYScreen - span, midYScreen + span), 0, 0, 1f, 1f, 0, 0, source, 0
            )
            composeRule.runOnUiThread { root.dispatchTouchEvent(mv) }
            mv.recycle()
            frameTimes += stepOneFrame(root)
            val all = TimelineTraceCounters.snapshotSamples()
            val prevS = all[all.size - 2]
            val s = all.last()
            val sc = countColumnShuffles(prevS.cards, s.cards)
            totalColShuffles += sc
            if (abs(s.dpPerSecond - prevS.dpPerSecond) < 1e-9) clampedColShuffles += sc
            val curMidMs = TimelineCoordinateMath.yToTimeMs(midYLocal, s.topTimeMs, (s.dpPerSecond * densityScale) / 1000.0)
            val drift = abs(curMidMs - midRefAfterPtrDown)
            if (drift > maxPinchInDriftMs) maxPinchInDriftMs = drift
        }
        val sampleAtMaxZoom = TimelineTraceCounters.snapshotSamples().last()

        // 3. Reversal pinch OUT (shrinking span -> zooming out to 11h limit)
        repeat(24) {
            span = (span - 20f).coerceAtLeast(35f)
            t += 16L
            val mv = MotionEvent.obtain(
                downTime, t, MotionEvent.ACTION_MOVE,
                2, props, twoCoords(midYScreen - span, midYScreen + span), 0, 0, 1f, 1f, 0, 0, source, 0
            )
            composeRule.runOnUiThread { root.dispatchTouchEvent(mv) }
            mv.recycle()
            frameTimes += stepOneFrame(root)
            val all = TimelineTraceCounters.snapshotSamples()
            val prevS = all[all.size - 2]
            val s = all.last()
            val sc = countColumnShuffles(prevS.cards, s.cards)
            totalColShuffles += sc
            if (abs(s.dpPerSecond - prevS.dpPerSecond) < 1e-9) clampedColShuffles += sc
            val curMidMs = TimelineCoordinateMath.yToTimeMs(midYLocal, s.topTimeMs, (s.dpPerSecond * densityScale) / 1000.0)
            val drift = abs(curMidMs - midRefAfterPtrDown)
            if (drift > maxPinchOutDriftMs) maxPinchOutDriftMs = drift
        }
        val sampleBeforePtrUp = TimelineTraceCounters.snapshotSamples().last()
        val hour18BeforeLiftY = TimelineCoordinateMath.timeToY(
            hour18Ms,
            sampleBeforePtrUp.topTimeMs,
            (sampleBeforePtrUp.dpPerSecond * densityScale) / 1000.0
        )

        // 4. Lift finger 1 (`ACTION_POINTER_UP`), keeping finger 0 stationary!
        t += 16L
        val u1 = MotionEvent.obtain(
            downTime, t,
            MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            2, props, twoCoords(midYScreen - span, midYScreen + span), 0, 0, 1f, 1f, 0, 0, source, 0
        )
        composeRule.runOnUiThread { root.dispatchTouchEvent(u1) }
        u1.recycle()
        frameTimes += stepOneFrame(root)

        val sampleAfterPtrUp = TimelineTraceCounters.snapshotSamples().last()
        val ptrUpColShuffles = countColumnShuffles(sampleBeforePtrUp.cards, sampleAfterPtrUp.cards)
        totalColShuffles += ptrUpColShuffles
        val hour18AfterLiftY = TimelineCoordinateMath.timeToY(
            hour18Ms,
            sampleAfterPtrUp.topTimeMs,
            (sampleAfterPtrUp.dpPerSecond * densityScale) / 1000.0
        )

        // Small post-lift hold move on remaining finger 0
        t += 16L
        val mvHold = MotionEvent.obtain(downTime, t, MotionEvent.ACTION_MOVE, 1, props, singleCoord(cx, midYScreen - span), 0, 0, 1f, 1f, 0, 0, source, 0)
        composeRule.runOnUiThread { root.dispatchTouchEvent(mvHold) }
        mvHold.recycle()
        frameTimes += stepOneFrame(root)
        val sampleAfterPostLiftMove = TimelineTraceCounters.snapshotSamples().last()
        val hour18AfterHoldY = TimelineCoordinateMath.timeToY(
            hour18Ms,
            sampleAfterPostLiftMove.topTimeMs,
            (sampleAfterPostLiftMove.dpPerSecond * densityScale) / 1000.0
        )

        t += 16L
        val u0 = MotionEvent.obtain(downTime, t, MotionEvent.ACTION_UP, 1, props, singleCoord(cx, midYScreen - span), 0, 0, 1f, 1f, 0, 0, source, 0)
        composeRule.runOnUiThread { root.dispatchTouchEvent(u0) }
        u0.recycle()
        frameTimes += stepOneFrame(root)
        repeat(4) { frameTimes += stepOneFrame(root) }

        val finalSample = TimelineTraceCounters.snapshotSamples().last()
        val releaseColShuffles = countColumnShuffles(sampleAfterPostLiftMove.cards, finalSample.cards)
        val sorted = frameTimes.sorted()
        val p95 = sorted[(sorted.size * 0.95).toInt().coerceAtMost(sorted.lastIndex)]
        val maxMidDriftMs = maxOf(maxPinchInDriftMs, maxPinchOutDriftMs)

        val summaryCalcs = TimelineTraceCounters.dailySummaryComputations.get()
        println(
            "PINCH_DIAGNOSTIC[$label]: " +
                "ptrDownHourJumpPx=${"%.2f".format(abs(ptrDownHour18AfterY - ptrDownHour18BeforeY))} " +
                "ptrUpHourJumpPx=${"%.2f".format(abs(hour18AfterLiftY - hour18BeforeLiftY))} " +
                "postLiftHoldJumpPx=${"%.2f".format(abs(hour18AfterHoldY - hour18BeforeLiftY))} " +
                "pinchInDriftMs=$maxPinchInDriftMs " +
                "pinchOutDriftMs=$maxPinchOutDriftMs " +
                "maxMidDriftMs=$maxMidDriftMs " +
                "ptrDownColShuffles=$ptrDownColShuffles " +
                "ptrUpColShuffles=$ptrUpColShuffles " +
                "clampedColShuffles=$clampedColShuffles " +
                "releaseColShuffles=$releaseColShuffles " +
                "totalColShuffles=$totalColShuffles " +
                "maxZoomDpSec=${"%.5f".format(sampleAtMaxZoom.dpPerSecond)} " +
                "minZoomDpSec=${"%.5f".format(sampleBeforePtrUp.dpPerSecond)} " +
                "finalTop=${finalSample.topTimeMs} " +
                "cacheMisses=${TimelineTraceCounters.layoutCacheMisses.get()} " +
                "textMeasures=${TimelineTraceCounters.textMeasurements.get()} " +
                "summaryCalcs=$summaryCalcs " +
                "frames=${frameTimes.size} avgFrameMs=${"%.2f".format(frameTimes.average())} " +
                "p95=${"%.2f".format(p95)} maxFrameMs=${"%.2f".format(frameTimes.maxOrNull() ?: 0.0)}"
        )

        val ptrDownJumpPx = abs(ptrDownHour18AfterY - ptrDownHour18BeforeY)
        val ptrUpJumpPx = abs(hour18AfterLiftY - hour18BeforeLiftY)
        val holdJumpPx = abs(hour18AfterHoldY - hour18BeforeLiftY)
        org.junit.Assert.assertTrue("Pointer-down hour jump was $ptrDownJumpPx px", ptrDownJumpPx <= 0.1f)
        org.junit.Assert.assertTrue("Pointer-lift hour jump was $ptrUpJumpPx px", ptrUpJumpPx <= 0.1f)
        org.junit.Assert.assertTrue("Post-lift hold jump was $holdJumpPx px", holdJumpPx <= 0.1f)
        org.junit.Assert.assertTrue("Midpoint drift was $maxMidDriftMs ms", maxMidDriftMs <= 5L)
        org.junit.Assert.assertEquals("Pointer-down column shuffles", 0, ptrDownColShuffles)
        org.junit.Assert.assertEquals("Pointer-lift column shuffles", 0, ptrUpColShuffles)
        org.junit.Assert.assertEquals("Clamped-zoom column shuffles", 0, clampedColShuffles)
        org.junit.Assert.assertEquals("Release column shuffles", 0, releaseColShuffles)
        org.junit.Assert.assertEquals("Summary/gradient must stay cached during pinch", 0, summaryCalcs)
    }
}
