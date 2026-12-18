package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.data.model.Profile
import com.example.data.model.SpaceEntry
import com.example.domain.SpaceBlock
import com.example.domain.SpaceDisplayMode
import com.example.domain.TimelineRecord
import com.example.tracker.DuospectIslandState
import com.example.ui.TimelineUiState
import com.example.ui.TimelineViewportState
import com.example.ui.components.AnchoredDateHeaderAndCalendar
import com.example.ui.components.DailySummaryBar
import com.example.ui.components.DuospectHeaderTokens
import com.example.ui.components.DuospectIcons
import com.example.ui.components.FrostedCircleButton
import com.example.ui.components.FrostedGlassMode
import com.example.ui.components.FrostedPillSurface
import com.example.ui.components.SpaceSelectorSheet
import com.example.ui.components.TimelineCanvas
import com.example.ui.components.TimelineHeaderScrollState
import com.example.ui.components.rememberTimelineBackdropState
import com.example.ui.theme.DuospectColors
import com.example.ui.theme.DuospectMotion
import com.example.ui.theme.rememberReducedMotionEnabled
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.min

private val DATE_BUTTON_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.getDefault())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimelineScreen(
    state: TimelineUiState,
    viewportState: TimelineViewportState,
    profile: Profile?,
    nowMillisProvider: () -> Long = { System.currentTimeMillis() },
    onViewportMeasured: (Float) -> Unit,
    onViewportGestureUpdate: (topTimeMs: Long, dpPerSecond: Double, isGestureActive: Boolean) -> Unit,
    onActiveDateChanged: (LocalDate) -> Unit = {},
    onJumpToDate: (LocalDate) -> Unit = {},
    onJumpToNow: () -> Unit,
    onZoomByFactor: (Double) -> Unit,
    onScrollByViewportFraction: (Double) -> Unit,
    onRefresh: () -> Unit,
    onNewEntryClick: () -> Unit,
    onEmptyTimeClick: (Long) -> Unit = {},
    onEntryClick: (SpaceEntry) -> Unit,
    onSpaceBlockClick: (SpaceBlock) -> Unit = {},
    onAmbiguousCandidatesClick: (List<TimelineRecord>) -> Unit,
    onSetSpaceDisplayMode: (spaceId: String, mode: SpaceDisplayMode) -> Unit = { _, _ -> },
    onSignOut: () -> Unit,
    onDismissNotice: () -> Unit,
    onOpenActionManager: () -> Unit = {},
    onOpenSpaceManager: () -> Unit = {},
    onSearchClick: () -> Unit = {},
    islandState: DuospectIslandState = DuospectIslandState(),
    onSetIslandEnabled: (Boolean) -> Unit = {},
    onOpenOverlaySettings: () -> Unit = {},
    onOpenUsageAccessSettings: () -> Unit = {},
    onRecheckSpecialAccess: () -> Unit = {},
    headerScrollState: TimelineHeaderScrollState = remember {
        TimelineHeaderScrollState(viewportState.topTimeMs, viewportState.visibleDurationMs())
    },
    frostedGlassMode: FrostedGlassMode = FrostedGlassMode.AUTO
) {
    var showAccountSheet by remember { mutableStateOf(false) }
    var showSpaceSelectorSheet by remember { mutableStateOf(false) }
    var isCalendarExpanded by remember { mutableStateOf(false) }
    var showBackToNow by remember { mutableStateOf(false) }

    val (useBackdropBlur, backdropState) = rememberTimelineBackdropState(frostedGlassMode)
    val hasSpaces = !state.hasNoSpaces && state.spaces.isNotEmpty()
    val todayDate = remember(nowMillisProvider(), state.zoneId) {
        Instant.ofEpochMilli(nowMillisProvider()).atZone(state.zoneId).toLocalDate()
    }
    val currentYear = todayDate.year
    val dateLabel = remember(state.activeDate, currentYear) {
        val base = state.activeDate.format(DATE_BUTTON_FORMAT)
        if (state.activeDate.year != currentYear) "$base, ${state.activeDate.year}" else base
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = DuospectColors.Background
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val containerMaxHeight = maxHeight
            val headerHeight = DuospectHeaderTokens.resolveHeaderHeight(maxHeight)
            val fadeOverlap = DuospectHeaderTokens.FadeOverlap
            Column(modifier = Modifier.fillMaxSize()) {
                Spacer(modifier = Modifier.windowInsetsTopHeight(WindowInsets.statusBars))

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    // Timeline draws fadeOverlap (14.dp) underneath the bottom of DailySummaryBar
                    // so card fills, borders, and grid lines fade in softly without shifting timestamps.
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = headerHeight - fadeOverlap)
                            .zIndex(0f)
                    ) {
                        when {
                            state.hasNoSpaces -> {
                                EmptyStateCard(
                                    title = stringResource(R.string.no_spaces_title),
                                    body = stringResource(R.string.no_spaces_body),
                                    actionLabel = stringResource(R.string.retry),
                                    onAction = onRefresh,
                                    primaryActionLabel = stringResource(R.string.create_or_join_space),
                                    onPrimaryAction = onOpenSpaceManager,
                                    primaryTestTag = "empty_state_manage_spaces_button",
                                    testTag = "no_spaces_state"
                                )
                            }

                            state.allSpacesHidden -> {
                                EmptyStateCard(
                                    title = stringResource(R.string.all_spaces_hidden_title),
                                    body = stringResource(R.string.all_spaces_hidden_body),
                                    actionLabel = null,
                                    onAction = {},
                                    primaryActionLabel = stringResource(R.string.choose_spaces),
                                    onPrimaryAction = { showSpaceSelectorSheet = true },
                                    primaryTestTag = "all_spaces_hidden_reopen_button",
                                    testTag = "all_spaces_hidden_state"
                                )
                            }

                            state.errorMessage != null && state.records.isEmpty() -> {
                                EmptyStateCard(
                                    title = "Unable to load timeline",
                                    body = state.errorMessage,
                                    actionLabel = stringResource(R.string.retry),
                                    onAction = onRefresh,
                                    testTag = "timeline_error_state"
                                )
                            }

                            else -> {
                                TimelineCanvas(
                                    viewportState = viewportState,
                                    displayItems = state.displayItems,
                                    actionColorsById = state.actionColorsById,
                                    zoneId = state.zoneId,
                                    nowMillisProvider = nowMillisProvider,
                                    onViewportMeasured = onViewportMeasured,
                                    onVisibleHeaderChanged = { nextDate, nextShowBack ->
                                        onActiveDateChanged(nextDate)
                                        showBackToNow = nextShowBack
                                    },
                                    onViewportGestureUpdate = onViewportGestureUpdate,
                                    onEntryClick = onEntryClick,
                                    onSpaceBlockClick = onSpaceBlockClick,
                                    onAmbiguousCandidatesClick = onAmbiguousCandidatesClick,
                                    onEmptyTimeClick = if (hasSpaces) onEmptyTimeClick else null,
                                    onAccessibleZoom = onZoomByFactor,
                                    onAccessibleScrollFraction = onScrollByViewportFraction,
                                    onJumpToNow = onJumpToNow,
                                    backdropState = backdropState,
                                    headerScrollState = headerScrollState,
                                    highlightedItemId = state.highlightedItemId,
                                    modifier = Modifier.fillMaxSize()
                                )

                                if (state.isLoading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier
                                            .align(Alignment.TopStart)
                                            .padding(start = 66.dp, top = fadeOverlap + 8.dp)
                                            .size(16.dp)
                                            .testTag("timeline_loading"),
                                        color = DuospectColors.TextSecondary,
                                        strokeWidth = 2.dp
                                    )
                                }

                                // Floating slot just above the compact bottom controls row
                                BackToNowFloatingPill(
                                    visible = showBackToNow,
                                    backdropState = backdropState,
                                    useBackdropBlur = useBackdropBlur,
                                    onJumpToNow = onJumpToNow,
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .navigationBarsPadding()
                                        .padding(bottom = 76.dp)
                                        .zIndex(2f)
                                )
                            }
                        }

                        if (!state.noticeMessage.isNullOrBlank() ||
                            state.partialFailures.isNotEmpty() ||
                            (state.errorMessage != null && state.records.isNotEmpty())
                        ) {
                            Column(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .fillMaxWidth()
                                    .padding(top = fadeOverlap + 112.dp)
                                    .zIndex(2f)
                            ) {
                                if (!state.noticeMessage.isNullOrBlank()) {
                                    StatusBanner(
                                        text = state.noticeMessage,
                                        isWarning = false,
                                        actionLabel = "Dismiss",
                                        onAction = onDismissNotice
                                    )
                                }

                                if (state.partialFailures.isNotEmpty()) {
                                    val failedNames = state.partialFailures.joinToString(", ") { it.spaceName }
                                    StatusBanner(
                                        text = "Incomplete timeline — could not load: $failedNames",
                                        isWarning = true,
                                        actionLabel = stringResource(R.string.retry),
                                        onAction = onRefresh
                                    )
                                }

                                if (state.errorMessage != null && state.records.isNotEmpty()) {
                                    StatusBanner(
                                        text = state.errorMessage,
                                        isWarning = false,
                                        actionLabel = stringResource(R.string.retry),
                                        onAction = onRefresh
                                    )
                                }
                            }
                        }
                    }

                    // Top continuous gradient field over the upper 14.dp feather edge of the timeline
                    DailySummaryBar(
                        summary = state.dailySummary,
                        headerHeight = headerHeight,
                        prevDaySummary = state.prevDaySummary,
                        nextDaySummary = state.nextDaySummary,
                        zoneId = state.zoneId,
                        headerScrollState = headerScrollState,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .zIndex(1f)
                    )

                    // Floating single-row frosted controls over the timeline:
                    // Profile | Spaces (centered) | Search | New entry
                    FloatingTimelineControls(
                        showSearchButton = hasSpaces,
                        showNewEntryButton = hasSpaces,
                        backdropState = backdropState,
                        useBackdropBlur = useBackdropBlur,
                        onSearchClick = onSearchClick,
                        onProfileClick = { showAccountSheet = true },
                        onSpacesClick = { showSpaceSelectorSheet = true },
                        onNewEntryClick = onNewEntryClick,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .zIndex(3f)
                    )

                    // Anchored date pill and inline expanding calendar (carousel lives exclusively on Duospect Island)
                    AnchoredDateHeaderAndCalendar(
                        activeDate = state.activeDate,
                        todayDate = todayDate,
                        dateLabel = dateLabel,
                        isCalendarExpanded = isCalendarExpanded,
                        maxAvailableHeight = (containerMaxHeight - headerHeight + fadeOverlap).coerceAtLeast(240.dp),
                        backdropState = backdropState,
                        useBackdropBlur = useBackdropBlur,
                        onToggleCalendar = { isCalendarExpanded = !isCalendarExpanded },
                        onDismissCalendar = { isCalendarExpanded = false },
                        onSelectDate = { chosenDate ->
                            isCalendarExpanded = false
                            onJumpToDate(chosenDate)
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = headerHeight - fadeOverlap)
                            .zIndex(if (isCalendarExpanded) 4f else 2f)
                    )
                }
            }
        }
    }

    if (showSpaceSelectorSheet) {
        SpaceSelectorSheet(
            spaces = state.spaces,
            spaceModes = state.spaceModes,
            onSelectMode = onSetSpaceDisplayMode,
            onOpenSpaceManager = onOpenSpaceManager,
            onDismiss = { showSpaceSelectorSheet = false }
        )
    }

    if (showAccountSheet) {
        val accountSheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true
        )
        val context = LocalContext.current
        val lifecycleOwner = LocalLifecycleOwner.current
        val notificationPermissionLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { _ -> }

        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    onRecheckSpecialAccess()
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
            }
        }

        ModalBottomSheet(
            onDismissRequest = { showAccountSheet = false },
            sheetState = accountSheetState,
            containerColor = DuospectColors.Surface,
            contentColor = DuospectColors.TextPrimary
        ) {
            BackHandler(enabled = true) { showAccountSheet = false }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = profile?.display_name ?: "Signed-in account",
                    style = MaterialTheme.typography.titleLarge,
                    color = DuospectColors.TextPrimary
                )
                val spacesWord = if (state.spaces.size == 1) "space" else "spaces"
                Text(
                    text = "${state.spaces.size} $spacesWord · ${state.zoneId.id}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = DuospectColors.TextSecondary
                )

                DuospectIslandProfileSection(
                    islandState = islandState,
                    onToggleIsland = { desired ->
                        if (desired && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.POST_NOTIFICATIONS
                            ) == PackageManager.PERMISSION_GRANTED
                            if (!granted) {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                        onSetIslandEnabled(desired)
                    },
                    onOpenOverlaySettings = onOpenOverlaySettings,
                    onOpenUsageAccessSettings = onOpenUsageAccessSettings
                )

                HorizontalDivider(color = DuospectColors.Hairline)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            showAccountSheet = false
                            onOpenActionManager()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("manage_actions_button"),
                        border = BorderStroke(1.dp, DuospectColors.BorderStrong),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = DuospectColors.TextPrimary
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Category,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.manage_actions))
                    }

                    OutlinedButton(
                        onClick = {
                            showAccountSheet = false
                            onOpenSpaceManager()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("manage_spaces_button"),
                        border = BorderStroke(1.dp, DuospectColors.BorderStrong),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = DuospectColors.TextPrimary
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FolderOpen,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.manage_spaces))
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { onZoomByFactor(1.25) },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("zoom_in_button"),
                        border = BorderStroke(1.dp, DuospectColors.BorderMuted),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = DuospectColors.TextPrimary
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ZoomIn,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Zoom in")
                    }

                    OutlinedButton(
                        onClick = { onZoomByFactor(0.8) },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("zoom_out_button"),
                        border = BorderStroke(1.dp, DuospectColors.BorderMuted),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = DuospectColors.TextPrimary
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ZoomOut,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Zoom out")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            showAccountSheet = false
                            onRefresh()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("refresh_timeline_button"),
                        border = BorderStroke(1.dp, DuospectColors.BorderMuted),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = DuospectColors.TextPrimary
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Refresh")
                    }

                    OutlinedButton(
                        onClick = {
                            showAccountSheet = false
                            onSignOut()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("sign_out_button"),
                        border = BorderStroke(1.dp, DuospectColors.ErrorBorder),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = DuospectColors.ErrorText
                        )
                    ) {
                        Text(stringResource(R.string.sign_out))
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun BackToNowFloatingPill(
    visible: Boolean,
    backdropState: com.example.ui.components.TimelineBackdropState?,
    useBackdropBlur: Boolean,
    onJumpToNow: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val reducedMotion = rememberReducedMotionEnabled()
    val durationMs = DuospectMotion.effectiveDurationMs(180, reducedMotion)
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(durationMillis = durationMs)) +
            slideInVertically(animationSpec = tween(durationMillis = durationMs)) {
                with(density) { 4.dp.roundToPx() }
            },
        exit = fadeOut(animationSpec = tween(durationMillis = durationMs)) +
            slideOutVertically(animationSpec = tween(durationMillis = durationMs)) {
                with(density) { 4.dp.roundToPx() }
            },
        modifier = modifier
    ) {
        FrostedPillSurface(
            onClick = onJumpToNow,
            backdropState = backdropState,
            useBackdropBlur = useBackdropBlur,
            shape = CircleShape,
            borderColor = DuospectColors.BorderStrong.copy(alpha = 0.85f),
            shadowElevation = 4.dp,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("back_to_now_button")
        ) {
            Row(
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Schedule,
                    contentDescription = null,
                    tint = DuospectColors.TextPrimary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = stringResource(R.string.back_to_now),
                    style = MaterialTheme.typography.labelLarge,
                    color = DuospectColors.TextPrimary
                )
            }
        }
    }
}

@Composable
private fun FloatingTimelineControls(
    showSearchButton: Boolean,
    showNewEntryButton: Boolean,
    backdropState: com.example.ui.components.TimelineBackdropState?,
    useBackdropBlur: Boolean,
    onSearchClick: () -> Unit,
    onProfileClick: () -> Unit,
    onSpacesClick: () -> Unit,
    onNewEntryClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val controlDiameter = 52.dp
    val iconSize = 22.dp
    val spacesLabel = stringResource(R.string.spaces)
    val searchLabel = stringResource(R.string.search_entries)

    Layout(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("bottom_controls_bar"),
        content = {
            // 0: Profile
            FrostedCircleButton(
                onClick = onProfileClick,
                backdropState = backdropState,
                useBackdropBlur = useBackdropBlur,
                accessibilityLabel = stringResource(R.string.profile),
                diameter = controlDiameter,
                borderColor = DuospectColors.BorderMuted.copy(alpha = 0.85f),
                modifier = Modifier.testTag("account_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.PersonOutline,
                    contentDescription = null,
                    tint = DuospectColors.TextPrimary,
                    modifier = Modifier.size(iconSize)
                )
            }

            // 1: Spaces pill
            FrostedPillSurface(
                onClick = onSpacesClick,
                backdropState = backdropState,
                useBackdropBlur = useBackdropBlur,
                shape = CircleShape,
                borderColor = DuospectColors.BorderStrong.copy(alpha = 0.85f),
                shadowElevation = 5.dp,
                modifier = Modifier
                    .height(controlDiameter)
                    .defaultMinSize(minWidth = controlDiameter, minHeight = controlDiameter)
                    .semantics {
                        contentDescription = spacesLabel
                    }
                    .testTag("spaces_selector_button")
            ) {
                Row(
                    modifier = Modifier
                        .height(controlDiameter)
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Layers,
                        contentDescription = null,
                        tint = DuospectColors.TextPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = spacesLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = DuospectColors.TextPrimary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            // 2 (optional): Compact frosted Search icon button matching height/shape/finish
            if (showSearchButton) {
                FrostedCircleButton(
                    onClick = onSearchClick,
                    backdropState = backdropState,
                    useBackdropBlur = useBackdropBlur,
                    accessibilityLabel = searchLabel,
                    diameter = controlDiameter,
                    borderColor = DuospectColors.BorderMuted.copy(alpha = 0.85f),
                    modifier = Modifier.testTag("search_entries_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = null,
                        tint = DuospectColors.TextPrimary,
                        modifier = Modifier.size(iconSize)
                    )
                }
            }

            // 3 (optional): New entry
            if (showNewEntryButton) {
                FrostedCircleButton(
                    onClick = onNewEntryClick,
                    backdropState = backdropState,
                    useBackdropBlur = useBackdropBlur,
                    accessibilityLabel = stringResource(R.string.new_entry),
                    diameter = controlDiameter,
                    borderColor = DuospectColors.BorderContrast.copy(alpha = 0.55f),
                    modifier = Modifier.testTag("new_entry_button")
                ) {
                    Icon(
                        imageVector = DuospectIcons.CalendarPlus,
                        contentDescription = null,
                        tint = DuospectColors.TextPrimary,
                        modifier = Modifier.size(iconSize)
                    )
                }
            }
        }
    ) { measurables, constraints ->
        val barW = constraints.maxWidth
        val childConstraints = Constraints(maxWidth = barW, maxHeight = controlDiameter.roundToPx())
        val placeables = measurables.map { it.measure(childConstraints) }

        val profileP = placeables[0]
        val spacesP = placeables[1]
        var nextIdx = 2
        val searchP: Placeable? = if (showSearchButton) placeables[nextIdx++] else null
        val newP: Placeable? = if (showNewEntryButton) placeables[nextIdx] else null

        val barH = placeables.maxOf { it.height }.coerceAtLeast(controlDiameter.roundToPx())
        val minGapPx = 6.dp.roundToPx()
        val profileX = 0
        val newX = if (newP != null) (barW - newP.width) else barW
        val idealSpacesX = ((barW - spacesP.width) / 2).coerceAtLeast(profileP.width + minGapPx)

        val spacesX: Int
        val searchX: Int?
        when {
            searchP != null && newP != null -> {
                val maxRightForSpaces = newX - searchP.width - minGapPx * 2
                val maxSpacesX = (maxRightForSpaces - spacesP.width).coerceAtLeast(profileP.width + minGapPx)
                spacesX = min(idealSpacesX, maxSpacesX)
                val rightGapStart = spacesX + spacesP.width
                val rightSpace = newX - rightGapStart
                searchX = rightGapStart + ((rightSpace - searchP.width) / 2)
                    .coerceIn(minGapPx / 2, (rightSpace - searchP.width).coerceAtLeast(0))
            }
            searchP != null && newP == null -> {
                val sx = (barW - searchP.width)
                spacesX = min(idealSpacesX, (sx - minGapPx - spacesP.width).coerceAtLeast(profileP.width + minGapPx))
                searchX = sx
            }
            else -> {
                spacesX = idealSpacesX
                searchX = null
            }
        }

        layout(barW, barH) {
            profileP.placeRelative(profileX, (barH - profileP.height) / 2)
            spacesP.placeRelative(spacesX, (barH - spacesP.height) / 2)
            if (searchP != null && searchX != null) {
                searchP.placeRelative(searchX, (barH - searchP.height) / 2)
            }
            if (newP != null) {
                newP.placeRelative(newX, (barH - newP.height) / 2)
            }
        }
    }
}

@Composable
private fun StatusBanner(
    text: String,
    isWarning: Boolean,
    actionLabel: String,
    onAction: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(10.dp),
        color = if (isWarning) DuospectColors.WarningSurface else DuospectColors.ErrorSurface,
        border = BorderStroke(
            1.dp,
            if (isWarning) DuospectColors.WarningBorder else DuospectColors.ErrorBorder
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = if (isWarning) DuospectColors.WarningText else DuospectColors.ErrorText,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onAction,
                modifier = Modifier.defaultMinSize(minHeight = 40.dp)
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = DuospectColors.TextPrimary
                )
            }
        }
    }
}

@Composable
private fun EmptyStateCard(
    title: String,
    body: String,
    actionLabel: String?,
    onAction: () -> Unit,
    primaryActionLabel: String? = null,
    onPrimaryAction: (() -> Unit)? = null,
    primaryTestTag: String? = null,
    testTag: String
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = DuospectColors.Surface,
            border = BorderStroke(1.dp, DuospectColors.BorderMuted)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = DuospectColors.TextPrimary
                )
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = DuospectColors.TextSecondary
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (primaryActionLabel != null && onPrimaryAction != null) {
                        Button(
                            onClick = onPrimaryAction,
                            modifier = Modifier
                                .height(48.dp)
                                .then(
                                    if (primaryTestTag != null) Modifier.testTag(primaryTestTag) else Modifier
                                ),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = DuospectColors.PrimaryFill,
                                contentColor = DuospectColors.OnPrimaryFill
                            )
                        ) {
                            Text(primaryActionLabel)
                        }
                    }
                    if (!actionLabel.isNullOrBlank()) {
                        OutlinedButton(
                            onClick = onAction,
                            modifier = Modifier.height(48.dp),
                            border = BorderStroke(1.dp, DuospectColors.BorderStrong),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = DuospectColors.TextPrimary
                            )
                        ) {
                            Text(actionLabel)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DuospectIslandProfileSection(
    islandState: DuospectIslandState,
    onToggleIsland: (Boolean) -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onOpenUsageAccessSettings: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = DuospectColors.SurfaceElevated,
        border = BorderStroke(
            1.dp,
            if (islandState.isIslandEnabled) DuospectColors.BorderStrong else DuospectColors.Hairline
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("profile_island_section")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = stringResource(R.string.duospect_island),
                        style = MaterialTheme.typography.titleMedium,
                        color = DuospectColors.TextPrimary
                    )
                    val summaryText = when {
                        islandState.isIslandEnabled && !islandState.hasUsageAccess ->
                            stringResource(R.string.island_partial_ready_hint)
                        islandState.isIslandEnabled && islandState.isTracking ->
                            "${stringResource(R.string.island_active_hint)} ${stringResource(R.string.tracking_active)}."
                        islandState.isIslandEnabled ->
                            stringResource(R.string.island_active_hint)
                        else -> stringResource(R.string.island_off_hint)
                    }
                    Text(
                        text = summaryText,
                        style = MaterialTheme.typography.bodySmall,
                        color = DuospectColors.TextSecondary,
                        modifier = Modifier.testTag("island_status_message")
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = islandState.isIslandEnabled,
                    onCheckedChange = { desired -> onToggleIsland(desired) },
                    enabled = islandState.canDrawOverlays || islandState.isIslandEnabled,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = DuospectColors.OnPrimaryFill,
                        checkedTrackColor = DuospectColors.PrimaryFill,
                        uncheckedThumbColor = DuospectColors.TextSecondary,
                        uncheckedTrackColor = DuospectColors.SurfaceHover,
                        uncheckedBorderColor = DuospectColors.BorderMuted
                    ),
                    modifier = Modifier.testTag("island_enable_switch")
                )
            }

            if (islandState.overlayNeedsAttention || (!islandState.canDrawOverlays && !islandState.isIslandEnabled)) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = DuospectColors.WarningSurface,
                    border = BorderStroke(1.dp, DuospectColors.WarningBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("island_overlay_warning")
                ) {
                    Text(
                        text = stringResource(R.string.island_restore_overlay_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = DuospectColors.WarningText,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            if (islandState.usageNeedsAttention && !islandState.hasUsageAccess) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = DuospectColors.WarningSurface,
                    border = BorderStroke(1.dp, DuospectColors.WarningBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("island_usage_warning")
                ) {
                    Text(
                        text = stringResource(R.string.island_restore_usage_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = DuospectColors.WarningText,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            HorizontalDivider(color = DuospectColors.Hairline)

            SpecialAccessControlRow(
                title = stringResource(R.string.island_overlay_title),
                body = stringResource(R.string.island_overlay_body),
                isGranted = islandState.canDrawOverlays,
                rowTestTag = "island_overlay_permission_row",
                buttonTestTag = "island_overlay_settings_button",
                onOpenSettings = onOpenOverlaySettings
            )

            HorizontalDivider(color = DuospectColors.Hairline)

            SpecialAccessControlRow(
                title = stringResource(R.string.island_usage_title),
                body = stringResource(R.string.island_usage_body),
                isGranted = islandState.hasUsageAccess,
                rowTestTag = "island_usage_access_row",
                buttonTestTag = "island_usage_settings_button",
                onOpenSettings = onOpenUsageAccessSettings
            )
        }
    }
}

@Composable
private fun SpecialAccessControlRow(
    title: String,
    body: String,
    isGranted: Boolean,
    rowTestTag: String,
    buttonTestTag: String,
    onOpenSettings: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(rowTestTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = DuospectColors.TextPrimary
                )
                Surface(
                    shape = CircleShape,
                    color = if (isGranted) {
                        DuospectColors.SurfaceHover
                    } else {
                        DuospectColors.WarningSurface
                    },
                    border = BorderStroke(
                        1.dp,
                        if (isGranted) DuospectColors.BorderStrong else DuospectColors.WarningBorder
                    )
                ) {
                    Text(
                        text = if (isGranted) {
                            stringResource(R.string.island_permission_granted)
                        } else {
                            stringResource(R.string.island_permission_not_granted)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isGranted) DuospectColors.TextPrimary else DuospectColors.WarningText,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = DuospectColors.TextSecondary
            )
        }

        OutlinedButton(
            onClick = onOpenSettings,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag(buttonTestTag),
            border = BorderStroke(
                1.dp,
                if (isGranted) DuospectColors.BorderMuted else DuospectColors.BorderStrong
            ),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = DuospectColors.TextPrimary
            )
        ) {
            Text(
                text = if (isGranted) "Settings" else stringResource(R.string.island_open_settings),
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1
            )
        }
    }
}

