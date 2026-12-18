package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.domain.tracker.TrackerDurationFormatter
import com.example.domain.tracker.TrackerLiveSnapshot
import com.example.tracker.RetrospectSaveUiState
import com.example.ui.theme.DuospectColors
import com.example.ui.theme.JetBrainsMonoFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivityTrackerSheet(
    snapshot: TrackerLiveSnapshot,
    saveState: RetrospectSaveUiState = RetrospectSaveUiState(),
    onDismiss: () -> Unit,
    onStartTracking: () -> Unit,
    onFinishSession: () -> Unit,
    onSelectPendingRun: (String) -> Unit = {},
    onSelectSaveSpace: (String) -> Unit = {},
    onSelectSaveAction: (String) -> Unit = {},
    onSaveAsRetrospect: (String) -> Unit = {},
    onRetryLoadSaveDestinations: () -> Unit = {},
    onRetryLoadSaveActions: (String) -> Unit = {},
    onOpenUsageAccessSettings: () -> Unit,
    onRecheckUsageAccess: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                onRecheckUsageAccess()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = DuospectColors.Surface,
        contentColor = DuospectColors.TextPrimary
    ) {
        BackHandler(enabled = true) { onDismiss() }
        ActivityTrackerSheetContent(
            snapshot = snapshot,
            saveState = saveState,
            onDismiss = onDismiss,
            onStartTracking = onStartTracking,
            onFinishSession = onFinishSession,
            onSelectPendingRun = onSelectPendingRun,
            onSelectSaveSpace = onSelectSaveSpace,
            onSelectSaveAction = onSelectSaveAction,
            onSaveAsRetrospect = onSaveAsRetrospect,
            onRetryLoadSaveDestinations = onRetryLoadSaveDestinations,
            onRetryLoadSaveActions = onRetryLoadSaveActions,
            onOpenUsageAccessSettings = onOpenUsageAccessSettings
        )
    }
}

@Composable
fun ActivityTrackerSheetContent(
    snapshot: TrackerLiveSnapshot,
    saveState: RetrospectSaveUiState = RetrospectSaveUiState(),
    onDismiss: () -> Unit,
    onStartTracking: () -> Unit,
    onFinishSession: () -> Unit,
    onSelectPendingRun: (String) -> Unit = {},
    onSelectSaveSpace: (String) -> Unit = {},
    onSelectSaveAction: (String) -> Unit = {},
    onSaveAsRetrospect: (String) -> Unit = {},
    onRetryLoadSaveDestinations: () -> Unit = {},
    onRetryLoadSaveActions: (String) -> Unit = {},
    onOpenUsageAccessSettings: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .testTag("activity_tracker_sheet"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.activity_label),
                style = MaterialTheme.typography.titleLarge,
                color = DuospectColors.TextPrimary,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("tracker_close_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Close",
                    tint = DuospectColors.TextSecondary
                )
            }
        }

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
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        val hasReviewToShow = snapshot.lastCompletedRunReview != null ||
            snapshot.pendingReviews.isNotEmpty() ||
            saveState.lastSavedConfirmation != null
        when {
            snapshot.isTracking -> {
                ActiveTrackingSection(
                    snapshot = snapshot,
                    onFinishSession = onFinishSession,
                    onOpenUsageAccessSettings = onOpenUsageAccessSettings
                )
            }

            hasReviewToShow -> {
                TrackerReviewAndSaveSection(
                    snapshot = snapshot,
                    saveState = saveState,
                    compact = false,
                    onSelectPendingRun = onSelectPendingRun,
                    onSelectSpace = onSelectSaveSpace,
                    onSelectAction = onSelectSaveAction,
                    onSaveAsRetrospect = onSaveAsRetrospect,
                    onRetryLoadDestinations = onRetryLoadSaveDestinations,
                    onRetryActionsForSpace = onRetryLoadSaveActions,
                    onStartTracking = onStartTracking,
                    onOpenUsageAccessSettings = onOpenUsageAccessSettings,
                    onOpenDuospectApp = null
                )
            }

            else -> {
                PreRunSection(
                    hasUsageAccess = snapshot.hasUsageAccess,
                    onStartTracking = onStartTracking,
                    onOpenUsageAccessSettings = onOpenUsageAccessSettings
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun PreRunSection(
    hasUsageAccess: Boolean,
    onStartTracking: () -> Unit,
    onOpenUsageAccessSettings: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = DuospectColors.SurfaceElevated,
        border = BorderStroke(1.dp, DuospectColors.Hairline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.tracker_explanation_body),
                style = MaterialTheme.typography.bodyMedium,
                color = DuospectColors.TextPrimary
            )
            Text(
                text = stringResource(R.string.tracker_idle_note),
                style = MaterialTheme.typography.bodySmall,
                color = DuospectColors.TextSecondary
            )
        }
    }

    if (!hasUsageAccess) {
        TrackerUsageAccessCard(compact = false, onOpenUsageAccessSettings = onOpenUsageAccessSettings)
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
private fun ActiveTrackingSection(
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
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = snapshot.currentApp?.appName
                            ?: stringResource(R.string.tracking_paused),
                        style = MaterialTheme.typography.titleMedium,
                        color = DuospectColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (snapshot.currentApp != null && snapshot.currentApp.appName != snapshot.currentApp.appId) {
                        Text(
                            text = snapshot.currentApp.appId,
                            style = MaterialTheme.typography.bodySmall,
                            color = DuospectColors.TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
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
        TrackerUsageAccessCard(compact = false, onOpenUsageAccessSettings = onOpenUsageAccessSettings)
    }

    if (snapshot.currentRunTotals.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "This run",
                style = MaterialTheme.typography.labelMedium,
                color = DuospectColors.TextMuted
            )
            TrackerAppTotalsList(totals = snapshot.currentRunTotals, compact = false)
        }
    }

    Text(
        text = stringResource(R.string.tracker_idle_note),
        style = MaterialTheme.typography.bodySmall,
        color = DuospectColors.TextMuted
    )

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
