package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ExitToApp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.GroupAdd
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.Space
import com.example.domain.SpaceColorHelper
import com.example.ui.SpaceDialogState
import com.example.ui.SpaceManagerState
import com.example.ui.SpaceManagerSubScreen
import com.example.ui.SpaceMembersLoadState
import com.example.ui.theme.DuospectColors
import com.example.ui.theme.DuospectMotion
import com.example.ui.theme.rememberReducedMotionEnabled

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpaceManagerOverlay(
    state: SpaceManagerState,
    spaces: List<Space>,
    currentUserId: String?,
    onClose: () -> Unit,
    onRefreshSpaces: () -> Unit,
    onOpenDetail: (Space) -> Unit,
    onRetryDetail: () -> Unit,
    onBackToList: () -> Unit,
    onOpenCreateDialog: () -> Unit,
    onOpenJoinDialog: () -> Unit,
    onDismissDialog: () -> Unit,
    onUpdateCreateName: (String) -> Unit,
    onSubmitCreateSpace: () -> Unit,
    onUpdateJoinCode: (String) -> Unit,
    onSubmitJoinSpace: () -> Unit,
    onOpenEdit: (Space) -> Unit,
    onUpdateEditForm: ((SpaceManagerSubScreen.Edit) -> SpaceManagerSubScreen.Edit) -> Unit,
    onCancelEdit: () -> Unit,
    onSubmitEdit: () -> Unit,
    onLeaveSpaceConfirmed: (String) -> Unit,
    onOpenActionsForSpace: (String) -> Unit
) {
    if (state !is SpaceManagerState.Open) return

    val sub = state.subScreen
    val hasInputDialog = state.dialog !is SpaceDialogState.None
    BackHandler(enabled = true) {
        if (hasInputDialog) {
            onDismissDialog()
        } else {
            when (sub) {
                is SpaceManagerSubScreen.List -> onClose()
                is SpaceManagerSubScreen.Detail -> onBackToList()
                is SpaceManagerSubScreen.Edit -> onCancelEdit()
            }
        }
    }

    val title = when (sub) {
        is SpaceManagerSubScreen.List -> "Manage Spaces"
        is SpaceManagerSubScreen.Detail -> sub.space.name
        is SpaceManagerSubScreen.Edit -> "Edit Space"
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .testTag("space_manager_overlay"),
        color = DuospectColors.Background,
        contentColor = DuospectColors.TextPrimary
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
            ) {
                Spacer(modifier = Modifier.windowInsetsTopHeight(WindowInsets.statusBars))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = {
                            when (sub) {
                                is SpaceManagerSubScreen.List -> onClose()
                                is SpaceManagerSubScreen.Detail -> onBackToList()
                                is SpaceManagerSubScreen.Edit -> onCancelEdit()
                            }
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("space_manager_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = DuospectColors.TextPrimary
                        )
                    }

                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        color = DuospectColors.TextPrimary,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (sub is SpaceManagerSubScreen.List) {
                        IconButton(
                            onClick = onRefreshSpaces,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("space_manager_refresh_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = "Refresh spaces",
                                tint = DuospectColors.TextSecondary
                            )
                        }
                    }
                }

                HorizontalDivider(color = DuospectColors.Hairline)

                val reducedMotion = rememberReducedMotionEnabled()
                val durationMs = DuospectMotion.effectiveDurationMs(DuospectMotion.OVERLAY_DURATION_MS, reducedMotion)
                AnimatedContent(
                    targetState = sub,
                    contentKey = { target ->
                        when (target) {
                            is SpaceManagerSubScreen.List -> "list"
                            is SpaceManagerSubScreen.Detail -> "detail_${target.space.id}"
                            is SpaceManagerSubScreen.Edit -> "edit_${target.space.id}"
                        }
                    },
                    transitionSpec = {
                        val forward = targetState !is SpaceManagerSubScreen.List
                        (fadeIn(tween(durationMs, easing = DuospectMotion.StandardEasing)) +
                            slideInHorizontally(tween(durationMs, easing = DuospectMotion.StandardEasing)) { w ->
                                if (forward) w / 8 else -w / 8
                            }) togetherWith
                            (fadeOut(tween(durationMs, easing = DuospectMotion.StandardEasing)) +
                                slideOutHorizontally(tween(durationMs, easing = DuospectMotion.StandardEasing)) { w ->
                                    if (forward) -w / 8 else w / 8
                                })
                    },
                    label = "space_manager_subscreen"
                ) { targetSub ->
                    when (targetSub) {
                        is SpaceManagerSubScreen.List -> SpaceListContent(
                            state = state,
                            spaces = spaces,
                            onOpenDetail = onOpenDetail,
                            onOpenCreateDialog = onOpenCreateDialog,
                            onOpenJoinDialog = onOpenJoinDialog,
                            onRefreshSpaces = onRefreshSpaces
                        )

                        is SpaceManagerSubScreen.Detail -> SpaceDetailContent(
                            detail = targetSub,
                            currentUserId = currentUserId,
                            onRetryDetail = onRetryDetail,
                            onEditClick = { onOpenEdit(targetSub.space) },
                            onManageActionsClick = { onOpenActionsForSpace(targetSub.space.id) },
                            onLeaveSpaceConfirmed = { onLeaveSpaceConfirmed(targetSub.space.id) }
                        )

                        is SpaceManagerSubScreen.Edit -> SpaceEditContent(
                            edit = targetSub,
                            onUpdateEdit = onUpdateEditForm,
                            onCancel = onCancelEdit,
                            onSubmit = onSubmitEdit
                        )
                    }
                }
            }

            when (val dlg = state.dialog) {
                SpaceDialogState.None -> Unit
                is SpaceDialogState.Create -> {
                    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                    ModalBottomSheet(
                        onDismissRequest = { if (!dlg.isSubmitting) onDismissDialog() },
                        sheetState = sheetState,
                        containerColor = DuospectColors.Surface,
                        contentColor = DuospectColors.TextPrimary
                    ) {
                        BackHandler(enabled = true) { if (!dlg.isSubmitting) onDismissDialog() }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .imePadding()
                                .navigationBarsPadding()
                                .padding(horizontal = 20.dp, vertical = 12.dp)
                                .testTag("create_space_dialog"),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "Create Space",
                                style = MaterialTheme.typography.titleLarge,
                                color = DuospectColors.TextPrimary
                            )
                            OutlinedTextField(
                                value = dlg.nameText,
                                onValueChange = onUpdateCreateName,
                                enabled = !dlg.isSubmitting,
                                label = { Text("Space name") },
                                placeholder = { Text("e.g. Life, Fitness, Shared") },
                                singleLine = true,
                                isError = dlg.error != null,
                                supportingText = dlg.error?.let { { Text(it) } },
                                colors = spaceFieldColors(),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("create_space_name_input")
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onDismissDialog,
                                    enabled = !dlg.isSubmitting,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, DuospectColors.BorderMuted),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = DuospectColors.TextSecondary)
                                ) {
                                    Text("Cancel")
                                }
                                Button(
                                    onClick = onSubmitCreateSpace,
                                    enabled = !dlg.isSubmitting,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("submit_create_space_button"),
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = DuospectColors.PrimaryFill,
                                        contentColor = DuospectColors.OnPrimaryFill
                                    )
                                ) {
                                    if (dlg.isSubmitting) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    } else {
                                        Text("Create")
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                    }
                }

                is SpaceDialogState.Join -> {
                    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                    ModalBottomSheet(
                        onDismissRequest = { if (!dlg.isSubmitting) onDismissDialog() },
                        sheetState = sheetState,
                        containerColor = DuospectColors.Surface,
                        contentColor = DuospectColors.TextPrimary
                    ) {
                        BackHandler(enabled = true) { if (!dlg.isSubmitting) onDismissDialog() }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .imePadding()
                                .navigationBarsPadding()
                                .padding(horizontal = 20.dp, vertical = 12.dp)
                                .testTag("join_space_dialog"),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "Join Space",
                                style = MaterialTheme.typography.titleLarge,
                                color = DuospectColors.TextPrimary
                            )
                            OutlinedTextField(
                                value = dlg.inviteCodeText,
                                onValueChange = onUpdateJoinCode,
                                enabled = !dlg.isSubmitting,
                                label = { Text("Invite code") },
                                placeholder = { Text("8 characters") },
                                singleLine = true,
                                isError = dlg.error != null,
                                supportingText = dlg.error?.let { { Text(it) } },
                                colors = spaceFieldColors(),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("join_space_code_input")
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onDismissDialog,
                                    enabled = !dlg.isSubmitting,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, DuospectColors.BorderMuted),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = DuospectColors.TextSecondary)
                                ) {
                                    Text("Cancel")
                                }
                                Button(
                                    onClick = onSubmitJoinSpace,
                                    enabled = !dlg.isSubmitting,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("submit_join_space_button"),
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = DuospectColors.PrimaryFill,
                                        contentColor = DuospectColors.OnPrimaryFill
                                    )
                                ) {
                                    if (dlg.isSubmitting) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    } else {
                                        Text("Join")
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SpaceListContent(
    state: SpaceManagerState.Open,
    spaces: List<Space>,
    onOpenDetail: (Space) -> Unit,
    onOpenCreateDialog: () -> Unit,
    onOpenJoinDialog: () -> Unit,
    onRefreshSpaces: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onOpenCreateDialog,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("create_space_button"),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = DuospectColors.PrimaryFill,
                    contentColor = DuospectColors.OnPrimaryFill
                )
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Create space")
            }

            OutlinedButton(
                onClick = onOpenJoinDialog,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("join_space_button"),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, DuospectColors.BorderStrong),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = DuospectColors.TextPrimary)
            ) {
                Icon(Icons.Outlined.GroupAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Join space")
            }
        }

        if (!state.loadError.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = DuospectColors.ErrorSurface,
                border = BorderStroke(1.dp, DuospectColors.ErrorBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = state.loadError,
                        style = MaterialTheme.typography.bodySmall,
                        color = DuospectColors.ErrorText,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onRefreshSpaces) {
                        Text("Retry", color = DuospectColors.TextPrimary)
                    }
                }
            }
        }

        if (state.isLoadingSpaces && spaces.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = DuospectColors.TextSecondary)
            }
        } else if (spaces.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = DuospectColors.Surface,
                border = BorderStroke(1.dp, DuospectColors.BorderMuted),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("space_manager_empty")
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "No spaces yet",
                        style = MaterialTheme.typography.titleSmall,
                        color = DuospectColors.TextPrimary
                    )
                    Text(
                        text = "Create a personal space or join an existing space with an 8-character invite code.",
                        style = MaterialTheme.typography.bodySmall,
                        color = DuospectColors.TextSecondary
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(spaces, key = { it.id }) { space ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = DuospectColors.SurfaceElevated,
                        border = BorderStroke(1.dp, DuospectColors.Hairline),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 56.dp)
                            .clickable { onOpenDetail(space) }
                            .testTag("space_manager_item_${space.id}")
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = space.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = DuospectColors.TextPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                if (!space.invite_code.isNullOrBlank()) {
                                    Text(
                                        text = space.invite_code,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = DuospectColors.TextMuted
                                    )
                                }
                            }
                            if (space.space_md.isNotBlank()) {
                                Text(
                                    text = space.space_md.lineSequence().firstOrNull().orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = DuospectColors.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SpaceDetailContent(
    detail: SpaceManagerSubScreen.Detail,
    currentUserId: String?,
    onRetryDetail: () -> Unit,
    onEditClick: () -> Unit,
    onManageActionsClick: () -> Unit,
    onLeaveSpaceConfirmed: () -> Unit
) {
    val space = detail.space
    val clipboard = LocalClipboardManager.current
    var copiedInvite by remember(space.id) { mutableStateOf(false) }
    var showLeaveConfirm by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (detail.isLoadingDetail) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(
                    text = "Refreshing space details…",
                    style = MaterialTheme.typography.bodySmall,
                    color = DuospectColors.TextSecondary
                )
            }
        }

        if (!detail.detailError.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = DuospectColors.ErrorSurface,
                border = BorderStroke(1.dp, DuospectColors.ErrorBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = detail.detailError,
                        style = MaterialTheme.typography.bodySmall,
                        color = DuospectColors.ErrorText,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onRetryDetail) {
                        Text("Retry", color = DuospectColors.TextPrimary)
                    }
                }
            }
        }

        // Invite Code Card (when permitted/present)
        if (!space.invite_code.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = DuospectColors.SurfaceElevated,
                border = BorderStroke(1.dp, DuospectColors.Hairline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "Invite code",
                            style = MaterialTheme.typography.labelMedium,
                            color = DuospectColors.TextMuted
                        )
                        Text(
                            text = space.invite_code,
                            style = MaterialTheme.typography.titleMedium,
                            color = DuospectColors.TextPrimary,
                            modifier = Modifier.testTag("space_invite_code_text")
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(space.invite_code))
                            copiedInvite = true
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("copy_invite_code_button"),
                        border = BorderStroke(1.dp, DuospectColors.BorderMuted)
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (copiedInvite) "Copied" else "Copy", color = DuospectColors.TextPrimary)
                    }
                }
            }
        }

        // space.md (exclusively for Space description/guidelines)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "Space guidelines (space_md)",
                style = MaterialTheme.typography.labelMedium,
                color = DuospectColors.TextMuted
            )
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = DuospectColors.Surface,
                border = BorderStroke(1.dp, DuospectColors.Hairline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = space.space_md.ifBlank { "No guidelines added yet." },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (space.space_md.isBlank()) DuospectColors.TextMuted else DuospectColors.TextPrimary,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        // Space colors summary from space.metadata.colors
        val palette = SpaceColorHelper.extractPalette(space.metadata)
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = DuospectColors.SurfaceElevated,
            border = BorderStroke(1.dp, DuospectColors.Hairline),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("space_detail_colors_card")
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Space colors",
                    style = MaterialTheme.typography.labelMedium,
                    color = DuospectColors.TextMuted
                )
                SpaceColorSummaryRow("Primary", palette.primaryHex, palette.primaryColor, "space_detail_color_primary")
                SpaceColorSummaryRow("Prospect", palette.prospectHex, palette.prospectColor, "space_detail_color_prospect")
                SpaceColorSummaryRow("Retrospect", palette.retrospectHex, palette.retrospectColor, "space_detail_color_retrospect")
            }
        }

        // Actions: Edit & Manage Actions
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onEditClick,
                enabled = !detail.isLeaving,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("edit_space_button"),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = DuospectColors.PrimaryFill,
                    contentColor = DuospectColors.OnPrimaryFill
                )
            ) {
                Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Edit space")
            }

            OutlinedButton(
                onClick = onManageActionsClick,
                enabled = !detail.isLeaving,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("space_manage_actions_button"),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, DuospectColors.BorderStrong)
            ) {
                Text("Actions", color = DuospectColors.TextPrimary)
            }
        }

        // Members section
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Members",
                style = MaterialTheme.typography.labelMedium,
                color = DuospectColors.TextMuted
            )
            when (val mState = detail.membersState) {
                SpaceMembersLoadState.Idle, SpaceMembersLoadState.Loading -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            text = "Loading members…",
                            style = MaterialTheme.typography.bodySmall,
                            color = DuospectColors.TextSecondary
                        )
                    }
                }

                is SpaceMembersLoadState.Error -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = DuospectColors.ErrorSurface,
                        border = BorderStroke(1.dp, DuospectColors.ErrorBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = mState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = DuospectColors.ErrorText,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onRetryDetail) {
                                Text("Retry", color = DuospectColors.TextPrimary)
                            }
                        }
                    }
                }

                is SpaceMembersLoadState.Loaded -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = DuospectColors.SurfaceElevated,
                        border = BorderStroke(1.dp, DuospectColors.Hairline),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("space_members_list")
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (mState.members.isEmpty()) {
                                Text(
                                    text = "No members listed.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = DuospectColors.TextMuted
                                )
                            } else {
                                mState.members.forEach { member ->
                                    val isMe = currentUserId != null && member.user_id == currentUserId
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = if (isMe) "${member.display_name} (You)" else member.display_name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = DuospectColors.TextPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (!detail.leaveError.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = DuospectColors.ErrorSurface,
                border = BorderStroke(1.dp, DuospectColors.ErrorBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("space_leave_error")
            ) {
                Text(
                    text = detail.leaveError,
                    style = MaterialTheme.typography.bodySmall,
                    color = DuospectColors.ErrorText,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        HorizontalDivider(color = DuospectColors.Hairline)

        // Leave Space (distinct from deletion; backend exposes leave_space only)
        OutlinedButton(
            onClick = { showLeaveConfirm = true },
            enabled = !detail.isLeaving,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("leave_space_button"),
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, DuospectColors.ErrorBorder),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = DuospectColors.ErrorText)
        ) {
            if (detail.isLeaving) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = DuospectColors.ErrorText
                )
            } else {
                Icon(Icons.AutoMirrored.Outlined.ExitToApp, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Leave space")
            }
        }
    }

    if (showLeaveConfirm) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showLeaveConfirm = false },
            sheetState = sheetState,
            containerColor = DuospectColors.Surface,
            contentColor = DuospectColors.TextPrimary
        ) {
            BackHandler(enabled = true) { showLeaveConfirm = false }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
                    .testTag("leave_space_confirm_sheet"),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = "Leave ${space.name}?",
                    style = MaterialTheme.typography.titleLarge,
                    color = DuospectColors.TextPrimary
                )
                Text(
                    text = "You will no longer see entries from ${space.name} on your timeline.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = DuospectColors.TextSecondary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { showLeaveConfirm = false },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, DuospectColors.BorderMuted),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = DuospectColors.TextPrimary)
                    ) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = {
                            showLeaveConfirm = false
                            onLeaveSpaceConfirmed()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("confirm_leave_space_button"),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = DuospectColors.ErrorSurface,
                            contentColor = DuospectColors.ErrorText
                        ),
                        border = BorderStroke(1.dp, DuospectColors.ErrorBorder)
                    ) {
                        Text("Leave space")
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun SpaceEditContent(
    edit: SpaceManagerSubScreen.Edit,
    onUpdateEdit: ((SpaceManagerSubScreen.Edit) -> SpaceManagerSubScreen.Edit) -> Unit,
    onCancel: () -> Unit,
    onSubmit: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
        if (!edit.submitError.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = DuospectColors.ErrorSurface,
                border = BorderStroke(1.dp, DuospectColors.ErrorBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("space_edit_error")
            ) {
                Text(
                    text = edit.submitError,
                    style = MaterialTheme.typography.bodySmall,
                    color = DuospectColors.ErrorText,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        OutlinedTextField(
            value = edit.nameText,
            onValueChange = { value ->
                onUpdateEdit {
                    val errs = it.fieldErrors.toMutableMap().apply { remove("name") }
                    it.copy(nameText = value, fieldErrors = errs, submitError = null)
                }
            },
            enabled = !edit.isSubmitting,
            label = { Text("Space name") },
            singleLine = true,
            isError = edit.fieldErrors.containsKey("name"),
            supportingText = edit.fieldErrors["name"]?.let { { Text(it) } },
            colors = spaceFieldColors(),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("edit_space_name_input")
        )

        OutlinedTextField(
            value = edit.spaceMdText,
            onValueChange = { value ->
                onUpdateEdit {
                    val errs = it.fieldErrors.toMutableMap().apply { remove("space_md") }
                    it.copy(spaceMdText = value, fieldErrors = errs, submitError = null)
                }
            },
            enabled = !edit.isSubmitting,
            label = { Text("Space guidelines (space_md)") },
            minLines = 4,
            maxLines = 10,
            isError = edit.fieldErrors.containsKey("space_md"),
            supportingText = edit.fieldErrors["space_md"]?.let { { Text(it) } },
            colors = spaceFieldColors(),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("edit_space_md_input")
        )

        val spaceTitlePreview = edit.nameText.trim().ifEmpty { edit.space.name }

        HexColorPickerSection(
            title = "Primary color (optional)",
            hexInput = edit.primaryColorHex,
            errorMessage = edit.fieldErrors["primary_color"],
            enabled = !edit.isSubmitting,
            previewTitle = "$spaceTitlePreview · Base",
            fallbackLabel = "Neutral",
            sectionTag = "space_color_section_primary",
            clearButtonTag = "space_clear_color_button_primary",
            swatchTagPrefix = "space_color_swatch_primary",
            hexInputTag = "space_color_hex_input_primary",
            previewTag = "space_color_preview_primary",
            fieldColors = spaceFieldColors(),
            onHexChanged = { value ->
                onUpdateEdit {
                    val errs = it.fieldErrors.toMutableMap().apply { remove("primary_color") }
                    it.copy(primaryColorHex = value, fieldErrors = errs, submitError = null)
                }
            },
            onClear = {
                onUpdateEdit {
                    val errs = it.fieldErrors.toMutableMap().apply { remove("primary_color") }
                    it.copy(primaryColorHex = "", fieldErrors = errs, submitError = null)
                }
            }
        )

        HexColorPickerSection(
            title = "Prospect color (optional)",
            hexInput = edit.prospectColorHex,
            errorMessage = edit.fieldErrors["prospect_color"],
            enabled = !edit.isSubmitting,
            previewTitle = "$spaceTitlePreview · Prospect",
            fallbackLabel = "Falls back to Primary / Neutral",
            sectionTag = "space_color_section_prospect",
            clearButtonTag = "space_clear_color_button_prospect",
            swatchTagPrefix = "space_color_swatch_prospect",
            hexInputTag = "space_color_hex_input_prospect",
            previewTag = "space_color_preview_prospect",
            fieldColors = spaceFieldColors(),
            onHexChanged = { value ->
                onUpdateEdit {
                    val errs = it.fieldErrors.toMutableMap().apply { remove("prospect_color") }
                    it.copy(prospectColorHex = value, fieldErrors = errs, submitError = null)
                }
            },
            onClear = {
                onUpdateEdit {
                    val errs = it.fieldErrors.toMutableMap().apply { remove("prospect_color") }
                    it.copy(prospectColorHex = "", fieldErrors = errs, submitError = null)
                }
            },
            isProspectPreview = true
        )

        HexColorPickerSection(
            title = "Retrospect color (optional)",
            hexInput = edit.retrospectColorHex,
            errorMessage = edit.fieldErrors["retrospect_color"],
            enabled = !edit.isSubmitting,
            previewTitle = "$spaceTitlePreview · Retrospect",
            fallbackLabel = "Falls back to Primary / Neutral",
            sectionTag = "space_color_section_retrospect",
            clearButtonTag = "space_clear_color_button_retrospect",
            swatchTagPrefix = "space_color_swatch_retrospect",
            hexInputTag = "space_color_hex_input_retrospect",
            previewTag = "space_color_preview_retrospect",
            fieldColors = spaceFieldColors(),
            onHexChanged = { value ->
                onUpdateEdit {
                    val errs = it.fieldErrors.toMutableMap().apply { remove("retrospect_color") }
                    it.copy(retrospectColorHex = value, fieldErrors = errs, submitError = null)
                }
            },
            onClear = {
                onUpdateEdit {
                    val errs = it.fieldErrors.toMutableMap().apply { remove("retrospect_color") }
                    it.copy(retrospectColorHex = "", fieldErrors = errs, submitError = null)
                }
            }
        )

        }

        HorizontalDivider(color = DuospectColors.Hairline)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onCancel,
                enabled = !edit.isSubmitting,
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, DuospectColors.BorderMuted),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = DuospectColors.TextSecondary)
            ) {
                Text("Cancel")
            }

            Button(
                onClick = onSubmit,
                enabled = !edit.isSubmitting,
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
                    .testTag("save_space_button"),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = DuospectColors.PrimaryFill,
                    contentColor = DuospectColors.OnPrimaryFill
                )
            ) {
                if (edit.isSubmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = DuospectColors.TextSecondary
                    )
                } else {
                    Text("Save space")
                }
            }
        }
    }
}

@Composable
private fun SpaceColorSummaryRow(
    label: String,
    hex: String?,
    color: Color?,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = DuospectColors.TextSecondary
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ActionColorDot(color = color, sizeDp = 12)
            Text(
                text = hex ?: "Default",
                style = MaterialTheme.typography.bodySmall,
                color = if (hex != null) DuospectColors.TextPrimary else DuospectColors.TextMuted
            )
        }
    }
}

@Composable
private fun spaceFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = DuospectColors.TextPrimary,
    unfocusedTextColor = DuospectColors.TextPrimary,
    disabledTextColor = DuospectColors.TextMuted,
    focusedBorderColor = DuospectColors.BorderContrast,
    unfocusedBorderColor = DuospectColors.BorderMuted,
    errorBorderColor = DuospectColors.ErrorText,
    focusedLabelColor = DuospectColors.TextPrimary,
    unfocusedLabelColor = DuospectColors.TextSecondary,
    errorLabelColor = DuospectColors.ErrorText,
    cursorColor = DuospectColors.TextPrimary
)
