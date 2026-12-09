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
import com.example.domain.tracker.AppUsageTotal
import com.example.domain.tracker.SessionReview
import com.example.domain.tracker.TrackerDurationFormatter
import com.example.domain.tracker.TrackerLiveSnapshot
import com.example.ui.theme.DuospectColors
import com.example.ui.theme.JetBrainsMonoFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivityTrackerSheet(
    snapshot: TrackerLiveSnapshot,
    onDismiss: () -> Unit,
    onStartTracking: () -> Unit,
    onFinishSession: () -> Unit,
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
            onDismiss = onDismiss,
            onStartTracking = onStartTracking,
            onFinishSession = onFinishSession,
            onOpenUsageAccessSettings = onOpenUsageAccessSettings
        )
    }
}

@Composable
fun ActivityTrackerSheetContent(
    snapshot: TrackerLiveSnapshot,
    onDismiss: () -> Unit,
    onStartTracking: () -> Unit,
    onFinishSession: () -> Unit,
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

        when {
            snapshot.isTracking -> {
                ActiveTrackingSection(
                    snapshot = snapshot,
                    onFinishSession = onFinishSession,
                    onOpenUsageAccessSettings = onOpenUsageAccessSettings
                )
            }

            snapshot.lastCompletedRunReview != null -> {
                LastSessionReviewSection(
                    review = snapshot.lastCompletedRunReview,
                    hasUsageAccess = snapshot.hasUsageAccess,
                    onStartTracking = onStartTracking,
                    onOpenUsageAccessSettings = onOpenUsageAccessSettings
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
        UsageAccessPromptCard(onOpenUsageAccessSettings = onOpenUsageAccessSettings)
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
        UsageAccessPromptCard(onOpenUsageAccessSettings = onOpenUsageAccessSettings)
    }

    if (snapshot.currentRunTotals.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "This run",
                style = MaterialTheme.typography.labelMedium,
                color = DuospectColors.TextMuted
            )
            AppTotalsList(totals = snapshot.currentRunTotals)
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

@Composable
private fun LastSessionReviewSection(
    review: SessionReview,
    hasUsageAccess: Boolean,
    onStartTracking: () -> Unit,
    onOpenUsageAccessSettings: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("tracker_review_section"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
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
            if (review.totalDurationMs > 0L) {
                Text(
                    text = TrackerDurationFormatter.formatDuration(review.totalDurationMs),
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

        if (review.appTotals.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = DuospectColors.SurfaceElevated,
                border = BorderStroke(1.dp, DuospectColors.Hairline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = stringResource(R.string.no_foreground_time_recorded),
                    style = MaterialTheme.typography.bodyMedium,
                    color = DuospectColors.TextSecondary,
                    modifier = Modifier
                        .padding(14.dp)
                        .testTag("tracker_empty_review_text")
                )
            }
        } else {
            AppTotalsList(totals = review.appTotals)
        }

        HorizontalDivider(color = DuospectColors.Hairline)

        Text(
            text = stringResource(R.string.tracker_idle_note),
            style = MaterialTheme.typography.bodySmall,
            color = DuospectColors.TextMuted
        )

        if (!hasUsageAccess) {
            UsageAccessPromptCard(onOpenUsageAccessSettings = onOpenUsageAccessSettings)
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
                Text(text = stringResource(R.string.start_another_run))
            }
        }
    }
}

@Composable
private fun AppTotalsList(totals: List<AppUsageTotal>) {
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
                        .defaultMinSize(minHeight = 48.dp)
                        .padding(horizontal = 14.dp, vertical = 10.dp)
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
private fun UsageAccessPromptCard(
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
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.usage_access_needed_title),
                style = MaterialTheme.typography.titleSmall,
                color = DuospectColors.WarningText
            )
            Text(
                text = stringResource(R.string.usage_access_needed_body),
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
