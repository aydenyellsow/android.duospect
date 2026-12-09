package com.example.ui.components

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.ActiveProspectSummary
import com.example.domain.tracker.TrackerDurationFormatter
import com.example.domain.tracker.TrackerLiveSnapshot
import com.example.ui.theme.DuospectColors
import com.example.ui.theme.DuospectMotion
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.rememberReducedMotionEnabled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

object HeaderCarouselTokens {
    const val PAGE_CURRENT = 0
    const val PAGE_ACTIVITY = 1
    const val ROTATION_INTERVAL_MS = 6_000L
}

private val MONTH_YEAR_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())

@Composable
fun rememberTouchExplorationEnabled(): Boolean {
    val context = LocalContext.current
    val am = remember(context) {
        context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
    }
    var enabled by remember(am) {
        mutableStateOf(am != null && am.isEnabled && am.isTouchExplorationEnabled)
    }
    DisposableEffect(am) {
        if (am == null) return@DisposableEffect onDispose {}
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { isTouchExploration ->
            enabled = am.isEnabled && isTouchExploration
        }
        am.addTouchExplorationStateChangeListener(listener)
        onDispose {
            am.removeTouchExplorationStateChangeListener(listener)
        }
    }
    return enabled
}

@Composable
fun AnchoredDateHeaderAndCalendar(
    activeDate: LocalDate,
    todayDate: LocalDate,
    dateLabel: String,
    activeProspect: ActiveProspectSummary?,
    trackerSnapshot: TrackerLiveSnapshot,
    isCalendarExpanded: Boolean,
    isTrackerSheetOpen: Boolean,
    carouselPageRequest: Pair<Int, Long>?,
    maxAvailableHeight: Dp,
    maxAvailableWidth: Dp,
    backdropState: TimelineBackdropState?,
    useBackdropBlur: Boolean,
    onToggleCalendar: () -> Unit,
    onDismissCalendar: () -> Unit,
    onSelectDate: (LocalDate) -> Unit,
    onCurrentProspectClick: (ActiveProspectSummary?) -> Unit,
    onOpenTrackerSheet: () -> Unit,
    modifier: Modifier = Modifier,
    isCarouselAccessibilityFocusedOverride: Boolean = false
) {
    val reducedMotion = rememberReducedMotionEnabled()
    val touchExploration = rememberTouchExplorationEnabled()
    val isBrowsingOtherDay = activeDate != todayDate
    val expandDurationMs = DuospectMotion.effectiveDurationMs(220, reducedMotion)

    if (isCalendarExpanded) {
        BackHandler(enabled = true) {
            onDismissCalendar()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        // Outside-tap scrim behind the anchored header/calendar to retract without touching timeline
        if (isCalendarExpanded) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismissCalendar
                    )
                    .testTag("calendar_dismiss_scrim")
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = DuospectHeaderTokens.FadeOverlap + 6.dp, end = 12.dp, start = 62.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // 1. Anchored Date Pill (stable position whether calendar is collapsed or expanded)
            val dateDescription = if (isBrowsingOtherDay) {
                "Browsing $dateLabel. Tap to ${if (isCalendarExpanded) "close" else "open"} calendar"
            } else {
                "Select date, currently $dateLabel"
            }
            FrostedPillSurface(
                onClick = onToggleCalendar,
                backdropState = backdropState,
                useBackdropBlur = useBackdropBlur,
                shape = CircleShape,
                borderColor = if (isCalendarExpanded || isBrowsingOtherDay) {
                    DuospectColors.BorderStrong.copy(alpha = 0.95f)
                } else {
                    DuospectColors.BorderMuted.copy(alpha = 0.85f)
                },
                shadowElevation = 3.dp,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = dateDescription
                    }
                    .testTag("selected_date_label")
            ) {
                Row(
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CalendarToday,
                        contentDescription = null,
                        tint = if (isBrowsingOtherDay) DuospectColors.TextPrimary else DuospectColors.TextSecondary,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = dateLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = DuospectColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (isBrowsingOtherDay) {
                        Surface(
                            shape = CircleShape,
                            color = DuospectColors.SurfaceHover,
                            border = BorderStroke(1.dp, DuospectColors.BorderMuted)
                        ) {
                            Text(
                                text = stringResource(R.string.browsing_date_badge),
                                style = MaterialTheme.typography.labelMedium,
                                color = DuospectColors.TextSecondary,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .padding(horizontal = 6.dp, vertical = 1.dp)
                                    .testTag("browsing_date_badge")
                            )
                        }
                    }
                    Icon(
                        imageVector = if (isCalendarExpanded) {
                            Icons.Outlined.KeyboardArrowUp
                        } else {
                            Icons.Outlined.KeyboardArrowDown
                        },
                        contentDescription = null,
                        tint = DuospectColors.TextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            // 2. Collapsed compact two-page carousel line (Current <-> Activity)
            if (!isCalendarExpanded) {
                HeaderStatusCarousel(
                    activeProspect = activeProspect,
                    trackerSnapshot = trackerSnapshot,
                    showNowBadge = isBrowsingOtherDay,
                    pauseAutoRotation = isCalendarExpanded || isTrackerSheetOpen || touchExploration || isCarouselAccessibilityFocusedOverride,
                    reducedMotion = reducedMotion,
                    carouselPageRequest = carouselPageRequest,
                    maxWidth = (maxAvailableWidth - 74.dp).coerceIn(190.dp, 288.dp),
                    backdropState = backdropState,
                    useBackdropBlur = useBackdropBlur,
                    onCurrentProspectClick = onCurrentProspectClick,
                    onOpenTrackerSheet = onOpenTrackerSheet
                )
            }

            // 3. Inline expanding dynamic calendar anchored downward from the date pill
            AnimatedVisibility(
                visible = isCalendarExpanded,
                enter = fadeIn(tween(expandDurationMs, easing = DuospectMotion.StandardEasing)) +
                    expandVertically(
                        animationSpec = tween(expandDurationMs, easing = DuospectMotion.StandardEasing),
                        expandFrom = Alignment.Top
                    ),
                exit = fadeOut(tween(expandDurationMs, easing = DuospectMotion.StandardEasing)) +
                    shrinkVertically(
                        animationSpec = tween(expandDurationMs, easing = DuospectMotion.StandardEasing),
                        shrinkTowards = Alignment.Top
                    )
            ) {
                InlineCalendarDropdown(
                    selectedDate = activeDate,
                    todayDate = todayDate,
                    maxCalendarHeight = (maxAvailableHeight - 136.dp).coerceAtLeast(220.dp),
                    onSelectDate = onSelectDate
                )
            }
        }
    }
}

@Composable
private fun HeaderStatusCarousel(
    activeProspect: ActiveProspectSummary?,
    trackerSnapshot: TrackerLiveSnapshot,
    showNowBadge: Boolean,
    pauseAutoRotation: Boolean,
    reducedMotion: Boolean,
    carouselPageRequest: Pair<Int, Long>?,
    maxWidth: Dp,
    backdropState: TimelineBackdropState?,
    useBackdropBlur: Boolean,
    onCurrentProspectClick: (ActiveProspectSummary?) -> Unit,
    onOpenTrackerSheet: () -> Unit
) {
    val pagerState = rememberPagerState(
        initialPage = HeaderCarouselTokens.PAGE_CURRENT,
        pageCount = { 2 }
    )
    val scope = rememberCoroutineScope()
    var isPointerInteracting by remember { mutableStateOf(false) }
    var isInputFocused by remember { mutableStateOf(false) }
    var manualSwitchSeq by remember { mutableIntStateOf(0) }
    var pressedPageSnapshot by remember { mutableStateOf<Int?>(null) }

    // Honor explicit external page switches (e.g. immediately show Activity when tracking starts)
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

    val shouldPauseTimer = pauseAutoRotation ||
        isPointerInteracting ||
        isInputFocused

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

    FrostedPillSurface(
        onClick = {
            val targetPage = pressedPageSnapshot ?: pagerState.currentPage
            pressedPageSnapshot = null
            if (targetPage == HeaderCarouselTokens.PAGE_ACTIVITY) {
                onOpenTrackerSheet()
            } else if (activeProspect != null || showNowBadge) {
                onCurrentProspectClick(activeProspect)
            }
        },
        backdropState = backdropState,
        useBackdropBlur = useBackdropBlur,
        shape = RoundedCornerShape(24.dp),
        borderColor = DuospectColors.BorderMuted.copy(alpha = 0.85f),
        shadowElevation = 3.dp,
        modifier = Modifier
            .widthIn(min = 180.dp, max = maxWidth)
            .heightIn(min = 48.dp)
            .onFocusChanged { isInputFocused = it.hasFocus }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    var wasDown = false
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val anyDown = event.changes.any { it.pressed }
                        if (anyDown && !wasDown) {
                            pressedPageSnapshot = pagerState.currentPage
                        }
                        wasDown = anyDown
                        isPointerInteracting = anyDown
                    }
                }
            }
            .testTag("header_status_carousel")
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp),
                beyondViewportPageCount = 1
            ) { page ->
                if (page == HeaderCarouselTokens.PAGE_CURRENT) {
                    val currentText = activeProspect?.formattedLine
                        ?: stringResource(R.string.no_active_prospect)
                    val switchToActivityLabel = stringResource(R.string.activity_label)
                    val isCurrentClickable = activeProspect != null || showNowBadge
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .then(
                                if (isCurrentClickable) {
                                    Modifier.clickable(
                                        role = Role.Button,
                                        onClick = { onCurrentProspectClick(activeProspect) }
                                    )
                                } else {
                                    Modifier
                                }
                            )
                            .semantics(mergeDescendants = true) {
                                contentDescription = "Current: $currentText"
                                customActions = listOf(
                                    CustomAccessibilityAction("Switch to $switchToActivityLabel") {
                                        switchPage(HeaderCarouselTokens.PAGE_ACTIVITY)
                                        true
                                    }
                                )
                            }
                            .padding(vertical = 8.dp, horizontal = 2.dp)
                            .testTag("carousel_page_current"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StatusChipPrefix(
                            label = if (showNowBadge) stringResource(R.string.now_badge) else stringResource(R.string.current_label),
                            dotColor = if (activeProspect != null) DuospectColors.PrimaryFill else DuospectColors.TextMuted
                        )
                        Text(
                            text = currentText,
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = if (activeProspect != null) DuospectColors.TextPrimary else DuospectColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
                } else {
                    val activityText = when {
                        !trackerSnapshot.isTracking -> stringResource(R.string.start_tracking)
                        trackerSnapshot.isPaused || trackerSnapshot.currentApp == null -> stringResource(R.string.tracking_paused)
                        else -> "${trackerSnapshot.currentApp.appName} · ${
                            TrackerDurationFormatter.formatDuration(trackerSnapshot.currentAppTotalDurationMs)
                        }"
                    }
                    val dotColor = when {
                        !trackerSnapshot.isTracking -> DuospectColors.TextMuted
                        trackerSnapshot.isPaused || trackerSnapshot.currentApp == null -> DuospectColors.WarningText
                        else -> Color(0xFF34D399)
                    }
                    val switchToCurrentLabel = stringResource(R.string.current_label)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(
                                role = Role.Button,
                                onClick = onOpenTrackerSheet
                            )
                            .semantics(mergeDescendants = true) {
                                contentDescription = "Activity: $activityText"
                                customActions = listOf(
                                    CustomAccessibilityAction("Switch to $switchToCurrentLabel") {
                                        switchPage(HeaderCarouselTokens.PAGE_CURRENT)
                                        true
                                    }
                                )
                            }
                            .padding(vertical = 8.dp, horizontal = 2.dp)
                            .testTag("carousel_page_activity"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StatusChipPrefix(
                            label = if (showNowBadge) stringResource(R.string.now_badge) else stringResource(R.string.activity_label),
                            dotColor = dotColor
                        )
                        if (trackerSnapshot.isTracking && !trackerSnapshot.isPaused && trackerSnapshot.currentApp != null) {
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
                        } else {
                            Text(
                                text = activityText,
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                color = if (trackerSnapshot.isPaused) DuospectColors.WarningText else DuospectColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                        }
                    }
                }
            }

            // Dedicated 48dp manual page switch control with 2 indicator dots
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(
                        role = Role.Button,
                        onClick = {
                            val next = if (pagerState.currentPage == HeaderCarouselTokens.PAGE_CURRENT) {
                                HeaderCarouselTokens.PAGE_ACTIVITY
                            } else {
                                HeaderCarouselTokens.PAGE_CURRENT
                            }
                            switchPage(next)
                        }
                    )
                    .semantics {
                        contentDescription = if (pagerState.currentPage == HeaderCarouselTokens.PAGE_CURRENT) {
                            "Switch to Activity"
                        } else {
                            "Switch to Current"
                        }
                    }
                    .testTag("carousel_switch_button"),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    repeat(2) { index ->
                        val active = pagerState.currentPage == index
                        Box(
                            modifier = Modifier
                                .size(if (active) 6.dp else 5.dp)
                                .clip(CircleShape)
                                .background(
                                    if (active) DuospectColors.TextPrimary else DuospectColors.TextMuted.copy(alpha = 0.55f)
                                )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusChipPrefix(
    label: String,
    dotColor: Color
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = DuospectColors.TextMuted,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun InlineCalendarDropdown(
    selectedDate: LocalDate,
    todayDate: LocalDate,
    maxCalendarHeight: Dp,
    onSelectDate: (LocalDate) -> Unit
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

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = DuospectColors.Surface,
        border = BorderStroke(1.dp, DuospectColors.BorderStrong),
        shadowElevation = 10.dp,
        modifier = Modifier
            .widthIn(min = 280.dp, max = 356.dp)
            .heightIn(max = maxCalendarHeight)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
            .testTag("inline_calendar_panel")
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(
                    onClick = { displayedMonth = displayedMonth.minusMonths(1) },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("calendar_prev_month")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ChevronLeft,
                        contentDescription = stringResource(R.string.previous_month),
                        tint = DuospectColors.TextPrimary
                    )
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = displayedMonth.atDay(1).format(MONTH_YEAR_FORMATTER),
                        style = MaterialTheme.typography.titleSmall,
                        color = DuospectColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(
                    onClick = { displayedMonth = displayedMonth.plusMonths(1) },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("calendar_next_month")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ChevronRight,
                        contentDescription = stringResource(R.string.next_month),
                        tint = DuospectColors.TextPrimary
                    )
                }
            }

            if (selectedDate != todayDate || displayedMonth != YearMonth.from(todayDate)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = { onSelectDate(todayDate) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 40.dp)
                            .testTag("calendar_today_button")
                    ) {
                        Text(
                            text = stringResource(R.string.today),
                            style = MaterialTheme.typography.labelLarge,
                            color = DuospectColors.TextPrimary
                        )
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth()) {
                for (header in weekdayHeaders) {
                    Text(
                        text = header,
                        style = MaterialTheme.typography.labelMedium,
                        color = DuospectColors.TextMuted,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            calendarDays.chunked(7).forEach { week ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    for (day in week) {
                        val isInMonth = YearMonth.from(day) == displayedMonth
                        val isSelected = day == selectedDate
                        val isToday = day == todayDate

                        val containerColor = when {
                            isSelected -> DuospectColors.PrimaryFill
                            else -> Color.Transparent
                        }
                        val textColor = when {
                            isSelected -> DuospectColors.OnPrimaryFill
                            isInMonth -> DuospectColors.TextPrimary
                            else -> DuospectColors.TextMuted.copy(alpha = 0.45f)
                        }
                        val borderMod = if (isToday && !isSelected) {
                            Modifier.border(1.dp, DuospectColors.BorderContrast, CircleShape)
                        } else {
                            Modifier
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                                .clip(CircleShape)
                                .background(containerColor)
                                .then(borderMod)
                                .clickable(role = Role.Button) {
                                    onSelectDate(day)
                                }
                                .semantics {
                                    contentDescription = day.toString()
                                }
                                .testTag("calendar_day_$day"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = day.dayOfMonth.toString(),
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = if (isSelected || isToday) FontWeight.SemiBold else FontWeight.Normal
                                ),
                                color = textColor,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun buildMonthGridDays(month: YearMonth, firstDayOfWeek: DayOfWeek): List<LocalDate> {
    val firstOfMonth = month.atDay(1)
    val diff = (firstOfMonth.dayOfWeek.value - firstDayOfWeek.value + 7) % 7
    val gridStart = firstOfMonth.minusDays(diff.toLong())
    val lastOfMonth = month.atEndOfMonth()
    val daysNeeded = diff + lastOfMonth.dayOfMonth
    val totalCells = if (daysNeeded <= 35) 35 else 42
    return List(totalCells) { offset -> gridStart.plusDays(offset.toLong()) }
}
