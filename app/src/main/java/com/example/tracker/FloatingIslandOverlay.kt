package com.example.tracker

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.setViewTreeOnBackPressedDispatcherOwner
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.domain.CurrentProspectStatus
import com.example.domain.ProspectUnavailableReason
import com.example.domain.tracker.TrackerLiveSnapshot
import com.example.ui.components.DuospectIslandOverlaySurface
import com.example.ui.components.HeaderCarouselTokens
import com.example.ui.components.IslandExpandedPanel
import com.example.ui.theme.DuospectTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

data class IslandScreenInsets(
    val screenWidthPx: Int,
    val screenHeightPx: Int,
    val density: Float,
    val statusBarTopPx: Int,
    val cutoutTopPx: Int,
    val safeLeftPx: Int,
    val safeRightPx: Int,
    val safeBottomPx: Int
)

data class IslandWindowGeometry(
    val collapsedYOffsetPx: Int,
    val collapsedXOffsetPx: Int,
    val safeLeftPx: Int,
    val safeRightPx: Int,
    val safeBottomPx: Int,
    val maxSafeWidthDp: Dp,
    val expandedMaxHeightDp: Dp
)

object IslandWindowPlacement {
    fun compute(insets: IslandScreenInsets): IslandWindowGeometry {
        val safeDensity = insets.density.coerceAtLeast(1f)
        val topGapPx = (6f * safeDensity).roundToInt()
        val topInsetPx = maxOf(insets.statusBarTopPx, insets.cutoutTopPx)
        val horizontalMarginPx = (12f * safeDensity).roundToInt()
        val safeWidthPx = (insets.screenWidthPx - insets.safeLeftPx - insets.safeRightPx - horizontalMarginPx * 2)
            .coerceAtLeast((196f * safeDensity).roundToInt())
        val maxSafeWidthDp = (safeWidthPx / safeDensity).dp
        val xOffsetPx = (insets.safeLeftPx - insets.safeRightPx) / 2
        val availableHeightPx = (insets.screenHeightPx - topInsetPx - topGapPx - insets.safeBottomPx - (72f * safeDensity).roundToInt())
            .coerceAtLeast((220f * safeDensity).roundToInt())

        return IslandWindowGeometry(
            collapsedYOffsetPx = topInsetPx + topGapPx,
            collapsedXOffsetPx = xOffsetPx,
            safeLeftPx = insets.safeLeftPx + horizontalMarginPx,
            safeRightPx = insets.safeRightPx + horizontalMarginPx,
            safeBottomPx = insets.safeBottomPx + (16f * safeDensity).roundToInt(),
            maxSafeWidthDp = maxSafeWidthDp,
            expandedMaxHeightDp = (availableHeightPx / safeDensity).dp
        )
    }

    fun readCurrentInsets(
        context: Context,
        windowManager: WindowManager,
        attachedRootView: View? = null
    ): IslandScreenInsets {
        val dm = context.resources.displayMetrics
        val density = dm.density.coerceAtLeast(1f)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            val bounds = metrics.bounds
            val wi = metrics.windowInsets
            val statusCutout = wi.getInsetsIgnoringVisibility(
                WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()
            )
            val navInsets = wi.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars())
            val cutout = wi.displayCutout
            return IslandScreenInsets(
                screenWidthPx = bounds.width().takeIf { it > 0 } ?: dm.widthPixels,
                screenHeightPx = bounds.height().takeIf { it > 0 } ?: dm.heightPixels,
                density = density,
                statusBarTopPx = statusCutout.top,
                cutoutTopPx = cutout?.safeInsetTop ?: 0,
                safeLeftPx = maxOf(statusCutout.left, cutout?.safeInsetLeft ?: 0),
                safeRightPx = maxOf(statusCutout.right, cutout?.safeInsetRight ?: 0),
                safeBottomPx = maxOf(navInsets.bottom, cutout?.safeInsetBottom ?: 0)
            )
        } else {
            @Suppress("DEPRECATION")
            val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
            val statusBarPx = if (resId > 0) context.resources.getDimensionPixelSize(resId) else (24f * density).roundToInt()
            val rootInsets = attachedRootView?.rootWindowInsets
            val cutout = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) rootInsets?.displayCutout else null
            return IslandScreenInsets(
                screenWidthPx = dm.widthPixels,
                screenHeightPx = dm.heightPixels,
                density = density,
                statusBarTopPx = statusBarPx,
                cutoutTopPx = cutout?.safeInsetTop ?: 0,
                safeLeftPx = cutout?.safeInsetLeft ?: 0,
                safeRightPx = cutout?.safeInsetRight ?: 0,
                safeBottomPx = (24f * density).roundToInt()
            )
        }
    }

    fun createCollapsedLayoutParams(geometry: IslandWindowGeometry): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = geometry.collapsedXOffsetPx
            y = geometry.collapsedYOffsetPx
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    fun createExpandedLayoutParams(): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }
}

private class OverlayViewTreeOwner :
    LifecycleOwner,
    ViewModelStoreOwner,
    SavedStateRegistryOwner,
    OnBackPressedDispatcherOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val savedStateController = SavedStateRegistryController.create(this)
    override val onBackPressedDispatcher = OnBackPressedDispatcher()

    init {
        savedStateController.performRestore(null)
    }

    override val lifecycle: Lifecycle
        get() = lifecycleRegistry

    override val viewModelStore: ViewModelStore
        get() = store

    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateController.savedStateRegistry

    fun onAttached() {
        if (lifecycleRegistry.currentState == Lifecycle.State.INITIALIZED) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        }
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    fun onPaused() {
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        }
    }

    fun onDestroyed() {
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.CREATED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
        store.clear()
    }
}

private class IslandOverlayContainerView(
    context: Context,
    private val onBackKeyPressed: () -> Boolean
) : FrameLayout(context) {
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
            if (onBackKeyPressed()) return true
        }
        return super.dispatchKeyEvent(event)
    }
}

class FloatingIslandOverlay(
    private val context: Context,
    private val onOpenTimelineDate: (LocalDate) -> Unit,
    private val onOpenTimelineEntry: (entryId: String, startMs: Long) -> Unit = { _, _ -> },
    private val onOpenTimelineToday: (LocalDate) -> Unit = onOpenTimelineDate,
    private val onStartTracking: () -> Boolean,
    private val onFinishSession: () -> Unit,
    private val onTrackerDrawerOpened: () -> Unit = {},
    private val onSelectPendingRun: (String) -> Unit = {},
    private val onSelectSaveSpace: (String) -> Unit = {},
    private val onSelectSaveAction: (String) -> Unit = {},
    private val onSaveAsRetrospect: (String) -> Unit = {},
    private val onRetryLoadSaveDestinations: () -> Unit = {},
    private val onRetryLoadSaveActions: (String) -> Unit = {},
    private val onOpenDuospectApp: (() -> Unit)? = null,
    private val onOpenUsageAccessSettings: () -> Unit,
    private val onSnooze: () -> Unit = {},
    private val wallClockMs: () -> Long = { System.currentTimeMillis() },
    private val zoneProvider: () -> ZoneId = { ZoneId.systemDefault() }
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var containerView: IslandOverlayContainerView? = null
    private var composeView: ComposeView? = null
    private var treeOwner: OverlayViewTreeOwner? = null
    private var isAttachedToWindowManager = false

    private var prospectStatusState by mutableStateOf<CurrentProspectStatus>(
        CurrentProspectStatus.Unavailable(ProspectUnavailableReason.LOADING)
    )
    private var trackerSnapshotState by mutableStateOf(TrackerLiveSnapshot())
    private var saveUiState by mutableStateOf(RetrospectSaveUiState())
    private var timelineSelectedDateState by mutableStateOf<LocalDate?>(null)
    private var expandedPanelState by mutableStateOf(IslandExpandedPanel.NONE)
    private var isWindowExpandedState by mutableStateOf(false)
    private var nowMillisState by mutableLongStateOf(wallClockMs())
    private var zoneIdState by mutableStateOf(zoneProvider())
    private var geometryState by mutableStateOf(
        IslandWindowPlacement.compute(
            IslandWindowPlacement.readCurrentInsets(context, windowManager, null)
        )
    )
    private var carouselPageRequestState by mutableStateOf<Pair<Int, Long>?>(null)
    private var carouselRequestSeq = 0L

    val isAttached: Boolean
        get() = isAttachedToWindowManager

    val currentVisibility: Int
        get() = containerView?.visibility ?: View.GONE

    val currentLayoutParams: WindowManager.LayoutParams?
        get() = containerView?.layoutParams as? WindowManager.LayoutParams

    val currentExpandedPanel: IslandExpandedPanel
        get() = expandedPanelState

    fun sync(
        islandState: DuospectIslandState,
        trackerSnapshot: TrackerLiveSnapshot,
        retrospectSaveState: RetrospectSaveUiState = saveUiState
    ) {
        if (prospectStatusState != islandState.prospectStatus) {
            prospectStatusState = islandState.prospectStatus
        }
        if (trackerSnapshotState != trackerSnapshot) {
            trackerSnapshotState = trackerSnapshot
        }
        if (saveUiState != retrospectSaveState) {
            saveUiState = retrospectSaveState
        }
        if (timelineSelectedDateState != islandState.timelineSelectedDate) {
            timelineSelectedDateState = islandState.timelineSelectedDate
        }
        val wallNow = wallClockMs()
        if (wallNow / 60_000L != nowMillisState / 60_000L) {
            nowMillisState = wallNow
        }
        val nextZone = zoneProvider()
        if (zoneIdState != nextZone) {
            zoneIdState = nextZone
        }

        if (!islandState.isIslandEnabled || !islandState.canDrawOverlays) {
            destroy()
            return
        }

        if (!islandState.isScreenInteractiveAndUnlocked || islandState.isSnoozed) {
            hideForLockOrSnooze()
            return
        }

        ensureAttached()
        containerView?.let { view ->
            if (view.visibility != View.VISIBLE) {
                view.visibility = View.VISIBLE
                applyLayoutParams()
            }
        }
    }

    fun onConfigurationChanged() {
        if (!isAttachedToWindowManager) return
        if (refreshGeometry() && !isWindowExpandedState) {
            applyLayoutParams()
        }
    }

    fun openTrackerDrawer() {
        if (!isAttachedToWindowManager) return
        expandedPanelState = IslandExpandedPanel.TRACKER
        if (!isWindowExpandedState) {
            isWindowExpandedState = true
            applyLayoutParams()
        }
    }

    fun collapse(immediateWindowShrink: Boolean = false) {
        expandedPanelState = IslandExpandedPanel.NONE
        if (immediateWindowShrink && isWindowExpandedState) {
            isWindowExpandedState = false
            applyLayoutParams()
        }
    }

    fun destroy() {
        expandedPanelState = IslandExpandedPanel.NONE
        isWindowExpandedState = false
        if (isAttachedToWindowManager) {
            containerView?.let { view ->
                runCatching { windowManager.removeViewImmediate(view) }
            }
            isAttachedToWindowManager = false
        }
        treeOwner?.onPaused()
        treeOwner?.onDestroyed()
        treeOwner = null
        composeView = null
        containerView = null
    }

    private fun hideForLockOrSnooze() {
        val wasExpanded = expandedPanelState != IslandExpandedPanel.NONE || isWindowExpandedState
        expandedPanelState = IslandExpandedPanel.NONE
        isWindowExpandedState = false
        if (wasExpanded) {
            applyLayoutParams()
        }
        containerView?.let { view ->
            if (view.visibility != View.GONE) {
                view.visibility = View.GONE
            }
        }
    }

    private fun ensureAttached() {
        if (isAttachedToWindowManager) return

        val owner = OverlayViewTreeOwner()
        val container = IslandOverlayContainerView(context) {
            if (expandedPanelState != IslandExpandedPanel.NONE) {
                collapse()
                true
            } else {
                false
            }
        }
        container.setViewTreeLifecycleOwner(owner)
        container.setViewTreeViewModelStoreOwner(owner)
        container.setViewTreeSavedStateRegistryOwner(owner)
        container.setViewTreeOnBackPressedDispatcherOwner(owner)

        val cv = ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                DuospectTheme {
                    val geom = geometryState
                    val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
                    DuospectIslandOverlaySurface(
                        prospectStatus = prospectStatusState,
                        trackerSnapshot = trackerSnapshotState,
                        expandedPanel = expandedPanelState,
                        timelineSelectedDate = timelineSelectedDateState,
                        nowMillis = nowMillisState,
                        zoneId = zoneIdState,
                        maxSafeWidth = geom.maxSafeWidthDp,
                        expandedTopPadding = (geom.collapsedYOffsetPx / density).dp,
                        expandedStartPadding = (geom.safeLeftPx / density).dp,
                        expandedEndPadding = (geom.safeRightPx / density).dp,
                        expandedBottomPadding = (geom.safeBottomPx / density).dp,
                        expandedMaxHeight = geom.expandedMaxHeightDp,
                        carouselPageRequest = carouselPageRequestState,
                        onExpandPanel = { panel ->
                            if (panel == IslandExpandedPanel.NONE) {
                                collapse()
                            } else {
                                expandedPanelState = panel
                                if (!isWindowExpandedState) {
                                    isWindowExpandedState = true
                                    applyLayoutParams()
                                }
                            }
                        },
                        onDismissExpanded = {
                            collapse()
                        },
                        onCollapseTransitionComplete = {
                            if (expandedPanelState == IslandExpandedPanel.NONE && isWindowExpandedState) {
                                isWindowExpandedState = false
                                applyLayoutParams()
                            }
                        },
                        onOpenTimelineDate = { selectedDate ->
                            collapse(immediateWindowShrink = true)
                            onOpenTimelineDate(selectedDate)
                        },
                        onOpenTimelineEntry = { entryId, startMs ->
                            collapse(immediateWindowShrink = true)
                            onOpenTimelineEntry(entryId, startMs)
                        },
                        onOpenTimelineToday = {
                            val today = Instant.ofEpochMilli(wallClockMs()).atZone(zoneProvider()).toLocalDate()
                            collapse(immediateWindowShrink = true)
                            onOpenTimelineToday(today)
                        },
                        saveState = saveUiState,
                        onTrackerDrawerOpened = onTrackerDrawerOpened,
                        onSelectPendingRun = onSelectPendingRun,
                        onSelectSaveSpace = onSelectSaveSpace,
                        onSelectSaveAction = onSelectSaveAction,
                        onSaveAsRetrospect = onSaveAsRetrospect,
                        onRetryLoadSaveDestinations = onRetryLoadSaveDestinations,
                        onRetryLoadSaveActions = onRetryLoadSaveActions,
                        onOpenDuospectApp = onOpenDuospectApp?.let { openApp ->
                            {
                                collapse(immediateWindowShrink = true)
                                openApp()
                            }
                        },
                        onStartTracking = {
                            val started = onStartTracking()
                            if (started) {
                                carouselPageRequestState = HeaderCarouselTokens.PAGE_ACTIVITY to ++carouselRequestSeq
                            }
                        },
                        onFinishSession = {
                            onFinishSession()
                        },
                        onOpenUsageAccessSettings = {
                            collapse(immediateWindowShrink = true)
                            onOpenUsageAccessSettings()
                        },
                        onSnooze = {
                            onSnooze()
                        }
                    )
                }
            }
        }

        container.addView(
            cv,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            container.setOnApplyWindowInsetsListener { v, insets ->
                if (refreshGeometry() && !isWindowExpandedState) {
                    v.post {
                        if (!isWindowExpandedState && isAttachedToWindowManager) {
                            applyLayoutParams()
                        }
                    }
                }
                v.onApplyWindowInsets(insets)
            }
        }

        owner.onAttached()
        refreshGeometry()
        val params = currentDesiredLayoutParams()
        windowManager.addView(container, params)

        treeOwner = owner
        containerView = container
        composeView = cv
        isAttachedToWindowManager = true
    }

    private fun refreshGeometry(): Boolean {
        val insets = IslandWindowPlacement.readCurrentInsets(context, windowManager, containerView)
        val computed = IslandWindowPlacement.compute(insets)
        return if (computed != geometryState) {
            geometryState = computed
            true
        } else {
            false
        }
    }

    private fun currentDesiredLayoutParams(): WindowManager.LayoutParams {
        return if (!isWindowExpandedState) {
            IslandWindowPlacement.createCollapsedLayoutParams(geometryState)
        } else {
            IslandWindowPlacement.createExpandedLayoutParams()
        }
    }

    private fun applyLayoutParams() {
        val view = containerView ?: return
        val cv = composeView ?: return
        val desiredChildSize = if (isWindowExpandedState) {
            FrameLayout.LayoutParams.MATCH_PARENT
        } else {
            FrameLayout.LayoutParams.WRAP_CONTENT
        }
        val childLp = cv.layoutParams as? FrameLayout.LayoutParams
        if (childLp != null && (childLp.width != desiredChildSize || childLp.height != desiredChildSize)) {
            childLp.width = desiredChildSize
            childLp.height = desiredChildSize
            cv.layoutParams = childLp
        }
        if (!isAttachedToWindowManager) return
        val params = currentDesiredLayoutParams()
        val existingLp = view.layoutParams as? WindowManager.LayoutParams
        val layoutChanged = existingLp == null ||
            existingLp.width != params.width ||
            existingLp.height != params.height ||
            existingLp.flags != params.flags ||
            existingLp.x != params.x ||
            existingLp.y != params.y ||
            existingLp.gravity != params.gravity
        if (layoutChanged) {
            runCatching { windowManager.updateViewLayout(view, params) }
        }
    }
}
