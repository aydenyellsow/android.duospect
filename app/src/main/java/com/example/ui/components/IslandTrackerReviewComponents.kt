package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.ActionItem
import com.example.data.model.Space
import com.example.domain.ActionColorHelper
import com.example.domain.tracker.AppUsageTotal
import com.example.domain.tracker.PendingRunReview
import com.example.domain.tracker.TrackerDurationFormatter
import com.example.domain.tracker.TrackerLiveSnapshot
import com.example.tracker.DestinationLoadPhase
import com.example.tracker.RetrospectSaveUiState
import com.example.tracker.SaveExecutionPhase
import com.example.ui.theme.DuospectColors
import com.example.ui.theme.JetBrainsMonoFamily

@Composable
fun TrackerReviewAndSaveSection(
    snapshot: TrackerLiveSnapshot,
    saveState: RetrospectSaveUiState,
    compact: Boolean,
    onSelectPendingRun: (String) -> Unit,
    onSelectSpace: (String) -> Unit,
    onSelectAction: (String) -> Unit,
    onSaveAsRetrospect: (String) -> Unit,
    onRetryLoadDestinations: () -> Unit,
    onRetryActionsForSpace: (String) -> Unit,
    onStartTracking: () -> Unit,
    onOpenUsageAccessSettings: () -> Unit,
    onOpenDuospectApp: (() -> Unit)? = null
) {
    val activePendingRun: PendingRunReview? = remember(
        snapshot.pendingReviews,
        saveState.activeRunId,
        saveState.showingEmptySessionNotice
    ) {
        if (saveState.showingEmptySessionNotice) {
            null
        } else {
            val requested = saveState.activeRunId
            snapshot.pendingReviews.firstOrNull { it.runId == requested }
                ?: snapshot.pendingReviews.lastOrNull()
        }
    }

    val isSaving = saveState.savePhase == SaveExecutionPhase.SAVING

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("tracker_review_section"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        val savedConfirm = saveState.lastSavedConfirmation
        if (saveState.savePhase == SaveExecutionPhase.SAVED && savedConfirm != null) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = DuospectColors.SuccessSurface,
                border = BorderStroke(1.dp, DuospectColors.SuccessBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tracker_saved_confirmation")
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = null,
                        tint = DuospectColors.SuccessText,
                        modifier = Modifier.size(18.dp)
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.saved_label),
                            style = MaterialTheme.typography.titleSmall,
                            color = DuospectColors.SuccessText
                        )
                        val countLabel = if (savedConfirm.savedCount == 1) {
                            "1 Retrospect added to ${savedConfirm.spaceName} · ${savedConfirm.actionName}"
                        } else {
                            "${savedConfirm.savedCount} Retrospects added to ${savedConfirm.spaceName} · ${savedConfirm.actionName}"
                        }
                        Text(
                            text = countLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = DuospectColors.TextPrimary
                        )
                    }
                }
            }
        }

        if (saveState.showingEmptySessionNotice) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.last_session),
                    style = MaterialTheme.typography.titleMedium,
                    color = DuospectColors.TextPrimary
                )
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = DuospectColors.SurfaceElevated,
                border = BorderStroke(1.dp, DuospectColors.Hairline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .padding(12.dp)
                        .testTag("tracker_empty_review_text"),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = stringResource(R.string.no_foreground_time_recorded),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = DuospectColors.TextPrimary
                    )
                    Text(
                        text = stringResource(R.string.no_usage_to_save),
                        style = MaterialTheme.typography.bodySmall,
                        color = DuospectColors.TextSecondary
                    )
                }
            }
            if (snapshot.pendingReviews.isNotEmpty()) {
                val earlierLatest = snapshot.pendingReviews.last()
                OutlinedButton(
                    onClick = { onSelectPendingRun(earlierLatest.runId) },
                    enabled = !isSaving,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("tracker_switch_to_earlier_unsaved_button"),
                    border = BorderStroke(1.dp, DuospectColors.BorderMuted),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = DuospectColors.TextPrimary)
                ) {
                    Text(
                        text = if (snapshot.pendingReviews.size == 1) {
                            "Review 1 earlier unsaved session"
                        } else {
                            "Review ${snapshot.pendingReviews.size} earlier unsaved sessions"
                        }
                    )
                }
            }
        } else if (activePendingRun != null) {
            if (snapshot.pendingReviews.size > 1) {
                PendingRunSelectorStrip(
                    pendingReviews = snapshot.pendingReviews,
                    activeRunId = activePendingRun.runId,
                    enabled = !isSaving,
                    onSelectPendingRun = onSelectPendingRun
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.last_session),
                    style = MaterialTheme.typography.titleMedium,
                    color = DuospectColors.TextPrimary
                )
                if (activePendingRun.totalDurationMs > 0L) {
                    Text(
                        text = TrackerDurationFormatter.formatDuration(activePendingRun.totalDurationMs),
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontFeatureSettings = "tnum"
                        ),
                        color = DuospectColors.TextSecondary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            if (activePendingRun.appTotals.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = DuospectColors.SurfaceElevated,
                    border = BorderStroke(1.dp, DuospectColors.Hairline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(R.string.no_usage_to_save),
                        style = MaterialTheme.typography.bodyMedium,
                        color = DuospectColors.TextSecondary,
                        modifier = Modifier
                            .padding(12.dp)
                            .testTag("tracker_empty_review_text")
                    )
                }
            } else {
                TrackerAppTotalsList(
                    totals = activePendingRun.appTotals,
                    compact = compact
                )

                if (activePendingRun.segments.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = DuospectColors.WarningSurface,
                        border = BorderStroke(1.dp, DuospectColors.WarningBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("tracker_legacy_unavailable_note")
                    ) {
                        Text(
                            text = activePendingRun.legacyRecoveryUnavailableReason
                                ?: stringResource(R.string.legacy_session_intervals_unavailable),
                            style = MaterialTheme.typography.bodySmall,
                            color = DuospectColors.WarningText,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                } else {
                    DestinationAndSaveControls(
                        run = activePendingRun,
                        saveState = saveState,
                        onSelectSpace = onSelectSpace,
                        onSelectAction = onSelectAction,
                        onSaveAsRetrospect = { onSaveAsRetrospect(activePendingRun.runId) },
                        onRetryLoadDestinations = onRetryLoadDestinations,
                        onRetryActionsForSpace = onRetryActionsForSpace,
                        onOpenDuospectApp = onOpenDuospectApp
                    )
                }
            }
        } else if (savedConfirm == null) {
            // Fallback when review is opened with an empty legacy SessionReview
            val fallbackReview = snapshot.lastCompletedRunReview
            if (fallbackReview != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = DuospectColors.SurfaceElevated,
                    border = BorderStroke(1.dp, DuospectColors.Hairline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(R.string.no_usage_to_save),
                        style = MaterialTheme.typography.bodyMedium,
                        color = DuospectColors.TextSecondary,
                        modifier = Modifier
                            .padding(12.dp)
                            .testTag("tracker_empty_review_text")
                    )
                }
            }
        }

        if (!snapshot.hasUsageAccess) {
            TrackerUsageAccessCard(
                compact = compact,
                onOpenUsageAccessSettings = onOpenUsageAccessSettings
            )
        } else {
            val hasPrimarySaveButton = activePendingRun != null && activePendingRun.segments.isNotEmpty()
            if (hasPrimarySaveButton) {
                OutlinedButton(
                    onClick = onStartTracking,
                    enabled = !isSaving,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("tracker_start_button"),
                    border = BorderStroke(1.dp, DuospectColors.BorderMuted),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = DuospectColors.TextPrimary
                    )
                ) {
                    Icon(
                        imageVector = Icons.Outlined.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = stringResource(R.string.start_another_run))
                }
            } else {
                Button(
                    onClick = onStartTracking,
                    enabled = !isSaving,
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
                    Text(
                        text = if (compact) {
                            stringResource(R.string.start_tracking)
                        } else {
                            stringResource(R.string.start_another_run)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun PendingRunSelectorStrip(
    pendingReviews: List<PendingRunReview>,
    activeRunId: String,
    enabled: Boolean,
    onSelectPendingRun: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .testTag("tracker_pending_runs_strip"),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        pendingReviews.forEachIndexed { index, run ->
            val isSelected = run.runId == activeRunId
            val isLatest = index == pendingReviews.lastIndex
            val label = if (isLatest) {
                "Latest · ${TrackerDurationFormatter.formatDuration(run.totalDurationMs)}"
            } else {
                "Run ${index + 1} · ${TrackerDurationFormatter.formatDuration(run.totalDurationMs)}"
            }
            Surface(
                shape = CircleShape,
                color = if (isSelected) DuospectColors.PrimaryFill else DuospectColors.SurfaceElevated,
                border = BorderStroke(
                    1.dp,
                    if (isSelected) DuospectColors.PrimaryFill else DuospectColors.BorderMuted
                ),
                modifier = Modifier
                    .defaultMinSize(minHeight = 36.dp)
                    .clickable(enabled = enabled) { onSelectPendingRun(run.runId) }
                    .testTag("tracker_pending_run_chip_${run.runId}")
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isSelected) DuospectColors.OnPrimaryFill else DuospectColors.TextSecondary,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun DestinationAndSaveControls(
    run: PendingRunReview,
    saveState: RetrospectSaveUiState,
    onSelectSpace: (String) -> Unit,
    onSelectAction: (String) -> Unit,
    onSaveAsRetrospect: () -> Unit,
    onRetryLoadDestinations: () -> Unit,
    onRetryActionsForSpace: (String) -> Unit,
    onOpenDuospectApp: (() -> Unit)?
) {
    val isSaving = saveState.savePhase == SaveExecutionPhase.SAVING
    var spacePickerExpanded by remember(run.runId) { mutableStateOf(false) }
    var actionPickerExpanded by remember(run.runId) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("tracker_destination_section"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        HorizontalDivider(color = DuospectColors.Hairline)

        if (!saveState.isSignedIn) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = DuospectColors.WarningSurface,
                border = BorderStroke(1.dp, DuospectColors.WarningBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tracker_signed_out_notice")
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.sign_in_to_save_retrospects),
                        style = MaterialTheme.typography.bodySmall,
                        color = DuospectColors.WarningText
                    )
                    if (onOpenDuospectApp != null) {
                        OutlinedButton(
                            onClick = onOpenDuospectApp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("tracker_open_duospect_button"),
                            border = BorderStroke(1.dp, DuospectColors.WarningBorder),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = DuospectColors.WarningText)
                        ) {
                            Text(text = stringResource(R.string.open_duospect))
                        }
                    }
                }
            }
        } else {
            when (saveState.destinationPhase) {
                DestinationLoadPhase.LOADING -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = DuospectColors.SurfaceElevated,
                        border = BorderStroke(1.dp, DuospectColors.Hairline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = DuospectColors.TextSecondary
                            )
                            Text(
                                text = stringResource(R.string.loading_destinations),
                                style = MaterialTheme.typography.bodySmall,
                                color = DuospectColors.TextSecondary
                            )
                        }
                    }
                }

                DestinationLoadPhase.ERROR -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = DuospectColors.ErrorSurface,
                        border = BorderStroke(1.dp, DuospectColors.ErrorBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("tracker_destination_error")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = saveState.destinationError ?: "Unable to load Spaces.",
                                style = MaterialTheme.typography.bodySmall,
                                color = DuospectColors.ErrorText
                            )
                            OutlinedButton(
                                onClick = onRetryLoadDestinations,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("tracker_retry_destinations_button"),
                                border = BorderStroke(1.dp, DuospectColors.ErrorBorder),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = DuospectColors.ErrorText)
                            ) {
                                Text(text = stringResource(R.string.retry))
                            }
                        }
                    }
                }

                DestinationLoadPhase.READY, DestinationLoadPhase.IDLE -> {
                    if (!saveState.savedChoiceNotice.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = DuospectColors.WarningSurface,
                            border = BorderStroke(1.dp, DuospectColors.WarningBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("tracker_destination_notice")
                        ) {
                            Text(
                                text = saveState.savedChoiceNotice,
                                style = MaterialTheme.typography.bodySmall,
                                color = DuospectColors.WarningText,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    val selectedSpace = saveState.selectedSpace
                    SpaceDestinationRow(
                        spaces = saveState.spaces,
                        selectedSpace = selectedSpace,
                        expanded = spacePickerExpanded,
                        enabled = !isSaving && saveState.spaces.isNotEmpty(),
                        onToggleExpanded = {
                            spacePickerExpanded = !spacePickerExpanded
                            if (spacePickerExpanded) actionPickerExpanded = false
                        },
                        onSelectSpace = { spaceId ->
                            spacePickerExpanded = false
                            actionPickerExpanded = false
                            onSelectSpace(spaceId)
                        }
                    )

                    val sid = saveState.selectedSpaceId
                    if (sid != null) {
                        val isLoadingActions = saveState.loadingActionSpaceIds.contains(sid)
                        val actionError = saveState.actionErrorBySpaceId[sid]
                        val timeActions = saveState.timeBasedActionsForSelectedSpace

                        ActionDestinationRow(
                            selectedAction = saveState.selectedAction,
                            timeActions = timeActions,
                            isLoading = isLoadingActions,
                            errorMessage = actionError,
                            expanded = actionPickerExpanded,
                            enabled = !isSaving && !isLoadingActions && actionError == null,
                            onToggleExpanded = {
                                actionPickerExpanded = !actionPickerExpanded
                                if (actionPickerExpanded) spacePickerExpanded = false
                            },
                            onSelectAction = { actionId ->
                                actionPickerExpanded = false
                                onSelectAction(actionId)
                            },
                            onRetryActions = { onRetryActionsForSpace(sid) }
                        )
                    }
                }
            }
        }

        if (saveState.savePhase == SaveExecutionPhase.ERROR && !saveState.saveError.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = DuospectColors.ErrorSurface,
                border = BorderStroke(1.dp, DuospectColors.ErrorBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tracker_save_error")
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = saveState.saveError,
                        style = MaterialTheme.typography.bodySmall,
                        color = DuospectColors.ErrorText
                    )
                    if (run.confirmedSegmentCount > 0 && run.segments.isNotEmpty()) {
                        Text(
                            text = "${run.confirmedSegmentCount} of ${run.segments.size} intervals confirmed",
                            style = MaterialTheme.typography.labelSmall,
                            color = DuospectColors.TextSecondary
                        )
                    }
                }
            }
        }

        val isErrorRetry = saveState.savePhase == SaveExecutionPhase.ERROR
        val canSubmit = !isSaving && (
            isErrorRetry || (
                saveState.isSignedIn &&
                    saveState.selectedSpace != null &&
                    saveState.selectedAction != null
                )
            )

        Button(
            onClick = onSaveAsRetrospect,
            enabled = canSubmit,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("tracker_save_retrospect_button"),
            colors = ButtonDefaults.buttonColors(
                containerColor = DuospectColors.PrimaryFill,
                contentColor = DuospectColors.OnPrimaryFill,
                disabledContainerColor = DuospectColors.SurfaceHover,
                disabledContentColor = DuospectColors.TextMuted
            )
        ) {
            if (isSaving) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = DuospectColors.TextSecondary
                )
                Spacer(modifier = Modifier.width(8.dp))
                val progressText = if (saveState.saveProgressTotal > 0) {
                    "Saving ${saveState.saveProgressCurrent}/${saveState.saveProgressTotal}…"
                } else {
                    "Saving…"
                }
                Text(text = progressText)
            } else if (isErrorRetry) {
                Text(text = stringResource(R.string.retry))
            } else {
                Text(text = stringResource(R.string.save_as_retrospect))
            }
        }
    }
}

@Composable
private fun SpaceDestinationRow(
    spaces: List<Space>,
    selectedSpace: Space?,
    expanded: Boolean,
    enabled: Boolean,
    onToggleExpanded: () -> Unit,
    onSelectSpace: (String) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = DuospectColors.SurfaceElevated,
        border = BorderStroke(
            1.dp,
            if (selectedSpace == null) DuospectColors.BorderStrong else DuospectColors.Hairline
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clickable(enabled = enabled, onClick = onToggleExpanded)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("tracker_space_selector"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.destination_space),
                        style = MaterialTheme.typography.labelSmall,
                        color = DuospectColors.TextMuted
                    )
                    Text(
                        text = selectedSpace?.name ?: stringResource(R.string.choose_writable_space),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = if (selectedSpace != null) DuospectColors.TextPrimary else DuospectColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (spaces.isNotEmpty()) {
                    Icon(
                        imageVector = if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                        contentDescription = if (expanded) "Collapse spaces" else "Choose space",
                        tint = DuospectColors.TextSecondary
                    )
                }
            }

            if (expanded && spaces.isNotEmpty()) {
                HorizontalDivider(color = DuospectColors.Hairline)
                spaces.forEachIndexed { idx, space ->
                    if (idx > 0) HorizontalDivider(color = DuospectColors.Hairline)
                    val isSelected = space.id == selectedSpace?.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .clickable(enabled = enabled) { onSelectSpace(space.id) }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag("tracker_space_option_${space.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = space.name,
                            style = MaterialTheme.typography.bodyMedium,
                            color = DuospectColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = "Selected",
                                tint = DuospectColors.PrimaryFill,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionDestinationRow(
    selectedAction: ActionItem?,
    timeActions: List<ActionItem>,
    isLoading: Boolean,
    errorMessage: String?,
    expanded: Boolean,
    enabled: Boolean,
    onToggleExpanded: () -> Unit,
    onSelectAction: (String) -> Unit,
    onRetryActions: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = DuospectColors.SurfaceElevated,
        border = BorderStroke(
            1.dp,
            if (selectedAction == null && !isLoading && errorMessage == null) {
                DuospectColors.BorderStrong
            } else {
                DuospectColors.Hairline
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            when {
                isLoading -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = DuospectColors.TextSecondary
                        )
                        Text(
                            text = stringResource(R.string.loading_actions),
                            style = MaterialTheme.typography.bodySmall,
                            color = DuospectColors.TextSecondary
                        )
                    }
                }

                errorMessage != null -> {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = DuospectColors.ErrorText
                        )
                        OutlinedButton(
                            onClick = onRetryActions,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("tracker_retry_actions_button"),
                            border = BorderStroke(1.dp, DuospectColors.ErrorBorder),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = DuospectColors.ErrorText)
                        ) {
                            Text(text = stringResource(R.string.retry))
                        }
                    }
                }

                timeActions.isEmpty() -> {
                    Text(
                        text = stringResource(R.string.no_time_actions_in_space),
                        style = MaterialTheme.typography.bodySmall,
                        color = DuospectColors.WarningText,
                        modifier = Modifier
                            .padding(12.dp)
                            .testTag("tracker_no_time_actions_note")
                    )
                }

                else -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .clickable(enabled = enabled, onClick = onToggleExpanded)
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag("tracker_action_selector"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ActionColorHelper.resolveActionColor(selectedAction)?.let { dotColor ->
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(dotColor)
                                )
                            }
                            Column {
                                Text(
                                    text = stringResource(R.string.destination_action),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = DuospectColors.TextMuted
                                )
                                val label = if (selectedAction != null) {
                                    val unitSuffix = selectedAction.unit?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                                    "${selectedAction.name}$unitSuffix"
                                } else {
                                    stringResource(R.string.choose_time_action)
                                }
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = if (selectedAction != null) DuospectColors.TextPrimary else DuospectColors.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Icon(
                            imageVector = if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                            contentDescription = if (expanded) "Collapse actions" else "Choose action",
                            tint = DuospectColors.TextSecondary
                        )
                    }

                    if (expanded) {
                        HorizontalDivider(color = DuospectColors.Hairline)
                        timeActions.forEachIndexed { idx, action ->
                            if (idx > 0) HorizontalDivider(color = DuospectColors.Hairline)
                            val isSelected = action.id == selectedAction?.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .clickable(enabled = enabled) { onSelectAction(action.id) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                                    .testTag("tracker_action_option_${action.id}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    ActionColorHelper.resolveActionColor(action)?.let { dotColor ->
                                        Box(
                                            modifier = Modifier
                                                .size(9.dp)
                                                .clip(CircleShape)
                                                .background(dotColor)
                                        )
                                    }
                                    Text(
                                        text = action.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = DuospectColors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    action.unit?.takeIf { it.isNotBlank() }?.let { unit ->
                                        Text(
                                            text = unit,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = JetBrainsMonoFamily
                                            ),
                                            color = DuospectColors.TextMuted
                                        )
                                    }
                                }
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Outlined.Check,
                                        contentDescription = "Selected",
                                        tint = DuospectColors.PrimaryFill,
                                        modifier = Modifier.size(16.dp)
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
fun TrackerAppTotalsList(
    totals: List<AppUsageTotal>,
    compact: Boolean = false
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = DuospectColors.SurfaceElevated,
        border = BorderStroke(1.dp, DuospectColors.Hairline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            totals.forEachIndexed { index, item ->
                if (index > 0) {
                    HorizontalDivider(color = DuospectColors.Hairline)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = if (compact) 44.dp else 48.dp)
                        .padding(
                            horizontal = if (compact) 12.dp else 14.dp,
                            vertical = if (compact) 8.dp else 10.dp
                        )
                        .semantics(mergeDescendants = true) {}
                        .testTag("tracker_review_row_${item.appId}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = item.appName,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = DuospectColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = TrackerDurationFormatter.formatDuration(item.durationMs),
                        style = MaterialTheme.typography.bodyMedium.copy(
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

@Composable
fun TrackerUsageAccessCard(
    compact: Boolean = false,
    onOpenUsageAccessSettings: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = DuospectColors.WarningSurface,
        border = BorderStroke(1.dp, DuospectColors.WarningBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("tracker_usage_access_card")
    ) {
        Column(
            modifier = Modifier.padding(if (compact) 12.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp)
        ) {
            Text(
                text = stringResource(R.string.usage_access_needed_title),
                style = MaterialTheme.typography.titleSmall,
                color = DuospectColors.WarningText
            )
            Text(
                text = stringResource(
                    if (compact) R.string.island_usage_body else R.string.usage_access_needed_body
                ),
                style = MaterialTheme.typography.bodySmall,
                color = DuospectColors.TextPrimary
            )
            OutlinedButton(
                onClick = onOpenUsageAccessSettings,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("tracker_open_settings_button"),
                border = BorderStroke(1.dp, DuospectColors.WarningBorder),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = DuospectColors.WarningText
                )
            ) {
                Icon(
                    imageVector = Icons.Outlined.Settings,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = stringResource(R.string.open_usage_access_settings))
            }
        }
    }
}
