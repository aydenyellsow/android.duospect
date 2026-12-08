package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.model.ActionItem
import com.example.data.model.EntryMode
import com.example.data.model.Space
import com.example.data.model.SpaceEntry
import com.example.domain.EntryValidator
import com.example.domain.TimelineEngine
import com.example.domain.TimelineRecord
import com.example.ui.ActionsLoadState
import com.example.ui.DuospectViewModel
import com.example.ui.EntryFormState
import com.example.ui.EntrySheetState
import com.example.ui.theme.DuospectColors
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val FULL_DATE_TIME_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("EEE, MMM d, yyyy · HH:mm:ss", Locale.getDefault())
private val DATE_BUTTON_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault())
private val TIME_BUTTON_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
private val CHOOSER_TIME_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EntryBottomSheets(
    sheetState: EntrySheetState,
    spaces: List<Space>,
    currentUserId: String?,
    zoneId: ZoneId,
    onDismiss: () -> Unit,
    onCandidateSelected: (SpaceEntry) -> Unit,
    onEditRequested: (SpaceEntry) -> Unit,
    onDeleteConfirmed: (String) -> Unit,
    onSpaceSelected: (String) -> Unit,
    onRetryActions: () -> Unit,
    onUpdateForm: ((EntryFormState) -> EntryFormState) -> Unit,
    onSubmitForm: () -> Unit
) {
    if (sheetState is EntrySheetState.Closed) return

    val modalSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = modalSheetState,
        containerColor = DuospectColors.Surface,
        contentColor = DuospectColors.TextPrimary
    ) {
        BackHandler(enabled = true) {
            onDismiss()
        }

        when (sheetState) {
            is EntrySheetState.CandidatePicker -> CandidatePickerSheetContent(
                picker = sheetState,
                zoneId = zoneId,
                onSelectEntry = onCandidateSelected
            )

            is EntrySheetState.Detail -> EntryDetailSheetContent(
                detail = sheetState,
                currentUserId = currentUserId,
                zoneId = zoneId,
                onEditClick = { onEditRequested(sheetState.spaceEntry) },
                onDeleteConfirmed = { onDeleteConfirmed(sheetState.spaceEntry.entry.id) }
            )

            is EntrySheetState.Form -> EntryFormSheetContent(
                form = sheetState.form,
                spaces = spaces,
                zoneId = zoneId,
                onSpaceSelected = onSpaceSelected,
                onRetryActions = onRetryActions,
                onUpdateForm = onUpdateForm,
                onSubmit = onSubmitForm,
                onCancel = onDismiss
            )

            EntrySheetState.Closed -> Unit
        }
    }
}

@Composable
private fun CandidatePickerSheetContent(
    picker: EntrySheetState.CandidatePicker,
    zoneId: ZoneId,
    onSelectEntry: (SpaceEntry) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .testTag("candidate_picker_sheet"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "Choose entry (${picker.candidates.size})",
            style = MaterialTheme.typography.titleLarge,
            color = DuospectColors.TextPrimary
        )
        Text(
            text = "Multiple entries matched this tap",
            style = MaterialTheme.typography.labelSmall,
            color = DuospectColors.TextSecondary
        )
        HorizontalDivider(color = DuospectColors.Hairline)

        picker.candidates.forEach { rec ->
            val entry = rec.spaceEntry.entry
            val title = entry.label?.takeIf { it.isNotBlank() } ?: entry.action_name ?: "Entry"
            val sZdt = ZonedDateTime.ofInstant(rec.startInstant, zoneId)
            val eZdt = ZonedDateTime.ofInstant(rec.endInstant, zoneId)
            val durationLabel = formatExactDuration(rec.startInstant, rec.endInstant)
            val timeLabel = when {
                rec.isZeroDuration -> "${sZdt.format(CHOOSER_TIME_FORMAT)} · $durationLabel"
                sZdt.toLocalDate() != eZdt.toLocalDate() ->
                    "${sZdt.format(DATE_BUTTON_FORMAT)} ${sZdt.format(CHOOSER_TIME_FORMAT)} – ${eZdt.format(DATE_BUTTON_FORMAT)} ${eZdt.format(CHOOSER_TIME_FORMAT)} · $durationLabel"
                else -> "${sZdt.format(CHOOSER_TIME_FORMAT)}–${eZdt.format(CHOOSER_TIME_FORMAT)} · $durationLabel"
            }
            val isProspect = entry.mode == EntryMode.PROSPECT

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (isProspect) DuospectColors.ProspectSurface else DuospectColors.RetrospectSurface,
                border = BorderStroke(
                    1.dp,
                    if (isProspect) DuospectColors.ProspectBorder else DuospectColors.RetrospectBorder
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .clickable { onSelectEntry(rec.spaceEntry) }
                    .testTag("candidate_item_${entry.id}")
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            color = DuospectColors.TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        ModeTag(mode = entry.mode)
                    }
                    Text(
                        text = "${rec.spaceEntry.spaceName} · $timeLabel",
                        style = MaterialTheme.typography.bodySmall,
                        color = DuospectColors.TextSecondary
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun EntryDetailSheetContent(
    detail: EntrySheetState.Detail,
    currentUserId: String?,
    zoneId: ZoneId,
    onEditClick: () -> Unit,
    onDeleteConfirmed: () -> Unit
) {
    val spaceEntry = detail.spaceEntry
    val entry = spaceEntry.entry
    val canDelete = currentUserId != null && entry.created_by == currentUserId
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val startZdt = remember(entry.start_time, zoneId) {
        val inst = TimelineEngine.parseInstantOrNull(entry.start_time) ?: Instant.now()
        ZonedDateTime.ofInstant(inst, zoneId)
    }
    val endZdt = remember(entry.end_time, zoneId) {
        val inst = TimelineEngine.parseInstantOrNull(entry.end_time) ?: Instant.now()
        ZonedDateTime.ofInstant(inst, zoneId)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = entry.label?.takeIf { it.isNotBlank() } ?: entry.action_name ?: "Entry",
                style = MaterialTheme.typography.titleLarge,
                color = DuospectColors.TextPrimary,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            ModeTag(mode = entry.mode)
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
                DetailRow("Space", spaceEntry.spaceName)
                DetailRow("Action", entry.action_name ?: entry.action_id)
                DetailRow(
                    "Value",
                    buildString {
                        append(DuospectViewModel.formatNumericValue(entry.value))
                        if (!entry.action_unit.isNullOrBlank()) {
                            append(" ")
                            append(entry.action_unit)
                        }
                    }
                )
                DetailRow("Start", startZdt.format(FULL_DATE_TIME_FORMAT))
                DetailRow("End", endZdt.format(FULL_DATE_TIME_FORMAT))
                DetailRow("Duration", formatExactDuration(startZdt.toInstant(), endZdt.toInstant()))
                DetailRow("Creator", entry.created_by_name ?: entry.created_by)
            }
        }

        if (!entry.entry_md.isNullOrBlank()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Notes",
                    style = MaterialTheme.typography.labelMedium,
                    color = DuospectColors.TextMuted
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = DuospectColors.Background,
                    border = BorderStroke(1.dp, DuospectColors.Hairline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = entry.entry_md,
                        style = MaterialTheme.typography.bodyMedium,
                        color = DuospectColors.TextPrimary,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }

        if (entry.metadata.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Metadata",
                    style = MaterialTheme.typography.labelMedium,
                    color = DuospectColors.TextMuted
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = DuospectColors.Background,
                    border = BorderStroke(1.dp, DuospectColors.Hairline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = entry.metadata.toString(),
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
                modifier = Modifier.fillMaxWidth()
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
                onClick = onEditClick,
                enabled = !detail.isDeleting,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("edit_entry_button"),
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

            if (canDelete) {
                OutlinedButton(
                    onClick = { showDeleteConfirm = true },
                    enabled = !detail.isDeleting,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("delete_entry_button"),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, DuospectColors.ErrorBorder),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = DuospectColors.ErrorText
                    )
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
        Spacer(modifier = Modifier.height(12.dp))
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = DuospectColors.SurfaceElevated,
            titleContentColor = DuospectColors.TextPrimary,
            textContentColor = DuospectColors.TextSecondary,
            title = { Text("Delete entry?") },
            text = { Text("This removes the entry permanently from ${spaceEntry.spaceName}.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDeleteConfirmed()
                    },
                    modifier = Modifier.testTag("confirm_delete_button")
                ) {
                    Text("Delete", color = DuospectColors.ErrorText)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel", color = DuospectColors.TextPrimary)
                }
            }
        )
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EntryFormSheetContent(
    form: EntryFormState,
    spaces: List<Space>,
    zoneId: ZoneId,
    onSpaceSelected: (String) -> Unit,
    onRetryActions: () -> Unit,
    onUpdateForm: ((EntryFormState) -> EntryFormState) -> Unit,
    onSubmit: () -> Unit,
    onCancel: () -> Unit
) {
    val isEdit = form.editingEntry != null
    val selectedAction: ActionItem? = when (val st = form.actionsState) {
        is ActionsLoadState.Loaded -> st.actions.firstOrNull { it.id == form.selectedActionId }
        else -> null
    }
    val actionUnit = selectedAction?.unit ?: form.editingEntry?.entry?.action_unit

    var pickerTarget by remember { mutableStateOf<DateTimePickerTarget?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = if (isEdit) "Edit Entry" else "New Entry",
            style = MaterialTheme.typography.titleLarge,
            color = DuospectColors.TextPrimary
        )

        if (!form.submitError.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = DuospectColors.ErrorSurface,
                border = BorderStroke(1.dp, DuospectColors.ErrorBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("form_submit_error")
            ) {
                Text(
                    text = form.submitError,
                    style = MaterialTheme.typography.bodySmall,
                    color = DuospectColors.ErrorText,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        if (isEdit) {
            val editing = form.editingEntry!!
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = DuospectColors.SurfaceElevated,
                border = BorderStroke(1.dp, DuospectColors.Hairline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DetailRow("Space", editing.spaceName)
                    DetailRow("Action", editing.entry.action_name ?: editing.entry.action_id)
                    DetailRow("Mode", editing.entry.mode.displayLabel)
                    DetailRow("Creator", editing.entry.created_by_name ?: editing.entry.created_by)
                }
            }
        } else {
            // Space selection
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Space",
                    style = MaterialTheme.typography.labelMedium,
                    color = DuospectColors.TextSecondary
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    spaces.forEach { space ->
                        val selected = form.selectedSpaceId == space.id
                        FilterChip(
                            selected = selected,
                            onClick = { onSpaceSelected(space.id) },
                            enabled = !form.isSubmitting,
                            label = { Text(space.name) },
                            modifier = Modifier.testTag("space_chip_${space.id}"),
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
                form.fieldErrors["space"]?.let { FieldErrorText(it) }
            }

            // Action selection
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Action",
                    style = MaterialTheme.typography.labelMedium,
                    color = DuospectColors.TextSecondary
                )
                when (val actState = form.actionsState) {
                    ActionsLoadState.Idle -> {
                        Text(
                            text = "Choose a Space to list its Actions.",
                            style = MaterialTheme.typography.bodySmall,
                            color = DuospectColors.TextMuted
                        )
                    }

                    ActionsLoadState.Loading -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = DuospectColors.TextSecondary
                            )
                            Text(
                                text = "Loading Actions…",
                                style = MaterialTheme.typography.bodySmall,
                                color = DuospectColors.TextSecondary
                            )
                        }
                    }

                    is ActionsLoadState.Error -> {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = DuospectColors.ErrorSurface,
                            border = BorderStroke(1.dp, DuospectColors.ErrorBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("actions_error_box")
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = actState.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = DuospectColors.ErrorText,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = onRetryActions) {
                                    Text("Retry", color = DuospectColors.TextPrimary)
                                }
                            }
                        }
                    }

                    is ActionsLoadState.Loaded -> {
                        if (actState.actions.isEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = DuospectColors.SurfaceElevated,
                                border = BorderStroke(1.dp, DuospectColors.BorderMuted),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("actions_empty_box")
                            ) {
                                Text(
                                    text = "This Space has zero Actions defined. Add an Action on Duospect before creating an entry here.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = DuospectColors.TextSecondary,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        } else {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                actState.actions.forEach { action ->
                                    val selected = form.selectedActionId == action.id
                                    val label = if (!action.unit.isNullOrBlank()) {
                                        "${action.name} (${action.unit})"
                                    } else {
                                        action.name
                                    }
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            onUpdateForm {
                                                val errs = it.fieldErrors.toMutableMap().apply { remove("action") }
                                                it.copy(selectedActionId = action.id, fieldErrors = errs)
                                            }
                                        },
                                        enabled = !form.isSubmitting,
                                        label = { Text(label) },
                                        modifier = Modifier.testTag("action_chip_${action.id}"),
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
                    }
                }
                form.fieldErrors["action"]?.let { FieldErrorText(it) }
            }

            // Mode toggle
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Mode",
                    style = MaterialTheme.typography.labelMedium,
                    color = DuospectColors.TextSecondary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    EntryMode.entries.forEach { modeOption ->
                        val selected = form.mode == modeOption
                        OutlinedButton(
                            onClick = { onUpdateForm { it.copy(mode = modeOption) } },
                            enabled = !form.isSubmitting,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("mode_button_${modeOption.apiValue}"),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(
                                1.dp,
                                if (selected) DuospectColors.PrimaryFill else DuospectColors.BorderMuted
                            ),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (selected) DuospectColors.PrimaryFill else DuospectColors.SurfaceElevated,
                                contentColor = if (selected) DuospectColors.OnPrimaryFill else DuospectColors.TextSecondary
                            )
                        ) {
                            Text(modeOption.displayLabel)
                        }
                    }
                }
            }
        }

        // Label
        OutlinedTextField(
            value = form.labelText,
            onValueChange = { value ->
                onUpdateForm {
                    val errs = it.fieldErrors.toMutableMap().apply { remove("label") }
                    it.copy(labelText = value, fieldErrors = errs)
                }
            },
            enabled = !form.isSubmitting,
            label = { Text("Label (optional)") },
            singleLine = true,
            isError = form.fieldErrors.containsKey("label"),
            supportingText = form.fieldErrors["label"]?.let { { Text(it) } },
            colors = monochromeTextFieldColors(),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("entry_label_input")
        )

        // Numeric value + unit
        OutlinedTextField(
            value = form.valueText,
            onValueChange = { value ->
                onUpdateForm {
                    val errs = it.fieldErrors.toMutableMap().apply { remove("value") }
                    it.copy(valueText = value, fieldErrors = errs)
                }
            },
            enabled = !form.isSubmitting,
            label = {
                Text(if (!actionUnit.isNullOrBlank()) "Value ($actionUnit)" else "Value")
            },
            suffix = if (!actionUnit.isNullOrBlank()) {
                { Text(actionUnit, color = DuospectColors.TextMuted) }
            } else {
                null
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            isError = form.fieldErrors.containsKey("value"),
            supportingText = form.fieldErrors["value"]?.let { { Text(it) } },
            colors = monochromeTextFieldColors(),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("entry_value_input")
        )

        // Start & End Date/Time controls
        val startZdt = remember(form.startInstant, zoneId) { ZonedDateTime.ofInstant(form.startInstant, zoneId) }
        val endZdt = remember(form.endInstant, zoneId) { ZonedDateTime.ofInstant(form.endInstant, zoneId) }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Start & End (${zoneId.id})",
                style = MaterialTheme.typography.labelMedium,
                color = DuospectColors.TextSecondary
            )

            DateTimeRow(
                prefix = "Start",
                zdt = startZdt,
                enabled = !form.isSubmitting,
                onPickDate = { pickerTarget = DateTimePickerTarget.START_DATE },
                onPickTime = { pickerTarget = DateTimePickerTarget.START_TIME }
            )

            DateTimeRow(
                prefix = "End",
                zdt = endZdt,
                enabled = !form.isSubmitting,
                onPickDate = { pickerTarget = DateTimePickerTarget.END_DATE },
                onPickTime = { pickerTarget = DateTimePickerTarget.END_TIME }
            )

            form.fieldErrors["time"]?.let { FieldErrorText(it) }
        }

        // Markdown Notes
        OutlinedTextField(
            value = form.entryMdText,
            onValueChange = { value ->
                onUpdateForm {
                    val errs = it.fieldErrors.toMutableMap().apply { remove("entry_md") }
                    it.copy(entryMdText = value, fieldErrors = errs)
                }
            },
            enabled = !form.isSubmitting,
            label = { Text("Markdown notes (entry_md)") },
            minLines = 3,
            maxLines = 6,
            isError = form.fieldErrors.containsKey("entry_md"),
            supportingText = form.fieldErrors["entry_md"]?.let { { Text(it) } },
            colors = monochromeTextFieldColors(),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("entry_notes_input")
        )

        // Collapsible Metadata JSON section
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
                            onUpdateForm { it.copy(metadataExpanded = !it.metadataExpanded) }
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .testTag("metadata_accordion_toggle"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Metadata (optional JSON object)",
                        style = MaterialTheme.typography.titleSmall,
                        color = DuospectColors.TextSecondary
                    )
                    Icon(
                        imageVector = if (form.metadataExpanded) {
                            Icons.Default.KeyboardArrowUp
                        } else {
                            Icons.Default.KeyboardArrowDown
                        },
                        contentDescription = null,
                        tint = DuospectColors.TextSecondary
                    )
                }

                AnimatedVisibility(visible = form.metadataExpanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        HorizontalDivider(color = DuospectColors.Hairline)
                        val liveMetaValidation = remember(form.metadataText) {
                            EntryValidator.parseAndValidateMetadata(form.metadataText)
                        }
                        val metaError = form.fieldErrors["metadata"]
                            ?: (liveMetaValidation as? EntryValidator.MetadataValidation.Invalid)?.message

                        OutlinedTextField(
                            value = form.metadataText,
                            onValueChange = { value ->
                                onUpdateForm {
                                    val errs = it.fieldErrors.toMutableMap().apply { remove("metadata") }
                                    it.copy(metadataText = value, fieldErrors = errs)
                                }
                            },
                            enabled = !form.isSubmitting,
                            placeholder = { Text("{\"source\": \"android\"}") },
                            textStyle = MaterialTheme.typography.labelSmall,
                            minLines = 2,
                            maxLines = 5,
                            isError = metaError != null,
                            supportingText = metaError?.let { { Text(it) } },
                            colors = monochromeTextFieldColors(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("entry_metadata_input")
                        )
                    }
                }
            }
        }

        // Action Buttons
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onCancel,
                enabled = !form.isSubmitting,
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, DuospectColors.BorderMuted),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = DuospectColors.TextSecondary
                )
            ) {
                Text("Cancel")
            }

            Button(
                onClick = onSubmit,
                enabled = !form.isSubmitting,
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
                    .testTag("save_entry_button"),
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
                    Text(if (isEdit) "Save changes" else "Create entry")
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
    }

    pickerTarget?.let { target ->
        DateTimePickerDialogs(
            target = target,
            startInstant = form.startInstant,
            endInstant = form.endInstant,
            zoneId = zoneId,
            onDismiss = { pickerTarget = null },
            onApplyStart = { newStart ->
                onUpdateForm {
                    val errs = it.fieldErrors.toMutableMap().apply { remove("time") }
                    it.copy(startInstant = newStart, fieldErrors = errs)
                }
            },
            onApplyEnd = { newEnd ->
                onUpdateForm {
                    val errs = it.fieldErrors.toMutableMap().apply { remove("time") }
                    it.copy(endInstant = newEnd, fieldErrors = errs)
                }
            }
        )
    }
}

private enum class DateTimePickerTarget {
    START_DATE, START_TIME, END_DATE, END_TIME
}

@Composable
private fun DateTimeRow(
    prefix: String,
    zdt: ZonedDateTime,
    enabled: Boolean,
    onPickDate: () -> Unit,
    onPickTime: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = prefix,
            style = MaterialTheme.typography.bodySmall,
            color = DuospectColors.TextMuted,
            modifier = Modifier.width(40.dp)
        )
        OutlinedButton(
            onClick = onPickDate,
            enabled = enabled,
            modifier = Modifier
                .weight(1.2f)
                .height(48.dp)
                .testTag("${prefix.lowercase()}_date_button"),
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, DuospectColors.BorderMuted),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = DuospectColors.TextPrimary)
        ) {
            Text(zdt.format(DATE_BUTTON_FORMAT), style = MaterialTheme.typography.bodySmall)
        }
        OutlinedButton(
            onClick = onPickTime,
            enabled = enabled,
            modifier = Modifier
                .weight(0.8f)
                .height(48.dp)
                .testTag("${prefix.lowercase()}_time_button"),
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, DuospectColors.BorderMuted),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = DuospectColors.TextPrimary)
        ) {
            Text(zdt.format(TIME_BUTTON_FORMAT), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateTimePickerDialogs(
    target: DateTimePickerTarget,
    startInstant: Instant,
    endInstant: Instant,
    zoneId: ZoneId,
    onDismiss: () -> Unit,
    onApplyStart: (Instant) -> Unit,
    onApplyEnd: (Instant) -> Unit
) {
    val currentInstant = when (target) {
        DateTimePickerTarget.START_DATE, DateTimePickerTarget.START_TIME -> startInstant
        DateTimePickerTarget.END_DATE, DateTimePickerTarget.END_TIME -> endInstant
    }
    val zdt = ZonedDateTime.ofInstant(currentInstant, zoneId)

    when (target) {
        DateTimePickerTarget.START_DATE, DateTimePickerTarget.END_DATE -> {
            val initialMillis = zdt.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            val pickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
            DatePickerDialog(
                onDismissRequest = onDismiss,
                confirmButton = {
                    TextButton(
                        onClick = {
                            val selectedMillis = pickerState.selectedDateMillis
                            if (selectedMillis != null) {
                                val chosenDate = Instant.ofEpochMilli(selectedMillis)
                                    .atZone(ZoneOffset.UTC)
                                    .toLocalDate()
                                val updated = ZonedDateTime.of(chosenDate, zdt.toLocalTime(), zoneId).toInstant()
                                if (target == DateTimePickerTarget.START_DATE) {
                                    onApplyStart(updated)
                                } else {
                                    onApplyEnd(updated)
                                }
                            }
                            onDismiss()
                        }
                    ) {
                        Text("Apply")
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                }
            ) {
                DatePicker(state = pickerState)
            }
        }

        DateTimePickerTarget.START_TIME, DateTimePickerTarget.END_TIME -> {
            val timeState = rememberTimePickerState(
                initialHour = zdt.hour,
                initialMinute = zdt.minute,
                is24Hour = true
            )
            AlertDialog(
                onDismissRequest = onDismiss,
                containerColor = DuospectColors.SurfaceElevated,
                title = {
                    Text(
                        if (target == DateTimePickerTarget.START_TIME) "Start time" else "End time",
                        color = DuospectColors.TextPrimary
                    )
                },
                text = { TimePicker(state = timeState) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val updatedTime = LocalTime.of(timeState.hour, timeState.minute)
                            val updated = ZonedDateTime.of(zdt.toLocalDate(), updatedTime, zoneId).toInstant()
                            if (target == DateTimePickerTarget.START_TIME) {
                                onApplyStart(updated)
                            } else {
                                onApplyEnd(updated)
                            }
                            onDismiss()
                        }
                    ) {
                        Text("Apply")
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                }
            )
        }
    }
}

@Composable
private fun FieldErrorText(message: String) {
    Text(
        text = message,
        style = MaterialTheme.typography.bodySmall,
        color = DuospectColors.ErrorText
    )
}

@Composable
private fun monochromeTextFieldColors() = OutlinedTextFieldDefaults.colors(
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

@Composable
private fun ModeTag(mode: EntryMode) {
    val isProspect = mode == EntryMode.PROSPECT
    Surface(
        shape = RoundedCornerShape(4.dp),
        color = if (isProspect) DuospectColors.Background else DuospectColors.PrimaryFill,
        border = if (isProspect) BorderStroke(1.dp, DuospectColors.ProspectBorder) else null
    ) {
        Text(
            text = mode.displayLabel,
            style = MaterialTheme.typography.labelSmall,
            color = if (isProspect) DuospectColors.TextSecondary else DuospectColors.OnPrimaryFill,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

private fun formatExactDuration(start: Instant, end: Instant): String {
    val totalSec = Duration.between(start, end).seconds.coerceAtLeast(0L)
    if (totalSec == 0L) return "0s (instant)"
    val hours = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return buildList {
        if (hours > 0L) add("${hours}h")
        if (mins > 0L) add("${mins}m")
        if (secs > 0L) add("${secs}s")
    }.joinToString(" ")
}
