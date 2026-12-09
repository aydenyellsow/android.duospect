package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.example.R
import com.example.data.model.Profile
import com.example.data.model.SpaceEntry
import com.example.domain.SpaceBlock
import com.example.domain.SpaceDisplayMode
import com.example.domain.TimelineRecord
import com.example.ui.TimelineUiState
import com.example.ui.TimelineViewportState
import com.example.ui.components.DailySummaryBar
import com.example.ui.components.FrostedCircleButton
import com.example.ui.components.FrostedGlassMode
import com.example.ui.components.FrostedPillSurface
import com.example.ui.components.SpaceSelectorSheet
import com.example.ui.components.TimelineCanvas
import com.example.ui.components.rememberTimelineBackdropState
import com.example.ui.theme.DuospectColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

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
    onEntryClick: (SpaceEntry) -> Unit,
    onSpaceBlockClick: (SpaceBlock) -> Unit = {},
    onAmbiguousCandidatesClick: (List<TimelineRecord>) -> Unit,
    onSetSpaceDisplayMode: (spaceId: String, mode: SpaceDisplayMode) -> Unit = { _, _ -> },
    onSignOut: () -> Unit,
    onDismissNotice: () -> Unit,
    onOpenActionManager: () -> Unit = {},
    onOpenSpaceManager: () -> Unit = {},
    frostedGlassMode: FrostedGlassMode = FrostedGlassMode.AUTO
) {
    var showAccountSheet by remember { mutableStateOf(false) }
    var showSpaceSelectorSheet by remember { mutableStateOf(false) }
    var showDatePicker by remember { mutableStateOf(false) }
    var showBackToNow by remember { mutableStateOf(false) }

    val density = LocalDensity.current
    val (useBackdropBlur, backdropState) = rememberTimelineBackdropState(frostedGlassMode)
    val hasSpaces = !state.hasNoSpaces && state.spaces.isNotEmpty()
    val currentYear = remember(nowMillisProvider()) {
        Instant.ofEpochMilli(nowMillisProvider()).atZone(state.zoneId).toLocalDate().year
    }
    val dateLabel = remember(state.activeDate, currentYear) {
        val base = state.activeDate.format(DATE_BUTTON_FORMAT)
        if (state.activeDate.year != currentYear) "$base, ${state.activeDate.year}" else base
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = DuospectColors.Background
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Spacer(modifier = Modifier.windowInsetsTopHeight(WindowInsets.statusBars))

            // Top area: two-track midnight-to-midnight daily summary bar
            DailySummaryBar(summary = state.dailySummary)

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

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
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
                            onAccessibleZoom = onZoomByFactor,
                            onAccessibleScrollFraction = onScrollByViewportFraction,
                            onJumpToNow = onJumpToNow,
                            backdropState = backdropState,
                            modifier = Modifier.fillMaxSize()
                        )

                        if (state.isLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(start = 66.dp, top = 10.dp)
                                    .size(16.dp)
                                    .testTag("timeline_loading"),
                                color = DuospectColors.TextSecondary,
                                strokeWidth = 2.dp
                            )
                        }

                        // Pinned top-right in-timeline compact rounded frosted date pill
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .zIndex(2f)
                                .padding(top = 8.dp, end = 12.dp)
                        ) {
                            FrostedPillSurface(
                                onClick = { showDatePicker = true },
                                backdropState = backdropState,
                                useBackdropBlur = useBackdropBlur,
                                shape = CircleShape,
                                borderColor = DuospectColors.BorderMuted.copy(alpha = 0.85f),
                                shadowElevation = 3.dp,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .semantics {
                                        contentDescription = "Select date, currently $dateLabel"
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
                                        tint = DuospectColors.TextSecondary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = dateLabel,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = DuospectColors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        // Floating slot above circular bottom controls for animated "Back to now"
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

                // Floating circular frosted controls over the timeline: Profile (left) | Spaces (centered) | New entry (right)
                FloatingTimelineControls(
                    showNewEntryButton = hasSpaces,
                    backdropState = backdropState,
                    useBackdropBlur = useBackdropBlur,
                    onProfileClick = { showAccountSheet = true },
                    onSpacesClick = { showSpaceSelectorSheet = true },
                    onNewEntryClick = onNewEntryClick,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .zIndex(3f)
                )
            }
        }
    }

    if (showDatePicker) {
        val initialMillis = state.activeDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        val selectedMillis = pickerState.selectedDateMillis
                        if (selectedMillis != null) {
                            val chosenDate = Instant.ofEpochMilli(selectedMillis)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                            onJumpToDate(chosenDate)
                        }
                        showDatePicker = false
                    },
                    modifier = Modifier.testTag("date_picker_confirm_button")
                ) {
                    Text("Go")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDatePicker = false },
                    modifier = Modifier.testTag("date_picker_cancel_button")
                ) {
                    Text("Cancel")
                }
            }
        ) {
            DatePicker(state = pickerState)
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
        ModalBottomSheet(
            onDismissRequest = { showAccountSheet = false },
            sheetState = accountSheetState,
            containerColor = DuospectColors.Surface,
            contentColor = DuospectColors.TextPrimary
        ) {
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
                Text(
                    text = "Spaces loaded: ${state.spaces.size} • Time zone: ${state.zoneId.id}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = DuospectColors.TextSecondary
                )
                Text(
                    text = "Continuous timeline loads 24-hour windows across all Spaces with prefetching and cache eviction (${state.retainedChunkCount} active windows).",
                    style = MaterialTheme.typography.bodySmall,
                    color = DuospectColors.TextMuted
                )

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
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(durationMillis = 180)) +
            slideInVertically(animationSpec = tween(durationMillis = 180)) {
                with(density) { 4.dp.roundToPx() }
            },
        exit = fadeOut(animationSpec = tween(durationMillis = 180)) +
            slideOutVertically(animationSpec = tween(durationMillis = 180)) {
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
    showNewEntryButton: Boolean,
    backdropState: com.example.ui.components.TimelineBackdropState?,
    useBackdropBlur: Boolean,
    onProfileClick: () -> Unit,
    onSpacesClick: () -> Unit,
    onNewEntryClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val controlDiameter = 52.dp
    val iconSize = 22.dp
    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 12.dp)
            .testTag("bottom_controls_bar")
    ) {
        // Left: circular frosted Profile control
        FrostedCircleButton(
            onClick = onProfileClick,
            backdropState = backdropState,
            useBackdropBlur = useBackdropBlur,
            accessibilityLabel = stringResource(R.string.profile),
            diameter = controlDiameter,
            borderColor = DuospectColors.BorderMuted.copy(alpha = 0.85f),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .testTag("account_button")
        ) {
            Icon(
                imageVector = Icons.Outlined.PersonOutline,
                contentDescription = null,
                tint = DuospectColors.TextPrimary,
                modifier = Modifier.size(iconSize)
            )
        }

        // Center: circular frosted Spaces control mathematically centered on screen
        FrostedCircleButton(
            onClick = onSpacesClick,
            backdropState = backdropState,
            useBackdropBlur = useBackdropBlur,
            accessibilityLabel = stringResource(R.string.spaces),
            diameter = controlDiameter,
            borderColor = DuospectColors.BorderStrong.copy(alpha = 0.85f),
            modifier = Modifier
                .align(Alignment.Center)
                .testTag("spaces_selector_button")
        ) {
            Icon(
                imageVector = Icons.Outlined.Layers,
                contentDescription = null,
                tint = DuospectColors.TextPrimary,
                modifier = Modifier.size(iconSize)
            )
        }

        // Right: circular frosted New entry pencil control (equal diameter, icon size, and touch target)
        if (showNewEntryButton) {
            FrostedCircleButton(
                onClick = onNewEntryClick,
                backdropState = backdropState,
                useBackdropBlur = useBackdropBlur,
                accessibilityLabel = stringResource(R.string.new_entry),
                diameter = controlDiameter,
                borderColor = DuospectColors.BorderContrast.copy(alpha = 0.55f),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .testTag("new_entry_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.Edit,
                    contentDescription = null,
                    tint = DuospectColors.TextPrimary,
                    modifier = Modifier.size(iconSize)
                )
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
