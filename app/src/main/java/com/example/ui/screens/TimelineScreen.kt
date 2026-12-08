package com.example.ui.screens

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
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.ZoomOut
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.Profile
import com.example.data.model.SpaceEntry
import com.example.domain.TimelineRecord
import com.example.ui.TimelineUiState
import com.example.ui.TimelineViewportState
import com.example.ui.components.TimelineCanvas
import com.example.ui.theme.DuospectColors
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DATE_HEADER_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.getDefault())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimelineScreen(
    state: TimelineUiState,
    viewportState: TimelineViewportState,
    profile: Profile?,
    nowMillisProvider: () -> Long = { System.currentTimeMillis() },
    onViewportMeasured: (Float) -> Unit,
    onViewportGestureUpdate: (topTimeMs: Long, dpPerSecond: Double, isGestureActive: Boolean) -> Unit,
    onJumpToNow: () -> Unit,
    onZoomByFactor: (Double) -> Unit,
    onScrollByViewportFraction: (Double) -> Unit,
    onRefresh: () -> Unit,
    onNewEntryClick: () -> Unit,
    onEntryClick: (SpaceEntry) -> Unit,
    onAmbiguousCandidatesClick: (List<TimelineRecord>) -> Unit,
    onSignOut: () -> Unit,
    onDismissNotice: () -> Unit
) {
    var showAccountSheet by remember { mutableStateOf(false) }

    val initialNowMs = remember { nowMillisProvider() }
    val today = remember(state.zoneId, initialNowMs) {
        Instant.ofEpochMilli(initialNowMs).atZone(state.zoneId).toLocalDate()
    }
    var topDate by remember(state.zoneId) {
        mutableStateOf(
            Instant.ofEpochMilli(viewportState.topTimeMs).atZone(state.zoneId).toLocalDate()
        )
    }
    var showJumpToNow by remember { mutableStateOf(false) }
    val isTopToday = topDate == today

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = DuospectColors.Background
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Status bar inset + 24dp visibly empty band above sticky date header
                Spacer(modifier = Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
                Spacer(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(24.dp)
                        .testTag("header_empty_band")
                )

                // Sticky date header outside the panning canvas (no prev/next day arrows)
                StickyDateHeader(
                    topDate = topDate,
                    isTopToday = isTopToday,
                    showJumpToNow = showJumpToNow,
                    onJumpToNow = onJumpToNow,
                    onOpenAccount = { showAccountSheet = true }
                )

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
                                testTag = "no_spaces_state"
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
                                records = state.records,
                                zoneId = state.zoneId,
                                nowMillisProvider = nowMillisProvider,
                                onViewportMeasured = onViewportMeasured,
                                onVisibleHeaderChanged = { nextDate, nextShowJump ->
                                    topDate = nextDate
                                    showJumpToNow = nextShowJump
                                },
                                onViewportGestureUpdate = onViewportGestureUpdate,
                                onEntryClick = onEntryClick,
                                onAmbiguousCandidatesClick = onAmbiguousCandidatesClick,
                                onAccessibleZoom = onZoomByFactor,
                                onAccessibleScrollFraction = onScrollByViewportFraction,
                                onJumpToNow = onJumpToNow,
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
                        }
                    }
                }
            }

            // Compact, icon-only pencil FAB outside the panning canvas
            if (!state.hasNoSpaces && state.spaces.isNotEmpty()) {
                FloatingActionButton(
                    onClick = onNewEntryClick,
                    shape = CircleShape,
                    containerColor = DuospectColors.PrimaryFill,
                    contentColor = DuospectColors.OnPrimaryFill,
                    elevation = FloatingActionButtonDefaults.elevation(
                        defaultElevation = 2.dp,
                        pressedElevation = 4.dp
                    ),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .navigationBarsPadding()
                        .padding(end = 16.dp, bottom = 16.dp)
                        .testTag("new_entry_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Edit,
                        contentDescription = stringResource(R.string.new_entry)
                    )
                }
            }
        }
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

                // Accessible zoom & navigation controls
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
private fun StickyDateHeader(
    topDate: LocalDate,
    isTopToday: Boolean,
    showJumpToNow: Boolean,
    onJumpToNow: () -> Unit,
    onOpenAccount: () -> Unit
) {
    val currentYear = remember { LocalDate.now().year }
    val dateLabel = remember(topDate) {
        val base = topDate.format(DATE_HEADER_FORMAT)
        if (topDate.year != currentYear) "$base, ${topDate.year}" else base
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = dateLabel,
                    style = MaterialTheme.typography.titleLarge,
                    color = DuospectColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .semantics { heading() }
                        .testTag("selected_date_label")
                )
                if (isTopToday) {
                    Text(
                        text = stringResource(R.string.today),
                        style = MaterialTheme.typography.labelMedium,
                        color = DuospectColors.TextMuted
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (showJumpToNow) {
                    OutlinedButton(
                        onClick = onJumpToNow,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 40.dp)
                            .testTag("today_button"),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, DuospectColors.BorderMuted),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = DuospectColors.TextPrimary
                        )
                    ) {
                        Text(
                            text = stringResource(R.string.today),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }

                IconButton(
                    onClick = onOpenAccount,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("account_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.PersonOutline,
                        contentDescription = stringResource(R.string.account_menu),
                        tint = DuospectColors.TextSecondary
                    )
                }
            }
        }
        HorizontalDivider(color = DuospectColors.Hairline, thickness = 1.dp)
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
    actionLabel: String,
    onAction: () -> Unit,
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
