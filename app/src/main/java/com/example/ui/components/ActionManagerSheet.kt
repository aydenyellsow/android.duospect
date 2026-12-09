package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.ActionItem
import com.example.data.model.Space
import com.example.domain.ActionColorHelper
import com.example.domain.EntryValidator
import com.example.ui.ActionFormState
import com.example.ui.ActionManagerState
import com.example.ui.ActionManagerSubScreen
import com.example.ui.ActionsLoadState
import com.example.ui.theme.DuospectColors
import com.example.ui.theme.DuospectMotion
import com.example.ui.theme.rememberReducedMotionEnabled
import java.util.Locale

@Composable
fun ActionManagerOverlay(
    state: ActionManagerState,
    spaces: List<Space>,
    onClose: () -> Unit,
    onSelectSpace: (String) -> Unit,
    onRetryLoad: () -> Unit,
    onSearchChanged: (String) -> Unit,
    onOpenDetail: (ActionItem) -> Unit,
    onBackToList: () -> Unit,
    onOpenCreate: (String?) -> Unit,
    onOpenEdit: (ActionItem) -> Unit,
    onUpdateForm: ((ActionFormState) -> ActionFormState) -> Unit,
    onSubmitForm: () -> Unit,
    onDeleteConfirmed: (String) -> Unit,
    onOpenSpaceManager: () -> Unit
) {
    if (state !is ActionManagerState.Open) return

    val sub = state.subScreen
    BackHandler(enabled = true) {
        when (sub) {
            is ActionManagerSubScreen.List -> onClose()
            is ActionManagerSubScreen.Detail -> onBackToList()
            is ActionManagerSubScreen.Form -> onBackToList()
        }
    }

    val title = when (sub) {
        is ActionManagerSubScreen.List -> "Manage Actions"
        is ActionManagerSubScreen.Detail -> "Action Details"
        is ActionManagerSubScreen.Form -> if (sub.form.editingAction == null) "New Action" else "Edit Action"
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .testTag("action_manager_overlay"),
        color = DuospectColors.Background,
        contentColor = DuospectColors.TextPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
        ) {
            Spacer(modifier = Modifier.windowInsetsTopHeight(WindowInsets.statusBars))

            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        when (sub) {
                            is ActionManagerSubScreen.List -> onClose()
                            is ActionManagerSubScreen.Detail -> onBackToList()
                            is ActionManagerSubScreen.Form -> onBackToList()
                        }
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("action_manager_back_button")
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

                if (sub is ActionManagerSubScreen.List && spaces.isNotEmpty()) {
                    TextButton(
                        onClick = { onOpenCreate(state.selectedSpaceId) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("action_manager_new_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = DuospectColors.TextPrimary
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("New", color = DuospectColors.TextPrimary)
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
                        is ActionManagerSubScreen.List -> "list"
                        is ActionManagerSubScreen.Detail -> "detail_${target.action.id}"
                        is ActionManagerSubScreen.Form -> "form_${target.form.editingAction?.id ?: "new"}"
                    }
                },
                transitionSpec = {
                    val forward = targetState !is ActionManagerSubScreen.List
                    (fadeIn(tween(durationMs, easing = DuospectMotion.StandardEasing)) +
                        slideInHorizontally(tween(durationMs, easing = DuospectMotion.StandardEasing)) { w ->
                            if (forward) w / 8 else -w / 8
                        }) togetherWith
                        (fadeOut(tween(durationMs, easing = DuospectMotion.StandardEasing)) +
                            slideOutHorizontally(tween(durationMs, easing = DuospectMotion.StandardEasing)) { w ->
                                if (forward) -w / 8 else w / 8
                            })
                },
                label = "action_manager_subscreen"
            ) { targetSub ->
                when (targetSub) {
                    is ActionManagerSubScreen.List -> ActionManagerListContent(
                        state = state,
                        spaces = spaces,
                        onSelectSpace = onSelectSpace,
                        onRetryLoad = onRetryLoad,
                        onSearchChanged = onSearchChanged,
                        onOpenDetail = onOpenDetail,
                        onOpenCreate = { onOpenCreate(state.selectedSpaceId) },
                        onOpenSpaceManager = onOpenSpaceManager
                    )

                    is ActionManagerSubScreen.Detail -> ActionDetailContent(
                        detail = targetSub,
                        spaceName = spaces.firstOrNull { it.id == targetSub.action.space_id }?.name
                            ?: targetSub.action.space_id,
                        onEdit = { onOpenEdit(targetSub.action) },
                        onDeleteConfirmed = { onDeleteConfirmed(targetSub.action.id) }
                    )

                    is ActionManagerSubScreen.Form -> ActionFormContent(
                        form = targetSub.form,
                        spaces = spaces,
                        onUpdateForm = onUpdateForm,
                        onSubmit = onSubmitForm,
                        onCancel = onBackToList
                    )
                }
            }
        }
    }
}

@Composable
private fun ActionManagerListContent(
    state: ActionManagerState.Open,
    spaces: List<Space>,
    onSelectSpace: (String) -> Unit,
    onRetryLoad: () -> Unit,
    onSearchChanged: (String) -> Unit,
    onOpenDetail: (ActionItem) -> Unit,
    onOpenCreate: () -> Unit,
    onOpenSpaceManager: () -> Unit
) {
    if (spaces.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = DuospectColors.Surface,
                border = BorderStroke(1.dp, DuospectColors.BorderMuted)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "No spaces available",
                        style = MaterialTheme.typography.titleMedium,
                        color = DuospectColors.TextPrimary
                    )
                    Text(
                        text = "Create or join a space before managing actions.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = DuospectColors.TextSecondary
                    )
                    Button(
                        onClick = onOpenSpaceManager,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = DuospectColors.PrimaryFill,
                            contentColor = DuospectColors.OnPrimaryFill
                        ),
                        modifier = Modifier.height(48.dp)
                    ) {
                        Text("Manage spaces")
                    }
                }
            }
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Compact Space selector
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Space",
                style = MaterialTheme.typography.labelMedium,
                color = DuospectColors.TextSecondary
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                spaces.forEach { space ->
                    val selected = state.selectedSpaceId == space.id
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectSpace(space.id) },
                        label = { Text(space.name) },
                        modifier = Modifier.testTag("action_manager_space_${space.id}"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = DuospectColors.PrimaryFill,
                            selectedLabelColor = DuospectColors.OnPrimaryFill,
                            containerColor = DuospectColors.SurfaceElevated,
                            labelColor = DuospectColors.TextSecondary
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = selected,
                            borderColor = DuospectColors.BorderMuted,
                            selectedBorderColor = DuospectColors.PrimaryFill
                        )
                    )
                }
            }
        }

        // Search input
        OutlinedTextField(
            value = state.searchQuery,
            onValueChange = onSearchChanged,
            singleLine = true,
            label = { Text("Search actions") },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = null,
                    tint = DuospectColors.TextMuted
                )
            },
            trailingIcon = if (state.searchQuery.isNotEmpty()) {
                {
                    IconButton(onClick = { onSearchChanged("") }) {
                        Icon(
                            imageVector = Icons.Outlined.Clear,
                            contentDescription = "Clear search",
                            tint = DuospectColors.TextSecondary
                        )
                    }
                }
            } else {
                null
            },
            colors = actionFieldColors(),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("action_manager_search_input")
        )

        when (val loadState = state.actionsState) {
            ActionsLoadState.Idle, ActionsLoadState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = DuospectColors.TextSecondary)
                }
            }

            is ActionsLoadState.Error -> {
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
                            text = loadState.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = DuospectColors.ErrorText,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onRetryLoad) {
                            Text("Retry", color = DuospectColors.TextPrimary)
                        }
                    }
                }
            }

            is ActionsLoadState.Loaded -> {
                val query = state.searchQuery.trim().lowercase(Locale.getDefault())
                val filtered = remember(loadState.actions, query) {
                    if (query.isEmpty()) {
                        loadState.actions
                    } else {
                        loadState.actions.filter {
                            it.name.lowercase(Locale.getDefault()).contains(query) ||
                                (it.unit?.lowercase(Locale.getDefault())?.contains(query) == true)
                        }
                    }
                }

                if (loadState.actions.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = DuospectColors.Surface,
                        border = BorderStroke(1.dp, DuospectColors.BorderMuted),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("action_manager_empty_space")
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "No actions in this space yet",
                                style = MaterialTheme.typography.titleSmall,
                                color = DuospectColors.TextPrimary
                            )
                            Text(
                                text = "Create an action such as Running, Cycling, or Journal to categorize entries.",
                                style = MaterialTheme.typography.bodySmall,
                                color = DuospectColors.TextSecondary
                            )
                            OutlinedButton(
                                onClick = onOpenCreate,
                                modifier = Modifier.height(48.dp),
                                border = BorderStroke(1.dp, DuospectColors.BorderStrong)
                            ) {
                                Text("Create action", color = DuospectColors.TextPrimary)
                            }
                        }
                    }
                } else if (filtered.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = DuospectColors.Surface,
                        border = BorderStroke(1.dp, DuospectColors.Hairline),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("action_manager_no_matches")
                    ) {
                        Text(
                            text = "No actions matching \"${state.searchQuery.trim()}\".",
                            style = MaterialTheme.typography.bodyMedium,
                            color = DuospectColors.TextSecondary,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(filtered, key = { it.id }) { action ->
                            val actionColor = ActionColorHelper.resolveActionColor(action)
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = DuospectColors.SurfaceElevated,
                                border = BorderStroke(1.dp, DuospectColors.Hairline),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 52.dp)
                                    .clickable { onOpenDetail(action) }
                                    .testTag("action_manager_item_${action.id}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    ActionColorDot(
                                        color = actionColor,
                                        modifier = Modifier.testTag("action_swatch_${action.id}")
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = action.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = DuospectColors.TextPrimary
                                        )
                                        if (action.action_md.isNotBlank()) {
                                            Text(
                                                text = action.action_md.lineSequence().firstOrNull().orEmpty(),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = DuospectColors.TextMuted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    if (!action.unit.isNullOrBlank()) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = DuospectColors.Surface,
                                            border = BorderStroke(1.dp, DuospectColors.BorderMuted)
                                        ) {
                                            Text(
                                                text = action.unit,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = DuospectColors.TextSecondary,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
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
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ActionDetailContent(
    detail: ActionManagerSubScreen.Detail,
    spaceName: String,
    onEdit: () -> Unit,
    onDeleteConfirmed: () -> Unit
) {
    val action = detail.action
    val colorHex = ActionColorHelper.extractColorHex(action.metadata)
    val parsedColor = ActionColorHelper.parseComposeColor(colorHex)
    var showDeleteConfirm by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ActionColorDot(color = parsedColor, sizeDp = 16)
            Text(
                text = action.name,
                style = MaterialTheme.typography.headlineSmall,
                color = DuospectColors.TextPrimary,
                modifier = Modifier.weight(1f)
            )
        }

        Surface(
            shape = RoundedCornerShape(10.dp),
            color = DuospectColors.SurfaceElevated,
            border = BorderStroke(1.dp, DuospectColors.Hairline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ActionDetailRow("Space", spaceName)
                ActionDetailRow("Unit", action.unit?.takeIf { it.isNotBlank() } ?: "None")
                ActionDetailRow("Color", colorHex ?: "Default monochrome")
            }
        }

        if (action.action_md.isNotBlank()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Markdown description (action_md)",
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
                        text = action.action_md,
                        style = MaterialTheme.typography.bodyMedium,
                        color = DuospectColors.TextPrimary,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }

        if (action.metadata.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Metadata",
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
                        text = action.metadata.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = DuospectColors.TextSecondary,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }

        if (!detail.deleteError.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = DuospectColors.ErrorSurface,
                border = BorderStroke(1.dp, DuospectColors.ErrorBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("action_delete_error")
            ) {
                Text(
                    text = detail.deleteError,
                    style = MaterialTheme.typography.bodySmall,
                    color = DuospectColors.ErrorText,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onEdit,
                enabled = !detail.isDeleting,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("action_detail_edit_button"),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = DuospectColors.PrimaryFill,
                    contentColor = DuospectColors.OnPrimaryFill
                )
            ) {
                Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Edit")
            }

            OutlinedButton(
                onClick = { showDeleteConfirm = true },
                enabled = !detail.isDeleting,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("action_detail_delete_button"),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, DuospectColors.ErrorBorder),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = DuospectColors.ErrorText)
            ) {
                if (detail.isDeleting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = DuospectColors.ErrorText
                    )
                } else {
                    Icon(
                        Icons.Outlined.DeleteOutline,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Delete")
                }
            }
        }
    }

    if (showDeleteConfirm) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showDeleteConfirm = false },
            sheetState = sheetState,
            containerColor = DuospectColors.Surface,
            contentColor = DuospectColors.TextPrimary
        ) {
            BackHandler(enabled = true) { showDeleteConfirm = false }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
                    .testTag("delete_action_confirm_sheet"),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = "Delete action?",
                    style = MaterialTheme.typography.titleLarge,
                    color = DuospectColors.TextPrimary
                )
                Text(
                    text = "Delete \"${action.name}\"? Actions with linked entries cannot be deleted.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = DuospectColors.TextSecondary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { showDeleteConfirm = false },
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
                            showDeleteConfirm = false
                            onDeleteConfirmed()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("confirm_delete_action_button"),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = DuospectColors.ErrorSurface,
                            contentColor = DuospectColors.ErrorText
                        ),
                        border = BorderStroke(1.dp, DuospectColors.ErrorBorder)
                    ) {
                        Text("Delete")
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActionFormContent(
    form: ActionFormState,
    spaces: List<Space>,
    onUpdateForm: ((ActionFormState) -> ActionFormState) -> Unit,
    onSubmit: () -> Unit,
    onCancel: () -> Unit
) {
    val isEdit = form.editingAction != null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (!form.submitError.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = DuospectColors.ErrorSurface,
                border = BorderStroke(1.dp, DuospectColors.ErrorBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("action_form_submit_error")
            ) {
                Text(
                    text = form.submitError,
                    style = MaterialTheme.typography.bodySmall,
                    color = DuospectColors.ErrorText,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        // 1. Required Space first
        if (isEdit) {
            val spaceName = spaces.firstOrNull { it.id == form.editingAction?.space_id }?.name
                ?: form.editingAction?.space_id.orEmpty()
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = DuospectColors.SurfaceElevated,
                border = BorderStroke(1.dp, DuospectColors.Hairline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    ActionDetailRow("Space", spaceName)
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Space (required)",
                    style = MaterialTheme.typography.labelMedium,
                    color = DuospectColors.TextSecondary
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    spaces.forEach { space ->
                        val selected = form.selectedSpaceId == space.id
                        FilterChip(
                            selected = selected,
                            onClick = {
                                onUpdateForm {
                                    val errs = it.fieldErrors.toMutableMap().apply { remove("space") }
                                    it.copy(selectedSpaceId = space.id, fieldErrors = errs)
                                }
                            },
                            enabled = !form.isSubmitting,
                            label = { Text(space.name) },
                            modifier = Modifier.testTag("action_form_space_${space.id}"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = DuospectColors.PrimaryFill,
                                selectedLabelColor = DuospectColors.OnPrimaryFill,
                                containerColor = DuospectColors.SurfaceElevated,
                                labelColor = DuospectColors.TextSecondary
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                borderColor = DuospectColors.BorderMuted,
                                selectedBorderColor = DuospectColors.PrimaryFill
                            )
                        )
                    }
                }
                form.fieldErrors["space"]?.let { err ->
                    Text(err, style = MaterialTheme.typography.bodySmall, color = DuospectColors.ErrorText)
                }
            }
        }

        // 2. Required Name
        OutlinedTextField(
            value = form.nameText,
            onValueChange = { value ->
                onUpdateForm {
                    val errs = it.fieldErrors.toMutableMap().apply { remove("name") }
                    it.copy(nameText = value, fieldErrors = errs, submitError = null)
                }
            },
            enabled = !form.isSubmitting,
            label = { Text("Name (required)") },
            singleLine = true,
            isError = form.fieldErrors.containsKey("name"),
            supportingText = form.fieldErrors["name"]?.let { { Text(it) } },
            colors = actionFieldColors(),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("action_form_name_input")
        )

        // 3. Optional Unit
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(
                value = form.unitText,
                onValueChange = { value ->
                    onUpdateForm {
                        val errs = it.fieldErrors.toMutableMap().apply { remove("unit") }
                        it.copy(unitText = value, fieldErrors = errs, submitError = null)
                    }
                },
                enabled = !form.isSubmitting,
                label = { Text("Unit (optional, e.g. km, min)") },
                singleLine = true,
                isError = form.fieldErrors.containsKey("unit"),
                supportingText = form.fieldErrors["unit"]?.let { { Text(it) } },
                colors = actionFieldColors(),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("action_form_unit_input")
            )
            val origUnit = form.editingAction?.unit.orEmpty()
            if (isEdit && form.fieldErrors.containsKey("unit") && form.unitText != origUnit) {
                TextButton(
                    onClick = {
                        onUpdateForm {
                            val errs = it.fieldErrors.toMutableMap().apply { remove("unit") }
                            it.copy(unitText = origUnit, fieldErrors = errs, submitError = null)
                        }
                    },
                    modifier = Modifier.testTag("revert_unit_button")
                ) {
                    Text("Revert unit to \"${origUnit.ifEmpty { "None" }}\"", color = DuospectColors.TextPrimary)
                }
            }
        }

        // 4. Optional Color picker (swatch picker, hex input, preview, Clear color)
        val previewHex = ActionColorHelper.normalizeHexInput(form.colorHexInput)
        val previewColor = ActionColorHelper.parseComposeColor(previewHex)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("action_color_section"),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Color (optional)",
                    style = MaterialTheme.typography.labelMedium,
                    color = DuospectColors.TextSecondary
                )
                if (form.colorHexInput.isNotBlank()) {
                    TextButton(
                        onClick = {
                            onUpdateForm {
                                val errs = it.fieldErrors.toMutableMap().apply { remove("color") }
                                it.copy(
                                    colorHexInput = "",
                                    colorTouched = true,
                                    fieldErrors = errs
                                )
                            }
                        },
                        enabled = !form.isSubmitting,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("action_clear_color_button")
                    ) {
                        Text("Clear color", color = DuospectColors.TextSecondary)
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ActionColorHelper.PRESET_SWATCHES.forEach { hex ->
                    val swatchColor = ActionColorHelper.parseComposeColor(hex) ?: DuospectColors.BorderMuted
                    val isSelected = previewHex.equals(hex, ignoreCase = true)
                    val checkTint = if (swatchColor.luminance() > 0.45f) Color(0xFF09090B) else Color.White
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(swatchColor)
                            .border(
                                width = if (isSelected) 2.5.dp else 1.dp,
                                color = if (isSelected) Color.White else DuospectColors.BorderMuted,
                                shape = CircleShape
                            )
                            .clickable(enabled = !form.isSubmitting) {
                                onUpdateForm {
                                    val errs = it.fieldErrors.toMutableMap().apply { remove("color") }
                                    it.copy(
                                        colorHexInput = hex,
                                        colorTouched = true,
                                        fieldErrors = errs
                                    )
                                }
                            }
                            .testTag("color_swatch_$hex"),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = "Selected $hex",
                                tint = checkTint,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = form.colorHexInput,
                onValueChange = { value ->
                    onUpdateForm {
                        val errs = it.fieldErrors.toMutableMap().apply { remove("color") }
                        it.copy(
                            colorHexInput = value,
                            colorTouched = true,
                            fieldErrors = errs
                        )
                    }
                },
                enabled = !form.isSubmitting,
                label = { Text("Hex color (e.g. #64A8FF)") },
                placeholder = { Text("#64A8FF") },
                singleLine = true,
                isError = form.fieldErrors.containsKey("color"),
                supportingText = form.fieldErrors["color"]?.let { { Text(it) } },
                colors = actionFieldColors(),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("action_color_hex_input")
            )

            // Live timeline block preview
            val palette = ActionColorHelper.computeCardPalette(previewColor, isProspect = false)
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = palette.fillColor,
                border = BorderStroke(1.dp, palette.borderColor),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("action_color_preview")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (palette.accentBarColor != null) {
                        Box(
                            modifier = Modifier
                                .width(4.dp)
                                .height(42.dp)
                                .background(palette.accentBarColor)
                        )
                    }
                    Text(
                        text = buildString {
                            append(form.nameText.trim().ifEmpty { "Entry preview" })
                            val u = form.unitText.trim()
                            if (u.isNotEmpty()) append(" · 1 $u")
                            if (previewHex != null) append(" ($previewHex)") else append(" (Monochrome)")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.titleColor,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }
            }
        }

        // 5. Expandable Advanced options (action_md + additional metadata)
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = DuospectColors.SurfaceElevated,
            border = BorderStroke(1.dp, DuospectColors.Hairline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable {
                            onUpdateForm { it.copy(advancedExpanded = !it.advancedExpanded) }
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .testTag("action_form_advanced_toggle"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Advanced options",
                        style = MaterialTheme.typography.titleSmall,
                        color = DuospectColors.TextSecondary
                    )
                    Icon(
                        imageVector = if (form.advancedExpanded) {
                            Icons.Default.KeyboardArrowUp
                        } else {
                            Icons.Default.KeyboardArrowDown
                        },
                        contentDescription = null,
                        tint = DuospectColors.TextSecondary
                    )
                }

                AnimatedVisibility(visible = form.advancedExpanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        HorizontalDivider(color = DuospectColors.Hairline)

                        OutlinedTextField(
                            value = form.actionMdText,
                            onValueChange = { value ->
                                onUpdateForm {
                                    val errs = it.fieldErrors.toMutableMap().apply { remove("action_md") }
                                    it.copy(actionMdText = value, fieldErrors = errs)
                                }
                            },
                            enabled = !form.isSubmitting,
                            label = { Text("Markdown description (action_md)") },
                            minLines = 3,
                            maxLines = 6,
                            isError = form.fieldErrors.containsKey("action_md"),
                            supportingText = form.fieldErrors["action_md"]?.let { { Text(it) } },
                            colors = actionFieldColors(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("action_form_md_input")
                        )

                        val liveMeta = remember(form.additionalMetadataText) {
                            EntryValidator.parseAndValidateMetadata(form.additionalMetadataText)
                        }
                        val metaErr = form.fieldErrors["metadata"]
                            ?: (liveMeta as? EntryValidator.MetadataValidation.Invalid)?.message

                        OutlinedTextField(
                            value = form.additionalMetadataText,
                            onValueChange = { value ->
                                onUpdateForm {
                                    val errs = it.fieldErrors.toMutableMap().apply { remove("metadata") }
                                    it.copy(additionalMetadataText = value, fieldErrors = errs)
                                }
                            },
                            enabled = !form.isSubmitting,
                            label = { Text("Additional metadata (JSON object)") },
                            placeholder = { Text("{\"target_km\": 10}") },
                            textStyle = MaterialTheme.typography.labelSmall,
                            minLines = 2,
                            maxLines = 5,
                            isError = metaErr != null,
                            supportingText = metaErr?.let { { Text(it) } },
                            colors = actionFieldColors(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("action_form_metadata_input")
                        )
                    }
                }
            }
        }

        // Submit / Cancel row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onCancel,
                enabled = !form.isSubmitting,
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
                    .testTag("action_form_cancel_button"),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, DuospectColors.BorderMuted),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = DuospectColors.TextSecondary)
            ) {
                Text("Cancel")
            }

            Button(
                onClick = onSubmit,
                enabled = !form.isSubmitting,
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
                    .testTag("action_form_save_button"),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = DuospectColors.PrimaryFill,
                    contentColor = DuospectColors.OnPrimaryFill,
                    disabledContainerColor = DuospectColors.SurfaceHover,
                    disabledContentColor = DuospectColors.TextMuted
                )
            ) {
                if (form.isSubmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = DuospectColors.TextSecondary
                    )
                } else {
                    Text(if (isEdit) "Save action" else "Create action")
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
fun ActionColorDot(
    color: Color?,
    sizeDp: Int = 12,
    modifier: Modifier = Modifier
) {
    val dotColor = color ?: DuospectColors.BorderStrong
    val borderColor = if (color == null) DuospectColors.BorderMuted else Color.White.copy(alpha = 0.25f)
    Box(
        modifier = modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(if (color == null) Color.Transparent else dotColor)
            .border(1.dp, borderColor, CircleShape)
    )
}

@Composable
private fun ActionDetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = DuospectColors.TextMuted
        )
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = DuospectColors.TextPrimary
        )
    }
}

@Composable
private fun actionFieldColors() = OutlinedTextFieldDefaults.colors(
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
