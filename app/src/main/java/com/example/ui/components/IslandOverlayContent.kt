package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.CurrentProspectStatus
import com.example.domain.ProspectUnavailableReason
import com.example.domain.tracker.TrackerDurationFormatter
import com.example.domain.tracker.TrackerLiveSnapshot
import com.example.tracker.RetrospectSaveUiState
import com.example.ui.theme.DuospectColors
import com.example.ui.theme.DuospectMotion
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.rememberReducedMotionEnabled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

enum class IslandExpandedPanel {
    NONE,
    CALENDAR,
    TRACKER
}

private enum class CollapsedGestureAxis {
    UNDECIDED,
    HORIZONTAL,
    UPWARD
}

private val ISLAND_DATE_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("EEE, MMM d", Locale.getDefault())

private val ISLAND_COMPACT_DATE_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d", Locale.getDefault())

@Composable
fun DuospectIslandOverlaySurface(
    prospectStatus: CurrentProspectStatus,
    trackerSnapshot: TrackerLiveSnapshot,
    expandedPanel: IslandExpandedPanel,
    nowMillis: Long,
    zoneId: ZoneId,
    maxSafeWidth: Dp,
    timelineSelectedDate: LocalDate? = null,
    expandedTopPadding: Dp = 12.dp,
    expandedStartPadding: Dp = 12.dp,
    expandedEndPadding: Dp = 12.dp,
    expandedBottomPadding: Dp = 16.dp,
    expandedMaxHeight: Dp = 680.dp,
    carouselPageRequest: Pair<Int, Long>? = null,
    isAccessibilityFocusedOverride: Boolean = false,
    onExpandPanel: (IslandExpandedPanel) -> Unit,
    onDismissExpanded: () -> Unit,
    onCollapseTransitionComplete: () -> Unit = {},
    onOpenTimelineDate: (LocalDate) -> Unit,
    onOpenTimelineEntry: (entryId: String, startMs: Long) -> Unit = { _, _ -> onOpenTimelineDate(
        Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
    ) },
    onOpenTimelineToday: () -> Unit = {
        onOpenTimelineDate(Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate())
    },
    saveState: RetrospectSaveUiState = RetrospectSaveUiState(),
    onTrackerDrawerOpened: () -> Unit = {},
    onSelectPendingRun: (String) -> Unit = {},
    onSelectSaveSpace: (String) -> Unit = {},
    onSelectSaveAction: (String) -> Unit = {},
    onSaveAsRetrospect: (String) -> Unit = {},
    onRetryLoadSaveDestinations: () -> Unit = {},
    onRetryLoadSaveActions: (String) -> Unit = {},
    onOpenDuospectApp: (() -> Unit)? = null,
    onStartTracking: () -> Unit,
    onFinishSession: () -> Unit,
    onOpenUsageAccessSettings: () -> Unit,
    onSnooze: () -> Unit = {}
) {
    val reducedMotion = rememberReducedMotionEnabled()
    val touchExploration = rememberTouchExplorationEnabled()
    val todayDate = remember(nowMillis / 60_000L, zoneId) {
        Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
    }
    val effectiveSelectedDate = timelineSelectedDate ?: todayDate
    val pillWidth = maxSafeWidth.coerceIn(196.dp, 268.dp)

    // Hoisted across collapsed/expanded swaps so returning to collapsed preserves active carousel page.
    val pagerState = rememberPagerState(
        initialPage = HeaderCarouselTokens.PAGE_CURRENT,
        pageCount = { 2 }
    )

    val drawerVisibleState = remember {
        MutableTransitionState(expandedPanel != IslandExpandedPanel.NONE)
    }
    var activeDrawerPanel by remember {
        mutableStateOf(
            if (expandedPanel != IslandExpandedPanel.NONE) expandedPanel else IslandExpandedPanel.CALENDAR
        )
    }
    if (expandedPanel != IslandExpandedPanel.NONE) {
        activeDrawerPanel = expandedPanel
    }

    LaunchedEffect(expandedPanel) {
        drawerVisibleState.targetState = expandedPanel != IslandExpandedPanel.NONE
    }

    val latestOnCollapseComplete by rememberUpdatedState(onCollapseTransitionComplete)
    LaunchedEffect(expandedPanel, drawerVisibleState.isIdle, drawerVisibleState.currentState) {
        if (expandedPanel == IslandExpandedPanel.NONE &&
            drawerVisibleState.isIdle &&
            !drawerVisibleState.currentState
        ) {
            latestOnCollapseComplete()
        }
    }

    val isExpandedOrAnimatingOut = expandedPanel != IslandExpandedPanel.NONE ||
        drawerVisibleState.currentState ||
        !drawerVisibleState.isIdle

    if (expandedPanel != IslandExpandedPanel.NONE) {
        BackHandler(enabled = true) {
            onDismissExpanded()
        }
    }

    if (!isExpandedOrAnimatingOut) {
        Box(modifier = Modifier.testTag("island_collapsed_root")) {
            IslandCollapsedPill(
                pagerState = pagerState,
                prospectStatus = prospectStatus,
                trackerSnapshot = trackerSnapshot,
                todayDate = todayDate,
                pillWidth = pillWidth,
                pauseAutoRotation = touchExploration || isAccessibilityFocusedOverride,
                reducedMotion = reducedMotion,
                carouselPageRequest = carouselPageRequest,
                onTapProspectEntry = onOpenTimelineEntry,
                onTapProspectToday = onOpenTimelineToday,
                onTapDueTimeOrDate = { onExpandPanel(IslandExpandedPanel.CALENDAR) },
                onTapStartTracking = {
                    if (trackerSnapshot.hasUsageAccess) {
                        onStartTracking()
                    } else {
                        onExpandPanel(IslandExpandedPanel.TRACKER)
                    }
                },
                onTapRunningTracker = { onExpandPanel(IslandExpandedPanel.TRACKER) },
                onSnooze = onSnooze
            )
        }
    } else {
        val expandDurationMs = DuospectMotion.effectiveDurationMs(220, reducedMotion)
        val scrimAlpha by animateFloatAsState(
            targetValue = if (expandedPanel != IslandExpandedPanel.NONE) 0.34f else 0f,
            animationSpec = tween(durationMillis = expandDurationMs, easing = DuospectMotion.StandardEasing),
            label = "island_scrim_alpha"
        )

        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = scrimAlpha))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismissExpanded
                    )
                    .semantics { contentDescription = "Dismiss overlay" }
                    .testTag("island_dismiss_scrim")
            )

            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(bottom = expandedBottomPadding)
            ) {
                AnimatedVisibility(
                    visibleState = drawerVisibleState,
                    enter = fadeIn(tween(expandDurationMs, easing = DuospectMotion.StandardEasing)) +
                        slideInVertically(
                            animationSpec = tween(expandDurationMs, easing = DuospectMotion.StandardEasing),
                            initialOffsetY = { -it }
                        ),
                    exit = fadeOut(tween(expandDurationMs, easing = DuospectMotion.StandardEasing)) +
                        slideOutVertically(
                            animationSpec = tween(expandDurationMs, easing = DuospectMotion.StandardEasing),
                            targetOffsetY = { -it }
                        )
                ) {
                    val drawerMaxWidth = (maxSafeWidth + 24.dp).coerceIn(280.dp, 420.dp)
                    val topContentInset = expandedTopPadding.coerceAtLeast(8.dp)
                    when (activeDrawerPanel) {
                        IslandExpandedPanel.CALENDAR -> {
                            IslandTopDateDrawer(
                                selectedDate = effectiveSelectedDate,
                                todayDate = todayDate,
                                prospectStatus = prospectStatus,
                                topSafePadding = topContentInset,
                                maxWidth = drawerMaxWidth,
                                maxHeight = expandedMaxHeight + expandedTopPadding,
                                reducedMotion = reducedMotion,
                                onSelectDate = onOpenTimelineDate,
                                onDismiss = onDismissExpanded
                            )
                        }

                        IslandExpandedPanel.TRACKER -> {
                            LaunchedEffect(expandedPanel, trackerSnapshot.isTracking) {
                                if (!trackerSnapshot.isTracking) {
                                    onTrackerDrawerOpened()
                                }
                            }
                            IslandTopTrackerDrawer(
                                snapshot = trackerSnapshot,
                                saveState = saveState,
                                topSafePadding = topContentInset,
                                maxWidth = drawerMaxWidth,
                                maxHeight = expandedMaxHeight + expandedTopPadding,
                                reducedMotion = reducedMotion,
                                onStartTracking = onStartTracking,
                                onFinishSession = {
                                    onFinishSession()
                                    if (expandedPanel != IslandExpandedPanel.TRACKER) {
                                        onExpandPanel(IslandExpandedPanel.TRACKER)
                                    }
                                    onTrackerDrawerOpened()
                                },
                                onSelectPendingRun = onSelectPendingRun,
                                onSelectSaveSpace = onSelectSaveSpace,
                                onSelectSaveAction = onSelectSaveAction,
                                onSaveAsRetrospect = onSaveAsRetrospect,
                                onRetryLoadSaveDestinations = onRetryLoadSaveDestinations,
                                onRetryLoadSaveActions = onRetryLoadSaveActions,
                                onOpenDuospectApp = onOpenDuospectApp,
                                onOpenUsageAccessSettings = onOpenUsageAccessSettings,
                                onDismiss = onDismissExpanded
                            )
                        }

                        IslandExpandedPanel.NONE -> Unit
                    }
                }
            }
        }
    }
}

@Composable
fun IslandCollapsedPill(
    pagerState: PagerState,
    prospectStatus: CurrentProspectStatus,
    trackerSnapshot: TrackerLiveSnapshot,
    todayDate: LocalDate,
    pillWidth: Dp,
    pauseAutoRotation: Boolean,
    reducedMotion: Boolean,
    carouselPageRequest: Pair<Int, Long>?,
    onTapProspectEntry: (entryId: String, startMs: Long) -> Unit,
    onTapProspectToday: () -> Unit,
    onTapDueTimeOrDate: () -> Unit,
    onTapStartTracking: () -> Unit,
    onTapRunningTracker: () -> Unit,
    onSnooze: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var isPointerInteracting by remember { mutableStateOf(false) }
    var isInputFocused by remember { mutableStateOf(false) }
    var manualSwitchSeq by remember { mutableIntStateOf(0) }
    var lockedDownPage by remember { mutableStateOf<Int?>(null) }
    var dragUpOffsetPx by remember { mutableFloatStateOf(0f) }

    val latestOnSnooze by rememberUpdatedState(onSnooze)
    val latestOnTapProspectEntry by rememberUpdatedState(onTapProspectEntry)
    val latestOnTapProspectToday by rememberUpdatedState(onTapProspectToday)
    val latestOnTapDueTimeOrDate by rememberUpdatedState(onTapDueTimeOrDate)
    val latestOnTapStartTracking by rememberUpdatedState(onTapStartTracking)
    val latestOnTapRunningTracker by rememberUpdatedState(onTapRunningTracker)
    val latestProspectStatus by rememberUpdatedState(prospectStatus)
    val latestTrackerSnapshot by rememberUpdatedState(trackerSnapshot)

    LaunchedEffect(carouselPageRequest) {
        val req = carouselPageRequest ?: return@LaunchedEffect
        val target = req.first.coerceIn(0, 1)
        if (pagerState.currentPage != target) {
            if (reducedMotion) {
                pagerState.scrollToPage(target)
            } else {
                pagerState.animateScrollToPage(
                    target,
                    animationSpec = tween(
                        durationMillis = DuospectMotion.STEP_DURATION_MS,
                        easing = DuospectMotion.StandardEasing
                    )
                )
            }
        }
        manualSwitchSeq++
    }

    val shouldPauseTimer = pauseAutoRotation || isPointerInteracting || isInputFocused

    LaunchedEffect(
        shouldPauseTimer,
        pagerState.settledPage,
        manualSwitchSeq,
        reducedMotion
    ) {
        if (shouldPauseTimer) return@LaunchedEffect
        withContext(Dispatchers.Main) {
            delay(HeaderCarouselTokens.ROTATION_INTERVAL_MS)
        }
        if (shouldPauseTimer || pagerState.isScrollInProgress) return@LaunchedEffect
        val nextPage = if (pagerState.currentPage == HeaderCarouselTokens.PAGE_CURRENT) {
            HeaderCarouselTokens.PAGE_ACTIVITY
        } else {
            HeaderCarouselTokens.PAGE_CURRENT
        }
        if (reducedMotion) {
            pagerState.scrollToPage(nextPage)
        } else {
            pagerState.animateScrollToPage(
                nextPage,
                animationSpec = tween(
                    durationMillis = DuospectMotion.STEP_DURATION_MS,
                    easing = DuospectMotion.StandardEasing
                )
            )
        }
    }

    val switchPage: (Int) -> Unit = { target ->
        manualSwitchSeq++
        scope.launch {
            if (reducedMotion) {
                pagerState.scrollToPage(target)
            } else {
                pagerState.animateScrollToPage(
                    target,
                    animationSpec = tween(
                        durationMillis = DuospectMotion.STEP_DURATION_MS,
                        easing = DuospectMotion.StandardEasing
                    )
                )
            }
        }
    }

    val triggerTrackedAction = { expectedPage: Int, action: () -> Unit ->
        val touchedPage = lockedDownPage ?: expectedPage
        lockedDownPage = null
        if (touchedPage == expectedPage) {
            action()
        } else if (touchedPage == HeaderCarouselTokens.PAGE_ACTIVITY) {
            val snap = latestTrackerSnapshot
            if (!snap.isTracking) {
                latestOnTapStartTracking()
            } else {
                latestOnTapRunningTracker()
            }
        } else {
            when (val status = latestProspectStatus) {
                is CurrentProspectStatus.Active ->
                    latestOnTapProspectEntry(status.summary.entryId, status.summary.startMs)
                else -> latestOnTapProspectToday()
            }
        }
    }

    val pillBrush = remember {
        Brush.verticalGradient(
            colors = listOf(
                Color(0xFF23252D).copy(alpha = 0.94f),
                Color(0xFF121318).copy(alpha = 0.94f)
            )
        )
    }

    val todayChipText = remember(todayDate) {
        todayDate.format(ISLAND_COMPACT_DATE_FORMATTER)
    }

    Surface(
        shape = CircleShape,
        color = Color.Transparent,
        shadowElevation = 6.dp,
        modifier = Modifier
            .offset { IntOffset(0, dragUpOffsetPx.roundToInt()) }
            .width(pillWidth)
            .height(48.dp)
            .clip(CircleShape)
            .onFocusChanged { isInputFocused = it.hasFocus }
            .pointerInput(Unit) {
                val touchSlop = viewConfiguration.touchSlop
                val snoozeThresholdPx = 24.dp.toPx()
                val maxDragUpPx = 44.dp.toPx()
                awaitPointerEventScope {
                    var activePointerId: PointerId? = null
                    var downX = 0f
                    var downY = 0f
                    var axis = CollapsedGestureAxis.UNDECIDED

                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val tracked = if (activePointerId != null) {
                            event.changes.firstOrNull { it.id == activePointerId }
                        } else {
                            event.changes.firstOrNull { it.pressed }
                        }

                        if (tracked == null) {
                            isPointerInteracting = false
                            activePointerId = null
                            dragUpOffsetPx = 0f
                            axis = CollapsedGestureAxis.UNDECIDED
                            continue
                        }

                        if (activePointerId == null && tracked.pressed) {
                            activePointerId = tracked.id
                            downX = tracked.position.x
                            downY = tracked.position.y
                            axis = CollapsedGestureAxis.UNDECIDED
                            lockedDownPage = pagerState.currentPage
                            isPointerInteracting = true
                            dragUpOffsetPx = 0f
                        } else if (tracked.pressed) {
                            val dx = tracked.position.x - downX
                            val dy = tracked.position.y - downY
                            if (axis == CollapsedGestureAxis.UNDECIDED) {
                                when {
                                    dy < -touchSlop && abs(dy) > abs(dx) * 1.15f -> {
                                        axis = CollapsedGestureAxis.UPWARD
                                    }
                                    abs(dx) > touchSlop && abs(dx) >= abs(dy) -> {
                                        axis = CollapsedGestureAxis.HORIZONTAL
                                    }
                                }
                            }
                            if (axis == CollapsedGestureAxis.UPWARD) {
                                tracked.consume()
                                dragUpOffsetPx = dy.coerceIn(-maxDragUpPx, 0f)
                            }
                        } else {
                            // Pointer up / canceled
                            val shouldSnooze = axis == CollapsedGestureAxis.UPWARD &&
                                dragUpOffsetPx <= -snoozeThresholdPx
                            if (axis == CollapsedGestureAxis.UPWARD) {
                                tracked.consume()
                                lockedDownPage = null
                            } else if (axis == CollapsedGestureAxis.HORIZONTAL) {
                                manualSwitchSeq++
                                lockedDownPage = null
                            }
                            activePointerId = null
                            axis = CollapsedGestureAxis.UNDECIDED
                            dragUpOffsetPx = 0f
                            isPointerInteracting = false
                            if (shouldSnooze) {
                                latestOnSnooze()
                            }
                        }
                    }
                }
            }
            .testTag("duospect_island_pill")
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(pillBrush)
                .border(BorderStroke(1.dp, DuospectColors.BorderStrong.copy(alpha = 0.85f)), CircleShape)
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                beyondViewportPageCount = 1
            ) { page ->
                if (page == HeaderCarouselTokens.PAGE_CURRENT) {
                    val switchToActivityLabel = stringResource(R.string.activity_label)
                    val prospectTitle = when (prospectStatus) {
                        is CurrentProspectStatus.Active -> prospectStatus.summary.title
                        CurrentProspectStatus.Empty -> stringResource(R.string.no_active_prospect)
                        is CurrentProspectStatus.Unavailable -> when (prospectStatus.reason) {
                            ProspectUnavailableReason.SIGNED_OUT -> stringResource(R.string.island_prospect_signed_out)
                            ProspectUnavailableReason.LOADING -> stringResource(R.string.island_prospect_syncing)
                            ProspectUnavailableReason.LOAD_ERROR -> stringResource(R.string.island_prospect_unavailable)
                        }
                    }
                    val dueChipLabel = when (prospectStatus) {
                        is CurrentProspectStatus.Active -> prospectStatus.summary.dueLabel
                        else -> todayChipText
                    }
                    val titleColor = when (prospectStatus) {
                        is CurrentProspectStatus.Active -> DuospectColors.TextPrimary
                        CurrentProspectStatus.Empty -> DuospectColors.TextSecondary
                        is CurrentProspectStatus.Unavailable -> DuospectColors.WarningText
                    }
                    val titleA11yDescription = when (prospectStatus) {
                        is CurrentProspectStatus.Active ->
                            "Current Prospect: ${prospectStatus.summary.title}. Tap to open on timeline"
                        CurrentProspectStatus.Empty ->
                            "${stringResource(R.string.no_active_prospect)}. Tap to open today's timeline"
                        is CurrentProspectStatus.Unavailable ->
                            "$prospectTitle. Tap to open today's timeline"
                    }
                    val dateChipA11yDescription = "Date picker: $dueChipLabel. Tap to choose a timeline date"

                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 8.dp, end = 6.dp)
                            .testTag("island_page_current"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) {
                                    triggerTrackedAction(HeaderCarouselTokens.PAGE_CURRENT) {
                                        when (val status = latestProspectStatus) {
                                            is CurrentProspectStatus.Active ->
                                                latestOnTapProspectEntry(status.summary.entryId, status.summary.startMs)
                                            else -> latestOnTapProspectToday()
                                        }
                                    }
                                }
                                .semantics(mergeDescendants = true) {
                                    contentDescription = titleA11yDescription
                                    customActions = listOf(
                                        CustomAccessibilityAction("Switch to $switchToActivityLabel") {
                                            switchPage(HeaderCarouselTokens.PAGE_ACTIVITY)
                                            true
                                        },
                                        CustomAccessibilityAction(dateChipA11yDescription) {
                                            latestOnTapDueTimeOrDate()
                                            true
                                        }
                                    )
                                }
                                .padding(horizontal = 6.dp)
                                .testTag("island_prospect_title_target"),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Text(
                                text = prospectTitle,
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                color = titleColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) {
                                    triggerTrackedAction(HeaderCarouselTokens.PAGE_CURRENT) {
                                        latestOnTapDueTimeOrDate()
                                    }
                                }
                                .semantics(mergeDescendants = true) {
                                    contentDescription = dateChipA11yDescription
                                }
                                .testTag("island_due_time_target"),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = DuospectColors.SurfaceElevated.copy(alpha = 0.85f),
                                border = BorderStroke(1.dp, DuospectColors.BorderMuted.copy(alpha = 0.7f)),
                                modifier = Modifier.widthIn(max = 122.dp)
                            ) {
                                Text(
                                    text = dueChipLabel,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.Medium,
                                        fontFeatureSettings = "tnum"
                                    ),
                                    color = if (prospectStatus is CurrentProspectStatus.Active) {
                                        DuospectColors.TextPrimary
                                    } else {
                                        DuospectColors.TextSecondary
                                    },
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                } else {
                    val switchToCurrentLabel = stringResource(R.string.current_label)
                    val activityText = when {
                        !trackerSnapshot.isTracking -> stringResource(R.string.start_tracking)
                        trackerSnapshot.isPaused || trackerSnapshot.currentApp == null ->
                            stringResource(R.string.tracking_paused)
                        else -> "${trackerSnapshot.currentApp.appName} · ${
                            TrackerDurationFormatter.formatDuration(trackerSnapshot.currentAppTotalDurationMs)
                        }"
                    }
                    val targetTag = if (!trackerSnapshot.isTracking) {
                        "island_activity_start_target"
                    } else {
                        "island_activity_running_target"
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) {
                                triggerTrackedAction(HeaderCarouselTokens.PAGE_ACTIVITY) {
                                    if (!latestTrackerSnapshot.isTracking) {
                                        latestOnTapStartTracking()
                                    } else {
                                        latestOnTapRunningTracker()
                                    }
                                }
                            }
                            .semantics(mergeDescendants = true) {
                                contentDescription = "Activity: $activityText"
                                customActions = listOf(
                                    CustomAccessibilityAction("Switch to $switchToCurrentLabel") {
                                        switchPage(HeaderCarouselTokens.PAGE_CURRENT)
                                        true
                                    }
                                )
                            }
                            .padding(horizontal = 14.dp)
                            .testTag("island_page_activity"),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            modifier = Modifier.testTag(targetTag),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            when {
                                !trackerSnapshot.isTracking -> {
                                    Icon(
                                        imageVector = Icons.Outlined.PlayArrow,
                                        contentDescription = null,
                                        tint = DuospectColors.TextPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.start_tracking),
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                        color = DuospectColors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                trackerSnapshot.isPaused || trackerSnapshot.currentApp == null -> {
                                    Text(
                                        text = stringResource(R.string.tracking_paused),
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                        color = DuospectColors.WarningText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                else -> {
                                    Text(
                                        text = trackerSnapshot.currentApp.appName,
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                        color = DuospectColors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    Text(
                                        text = "· ${TrackerDurationFormatter.formatDuration(trackerSnapshot.currentAppTotalDurationMs)}",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = JetBrainsMonoFamily,
                                            fontFeatureSettings = "tnum"
                                        ),
                                        color = DuospectColors.TextSecondary,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IslandTopDateDrawer(
    selectedDate: LocalDate,
    todayDate: LocalDate,
    prospectStatus: CurrentProspectStatus,
    topSafePadding: Dp,
    maxWidth: Dp,
    maxHeight: Dp,
    reducedMotion: Boolean,
    onSelectDate: (LocalDate) -> Unit,
    onDismiss: () -> Unit
) {
    var displayedMonth by remember(selectedDate) { mutableStateOf(YearMonth.from(selectedDate)) }
    val firstDayOfWeek = remember { WeekFields.of(Locale.getDefault()).firstDayOfWeek }
    val weekdayHeaders = remember(firstDayOfWeek) {
        (0 until 7).map { offset ->
            val dow = DayOfWeek.of(((firstDayOfWeek.value - 1 + offset) % 7) + 1)
            dow.getDisplayName(TextStyle.NARROW, Locale.getDefault())
        }
    }
    val calendarDays = remember(displayedMonth, firstDayOfWeek) {
        buildMonthGridDays(displayedMonth, firstDayOfWeek)
    }

    val selectedLabel = remember(selectedDate, todayDate.year) {
        val base = selectedDate.format(ISLAND_DATE_FORMATTER)
        if (selectedDate.year != todayDate.year) "$base, ${selectedDate.year}" else base
    }
    val todayLabel = remember(todayDate) { todayDate.format(ISLAND_DATE_FORMATTER) }
    val scrollState = rememberScrollState()
    var dragUpOffsetPx by remember { mutableFloatStateOf(0f) }
    val latestOnDismiss by rememberUpdatedState(onDismiss)

    val drawerShape = remember {
        RoundedCornerShape(
            topStart = 0.dp,
            topEnd = 0.dp,
            bottomStart = 24.dp,
            bottomEnd = 24.dp
        )
    }

    Box(
        modifier = Modifier
            .offset { IntOffset(0, dragUpOffsetPx.roundToInt()) }
            .width(maxWidth)
            .heightIn(max = maxHeight)
            .shadow(elevation = 14.dp, shape = drawerShape, clip = false)
            .background(color = DuospectColors.Surface, shape = drawerShape)
            .border(BorderStroke(1.dp, DuospectColors.BorderStrong), drawerShape)
            .semantics(mergeDescendants = false) { isTraversalGroup = true }
            .pointerInput(scrollState, reducedMotion) {
                val touchSlop = viewConfiguration.touchSlop
                val dismissThresholdPx = 28.dp.toPx()
                val maxDragPx = 120.dp.toPx()
                awaitPointerEventScope {
                    var activePointerId: PointerId? = null
                    var downX = 0f
                    var downY = 0f
                    var capturingDismiss = false

                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val tracked = if (activePointerId != null) {
                            event.changes.firstOrNull { it.id == activePointerId }
                        } else {
                            event.changes.firstOrNull { it.pressed }
                        }

                        if (tracked == null) {
                            activePointerId = null
                            capturingDismiss = false
                            dragUpOffsetPx = 0f
                            continue
                        }

                        if (activePointerId == null && tracked.pressed) {
                            activePointerId = tracked.id
                            downX = tracked.position.x
                            downY = tracked.position.y
                            capturingDismiss = false
                            dragUpOffsetPx = 0f
                        } else if (tracked.pressed) {
                            val dx = tracked.position.x - downX
                            val dy = tracked.position.y - downY
                            if (!capturingDismiss &&
                                dy < -touchSlop &&
                                abs(dy) > abs(dx) * 1.15f &&
                                !scrollState.canScrollForward
                            ) {
                                capturingDismiss = true
                            }
                            if (capturingDismiss) {
                                tracked.consume()
                                dragUpOffsetPx = if (reducedMotion) 0f else dy.coerceIn(-maxDragPx, 0f)
                            }
                        } else {
                            val dy = tracked.position.y - downY
                            val shouldDismiss = capturingDismiss &&
                                (dragUpOffsetPx <= -dismissThresholdPx || dy <= -dismissThresholdPx)
                            if (capturingDismiss) {
                                tracked.consume()
                            }
                            activePointerId = null
                            capturingDismiss = false
                            dragUpOffsetPx = 0f
                            if (shouldDismiss) {
                                latestOnDismiss()
                            }
                        }
                    }
                }
            }
            .testTag("island_calendar_dropdown")
    ) {
        Column(
            modifier = Modifier
                .padding(
                    top = topSafePadding + 6.dp,
                    start = 16.dp,
                    end = 16.dp,
                    bottom = 10.dp
                ),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(scrollState),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = selectedLabel,
                            style = MaterialTheme.typography.titleMedium,
                            color = DuospectColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("island_calendar_selected_date")
                        )
                        if (selectedDate != todayDate) {
                            Surface(
                                shape = CircleShape,
                                color = DuospectColors.SurfaceHover,
                                border = BorderStroke(1.dp, DuospectColors.BorderMuted)
                            ) {
                                Text(
                                    text = stringResource(R.string.browsing_date_badge),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = DuospectColors.TextSecondary,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = "${stringResource(R.string.today)}: $todayLabel",
                        style = MaterialTheme.typography.bodySmall,
                        color = DuospectColors.TextSecondary,
                        modifier = Modifier.testTag("island_calendar_today_label")
                    )
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = DuospectColors.SurfaceElevated,
                    border = BorderStroke(
                        1.dp,
                        if (prospectStatus is CurrentProspectStatus.Unavailable) {
                            DuospectColors.WarningBorder
                        } else {
                            DuospectColors.Hairline
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics(mergeDescendants = true) {}
                        .testTag("island_calendar_current_prospect")
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "${stringResource(R.string.current_label)} (${stringResource(R.string.now_badge)})",
                            style = MaterialTheme.typography.labelMedium,
                            color = DuospectColors.TextMuted
                        )
                        val prospectLine = when (prospectStatus) {
                            is CurrentProspectStatus.Active -> prospectStatus.summary.formattedLine
                            CurrentProspectStatus.Empty -> stringResource(R.string.no_active_prospect)
                            is CurrentProspectStatus.Unavailable -> when (prospectStatus.reason) {
                                ProspectUnavailableReason.SIGNED_OUT -> "Unavailable · Sign in to Duospect to sync."
                                ProspectUnavailableReason.LOADING -> "Unavailable · Syncing schedule…"
                                ProspectUnavailableReason.LOAD_ERROR -> "Unavailable · Open Duospect to refresh schedule."
                            }
                        }
                        Text(
                            text = prospectLine,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            color = if (prospectStatus is CurrentProspectStatus.Unavailable) {
                                DuospectColors.WarningText
                            } else {
                                DuospectColors.TextPrimary
                            }
                        )
                    }
                }

                CalendarMonthGrid(
                    displayedMonth = displayedMonth,
                    selectedDate = selectedDate,
                    todayDate = todayDate,
                    weekdayHeaders = weekdayHeaders,
                    calendarDays = calendarDays,
                    onPrevMonth = { displayedMonth = displayedMonth.minusMonths(1) },
                    onNextMonth = { displayedMonth = displayedMonth.plusMonths(1) },
                    onSelectDate = { chosen ->
                        displayedMonth = YearMonth.from(chosen)
                        onSelectDate(chosen)
                    },
                    dayTagPrefix = "island_calendar_day_"
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(36.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(DuospectColors.BorderStrong)
                        .testTag("island_calendar_drag_handle")
                )
            }
        }
    }
}

@Composable
private fun IslandTopTrackerDrawer(
    snapshot: TrackerLiveSnapshot,
    saveState: RetrospectSaveUiState,
    topSafePadding: Dp,
    maxWidth: Dp,
    maxHeight: Dp,
    reducedMotion: Boolean,
    onStartTracking: () -> Unit,
    onFinishSession: () -> Unit,
    onSelectPendingRun: (String) -> Unit,
    onSelectSaveSpace: (String) -> Unit,
    onSelectSaveAction: (String) -> Unit,
    onSaveAsRetrospect: (String) -> Unit,
    onRetryLoadSaveDestinations: () -> Unit,
    onRetryLoadSaveActions: (String) -> Unit,
    onOpenDuospectApp: (() -> Unit)?,
    onOpenUsageAccessSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    val scrollState = rememberScrollState()
    var dragUpOffsetPx by remember { mutableFloatStateOf(0f) }
    val latestOnDismiss by rememberUpdatedState(onDismiss)

    val drawerShape = remember {
        RoundedCornerShape(
            topStart = 0.dp,
            topEnd = 0.dp,
            bottomStart = 24.dp,
            bottomEnd = 24.dp
        )
    }

    Box(
        modifier = Modifier
            .offset { IntOffset(0, dragUpOffsetPx.roundToInt()) }
            .width(maxWidth)
            .heightIn(max = maxHeight)
            .shadow(elevation = 14.dp, shape = drawerShape, clip = false)
            .background(color = DuospectColors.Surface, shape = drawerShape)
            .border(BorderStroke(1.dp, DuospectColors.BorderStrong), drawerShape)
            .semantics(mergeDescendants = false) { isTraversalGroup = true }
            .pointerInput(scrollState, reducedMotion) {
                val touchSlop = viewConfiguration.touchSlop
                val dismissThresholdPx = 28.dp.toPx()
                val maxDragPx = 120.dp.toPx()
                awaitPointerEventScope {
                    var activePointerId: PointerId? = null
                    var downX = 0f
                    var downY = 0f
                    var capturingDismiss = false

                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val tracked = if (activePointerId != null) {
                            event.changes.firstOrNull { it.id == activePointerId }
                        } else {
                            event.changes.firstOrNull { it.pressed }
                        }

                        if (tracked == null) {
                            activePointerId = null
                            capturingDismiss = false
                            dragUpOffsetPx = 0f
                            continue
                        }

                        if (activePointerId == null && tracked.pressed) {
                            activePointerId = tracked.id
                            downX = tracked.position.x
                            downY = tracked.position.y
                            capturingDismiss = false
                            dragUpOffsetPx = 0f
                        } else if (tracked.pressed) {
                            val dx = tracked.position.x - downX
                            val dy = tracked.position.y - downY
                            if (!capturingDismiss &&
                                dy < -touchSlop &&
                                abs(dy) > abs(dx) * 1.15f &&
                                !scrollState.canScrollForward
                            ) {
                                capturingDismiss = true
                            }
                            if (capturingDismiss) {
                                tracked.consume()
                                dragUpOffsetPx = if (reducedMotion) 0f else dy.coerceIn(-maxDragPx, 0f)
                            }
                        } else {
                            val dy = tracked.position.y - downY
                            val shouldDismiss = capturingDismiss &&
                                (dragUpOffsetPx <= -dismissThresholdPx || dy <= -dismissThresholdPx)
                            if (capturingDismiss) {
                                tracked.consume()
                            }
                            activePointerId = null
                            capturingDismiss = false
                            dragUpOffsetPx = 0f
                            if (shouldDismiss) {
                                latestOnDismiss()
                            }
                        }
                    }
                }
            }
            .testTag("island_tracker_dropdown")
    ) {
        Column(
            modifier = Modifier
                .padding(
                    top = topSafePadding + 6.dp,
                    start = 16.dp,
                    end = 16.dp,
                    bottom = 10.dp
                ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(scrollState),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.activity_label),
                    style = MaterialTheme.typography.titleLarge,
                    color = DuospectColors.TextPrimary
                )

                if (!snapshot.storageWarning.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = DuospectColors.WarningSurface,
                        border = BorderStroke(1.dp, DuospectColors.WarningBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("tracker_storage_warning")
                    ) {
                        Text(
                            text = snapshot.storageWarning,
                            style = MaterialTheme.typography.bodySmall,
                            color = DuospectColors.WarningText,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                val hasReviewToShow = snapshot.lastCompletedRunReview != null ||
                    snapshot.pendingReviews.isNotEmpty() ||
                    saveState.lastSavedConfirmation != null
                when {
                    snapshot.isTracking -> {
                        IslandActiveTrackingBody(
                            snapshot = snapshot,
                            onFinishSession = {
                                if (snapshot.isTracking) {
                                    onFinishSession()
                                }
                            },
                            onOpenUsageAccessSettings = onOpenUsageAccessSettings
                        )
                    }

                    hasReviewToShow -> {
                        TrackerReviewAndSaveSection(
                            snapshot = snapshot,
                            saveState = saveState,
                            compact = true,
                            onSelectPendingRun = onSelectPendingRun,
                            onSelectSpace = onSelectSaveSpace,
                            onSelectAction = onSelectSaveAction,
                            onSaveAsRetrospect = onSaveAsRetrospect,
                            onRetryLoadDestinations = onRetryLoadSaveDestinations,
                            onRetryActionsForSpace = onRetryLoadSaveActions,
                            onStartTracking = onStartTracking,
                            onOpenUsageAccessSettings = onOpenUsageAccessSettings,
                            onOpenDuospectApp = onOpenDuospectApp
                        )
                    }

                    else -> {
                        IslandPreRunBody(
                            hasUsageAccess = snapshot.hasUsageAccess,
                            onStartTracking = onStartTracking,
                            onOpenUsageAccessSettings = onOpenUsageAccessSettings
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(36.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(DuospectColors.BorderStrong)
                        .testTag("island_tracker_drag_handle")
                )
            }
        }
    }
}

@Composable
private fun IslandPreRunBody(
    hasUsageAccess: Boolean,
    onStartTracking: () -> Unit,
    onOpenUsageAccessSettings: () -> Unit
) {
    Text(
        text = stringResource(R.string.island_tracker_short_explanation),
        style = MaterialTheme.typography.bodyMedium,
        color = DuospectColors.TextSecondary
    )

    if (!hasUsageAccess) {
        TrackerUsageAccessCard(
            compact = true,
            onOpenUsageAccessSettings = onOpenUsageAccessSettings
        )
    } else {
        Button(
            onClick = onStartTracking,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("tracker_start_button"),
            colors = ButtonDefaults.buttonColors(
                containerColor = DuospectColors.PrimaryFill,
                contentColor = DuospectColors.OnPrimaryFill
            )
        ) {
            Icon(
                imageVector = Icons.Outlined.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(text = stringResource(R.string.start_tracking))
        }
    }
}

@Composable
private fun IslandActiveTrackingBody(
    snapshot: TrackerLiveSnapshot,
    onFinishSession: () -> Unit,
    onOpenUsageAccessSettings: () -> Unit
) {
    val isPaused = snapshot.isPaused || snapshot.currentApp == null
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = DuospectColors.SurfaceElevated,
        border = BorderStroke(
            1.dp,
            if (isPaused) DuospectColors.WarningBorder else DuospectColors.BorderStrong
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("tracker_current_app_card")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = if (isPaused) {
                    stringResource(R.string.tracking_paused)
                } else {
                    stringResource(R.string.tracking_active)
                },
                style = MaterialTheme.typography.labelMedium,
                color = if (isPaused) DuospectColors.WarningText else DuospectColors.TextSecondary
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = snapshot.currentApp?.appName ?: stringResource(R.string.tracking_paused),
                    style = MaterialTheme.typography.titleMedium,
                    color = DuospectColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = if (snapshot.currentApp != null) {
                        TrackerDurationFormatter.formatDuration(snapshot.currentAppTotalDurationMs)
                    } else {
                        "—"
                    },
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontFeatureSettings = "tnum"
                    ),
                    color = DuospectColors.TextPrimary,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.testTag("tracker_live_duration")
                )
            }
        }
    }

    if (!snapshot.hasUsageAccess) {
        TrackerUsageAccessCard(
            compact = true,
            onOpenUsageAccessSettings = onOpenUsageAccessSettings
        )
    }

    if (snapshot.currentRunTotals.isNotEmpty()) {
        TrackerAppTotalsList(
            totals = snapshot.currentRunTotals,
            compact = true
        )
    }

    Button(
        onClick = onFinishSession,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("tracker_finish_button"),
        colors = ButtonDefaults.buttonColors(
            containerColor = DuospectColors.PrimaryFill,
            contentColor = DuospectColors.OnPrimaryFill
        )
    ) {
        Icon(
            imageVector = Icons.Outlined.Stop,
            contentDescription = null,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(text = stringResource(R.string.finish_session))
    }
}
