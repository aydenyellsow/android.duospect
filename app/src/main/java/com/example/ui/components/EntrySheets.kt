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
import androidx.compose.foundation.ScrollState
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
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
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.ActionItem
import com.example.data.model.EntryMode
import com.example.data.model.Space
import com.example.data.model.SpaceEntry
import com.example.domain.ActionColorHelper
import com.example.domain.ActionSuggestionEngine
import com.example.domain.EntryValidator
import com.example.domain.SpaceBlock
import com.example.domain.SpaceDisplayMode
import com.example.domain.TimelineEngine
import com.example.domain.TimelineRecord
import com.example.domain.ValidationResult
import com.example.ui.ActionsLoadState
import com.example.ui.DuospectViewModel
import com.example.ui.EntryFormState
import com.example.ui.EntryFormStep
import com.example.ui.EntrySheetState
import com.example.ui.theme.DuospectColors
import com.example.ui.theme.DuospectMotion
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.rememberReducedMotionEnabled
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.time.Duration
import java.time.Instant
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

private enum class DateTimePickerTarget(val title: String) {
    START_DATE("Start date"),
    START_TIME("Start time"),
    END_DATE("End date"),
    END_TIME("End time")
}

private enum class FormDrawerOverlayMode {
    STEPS,
    PICKER,
    DISCARD_CONFIRM
}

private enum class DetailDrawerMode {
    DETAIL,
    DELETE_CONFIRM,
    SHOW_HIDDEN_SPACE_CONFIRM
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EntryBottomSheets(
    sheetState: EntrySheetState,
    spaces: List<Space>,
    spaceModes: Map<String, SpaceDisplayMode> = emptyMap(),
    actionColorsById: Map<String, Color> = emptyMap(),
    recentUsageByActionId: Map<String, Long> = emptyMap(),
    currentUserId: String?,
    zoneId: ZoneId,
    onDismiss: () -> Unit,
    onCandidateSelected: (SpaceEntry) -> Unit,
    onShowOnTimeline: ((SpaceEntry, Boolean) -> Unit)? = null,
    onEditRequested: (SpaceEntry) -> Unit,
    onDeleteConfirmed: (String) -> Unit,
    onSpaceSelected: (String) -> Unit,
    onRetryActions: () -> Unit,
    onActionQueryChanged: (String) -> Unit = {},
    onActionFieldFocusChanged: (Boolean) -> Unit = {},
    onActionSuggestionsDismissed: () -> Unit = {},
    onActionSuggestionSelected: (ActionItem) -> Unit = {},
    onClearSelectedAction: () -> Unit = {},
    onCreateActionFromQuery: (String) -> Unit = {},
    onFormStepSelected: ((EntryFormStep) -> Unit)? = null,
    onNextFormStep: (() -> Unit)? = null,
    onPreviousFormStep: (() -> Unit)? = null,
    onFormModeSelected: ((EntryMode) -> Unit)? = null,
    onStartInstantChanged: ((Instant) -> Unit)? = null,
    onEndInstantChanged: ((Instant) -> Unit)? = null,
    onFormValueChanged: ((String) -> Unit)? = null,
    onUpdateForm: ((EntryFormState) -> EntryFormState) -> Unit,
    onSubmitForm: () -> Unit
) {
    if (sheetState is EntrySheetState.Closed) return

    val isForm = sheetState is EntrySheetState.Form
    var showDiscardConfirm by remember(isForm) { mutableStateOf(false) }
    val latestSheetState by rememberUpdatedState(sheetState)
    val modalSheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { next ->
            if (next == SheetValue.Hidden) {
                val cur = latestSheetState
                if (cur is EntrySheetState.Form && cur.form.hasUnsavedEdits() && !cur.form.isSubmitting) {
                    showDiscardConfirm = true
                    return@rememberModalBottomSheetState false
                }
            }
            true
        }
    )

    val handleSheetDismissRequest = {
        val cur = latestSheetState
        if (cur is EntrySheetState.Form && cur.form.hasUnsavedEdits() && !cur.form.isSubmitting) {
            showDiscardConfirm = true
        } else {
            onDismiss()
        }
    }

    ModalBottomSheet(
        onDismissRequest = handleSheetDismissRequest,
        sheetState = modalSheetState,
        containerColor = DuospectColors.Surface,
        contentColor = DuospectColors.TextPrimary
    ) {
        when (sheetState) {
            is EntrySheetState.CandidatePicker -> {
                BackHandler(enabled = true) { onDismiss() }
                CandidatePickerSheetContent(
                    picker = sheetState,
                    actionColorsById = actionColorsById,
                    zoneId = zoneId,
                    onSelectEntry = onCandidateSelected
                )
            }

            is EntrySheetState.SpaceBlockDetail -> {
                BackHandler(enabled = true) { onDismiss() }
                SpaceBlockSheetContent(
                    block = sheetState.block,
                    actionColorsById = actionColorsById,
                    zoneId = zoneId,
                    onSelectEntry = onCandidateSelected
                )
            }

            is EntrySheetState.Detail -> EntryDetailSheetContent(
                detail = sheetState,
                spaceMode = spaceModes[sheetState.spaceEntry.entry.space_id] ?: SpaceDisplayMode.ON,
                actionColor = actionColorsById[sheetState.spaceEntry.entry.action_id],
                currentUserId = currentUserId,
                zoneId = zoneId,
                onDismissSheet = onDismiss,
                onShowOnTimeline = onShowOnTimeline,
                onEditClick = { onEditRequested(sheetState.spaceEntry) },
                onDeleteConfirmed = { onDeleteConfirmed(sheetState.spaceEntry.entry.id) }
            )

            is EntrySheetState.Form -> EntryFormSheetContent(
                form = sheetState.form,
                spaces = spaces,
                recentUsageByActionId = recentUsageByActionId,
                zoneId = zoneId,
                showDiscardConfirm = showDiscardConfirm,
                onSetShowDiscardConfirm = { showDiscardConfirm = it },
                onSpaceSelected = onSpaceSelected,
                onRetryActions = onRetryActions,
                onActionQueryChanged = onActionQueryChanged,
                onActionFieldFocusChanged = onActionFieldFocusChanged,
                onActionSuggestionsDismissed = onActionSuggestionsDismissed,
                onActionSuggestionSelected = onActionSuggestionSelected,
                onClearSelectedAction = onClearSelectedAction,
                onCreateActionFromQuery = onCreateActionFromQuery,
                onFormStepSelected = { step ->
                    onFormStepSelected?.invoke(step) ?: onUpdateForm { it.copy(currentStep = step) }
                },
                onNextFormStep = {
                    onNextFormStep?.invoke() ?: onUpdateForm {
                        val steps = EntryFormStep.entries
                        val nextIdx = (it.currentStep.ordinal + 1).coerceAtMost(steps.lastIndex)
                        it.copy(currentStep = steps[nextIdx])
                    }
                },
                onPreviousFormStep = {
                    onPreviousFormStep?.invoke() ?: onUpdateForm {
                        val steps = EntryFormStep.entries
                        val prevIdx = (it.currentStep.ordinal - 1).coerceAtLeast(0)
                        it.copy(currentStep = steps[prevIdx])
                    }
                },
                onFormModeSelected = { mode ->
                    onFormModeSelected?.invoke(mode) ?: onUpdateForm {
                        it.copy(mode = mode, modeManuallySelected = true)
                    }
                },
                onStartInstantChanged = { updated ->
                    onStartInstantChanged?.invoke(updated) ?: onUpdateForm {
                        val errs = it.fieldErrors.toMutableMap().apply { remove("time") }
                        it.copy(startInstant = updated, fieldErrors = errs)
                    }
                },
                onEndInstantChanged = { updated ->
                    onEndInstantChanged?.invoke(updated) ?: onUpdateForm {
                        val errs = it.fieldErrors.toMutableMap().apply { remove("time") }
                        it.copy(endInstant = updated, fieldErrors = errs)
                    }
                },
                onFormValueChanged = { value ->
                    onFormValueChanged?.invoke(value) ?: onUpdateForm {
                        val errs = it.fieldErrors.toMutableMap().apply { remove("value") }
                        it.copy(valueText = value, valueManuallyEdited = true, fieldErrors = errs)
                    }
                },
                onUpdateForm = onUpdateForm,
                onSubmit = onSubmitForm,
                onDiscardAndClose = {
                    showDiscardConfirm = false
                    onDismiss()
                }
            )

            EntrySheetState.Closed -> Unit
        }
    }
}

@Composable
private fun CandidatePickerSheetContent(
    picker: EntrySheetState.CandidatePicker,
    actionColorsById: Map<String, Color>,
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
            val palette = ActionColorHelper.computeCardPalette(
                actionColor = actionColorsById[entry.action_id],
                isProspect = isProspect
            )

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = palette.fillColor,
                border = BorderStroke(1.dp, palette.borderColor),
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
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            actionColorsById[entry.action_id]?.let { dotColor ->
                                ActionColorDot(color = dotColor, sizeDp = 10)
                            }
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.titleColor
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        ModeTag(mode = entry.mode)
                    }
                    Text(
                        text = "${rec.spaceEntry.spaceName} · $timeLabel",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.secondaryColor
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun SpaceBlockSheetContent(
    block: SpaceBlock,
    actionColorsById: Map<String, Color>,
    zoneId: ZoneId,
    onSelectEntry: (SpaceEntry) -> Unit
) {
    val startInstant = remember(block.startMs) { Instant.ofEpochMilli(block.startMs) }
    val endInstant = remember(block.endMs) { Instant.ofEpochMilli(block.endMs) }
    val startZdt = remember(block.startMs, zoneId) { ZonedDateTime.ofInstant(startInstant, zoneId) }
    val endZdt = remember(block.endMs, zoneId) { ZonedDateTime.ofInstant(endInstant, zoneId) }
    val timeSummary = remember(block, zoneId) {
        formatDateAndRange(startZdt, endZdt, startInstant, endInstant)
    }
    val durationLabel = remember(startInstant, endInstant) {
        formatExactDuration(startInstant, endInstant)
    }
    val chronologicalRecords = remember(block.records) {
        block.records.sortedWith(
            compareBy<TimelineRecord>({ it.startMs }, { it.endMs }, { it.spaceEntry.entry.id })
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .testTag("space_block_sheet"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = block.spaceName,
                style = MaterialTheme.typography.titleLarge,
                color = DuospectColors.TextPrimary,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = DuospectColors.SurfaceElevated,
                border = BorderStroke(1.dp, DuospectColors.BorderMuted)
            ) {
                Text(
                    text = if (chronologicalRecords.size == 1) "1 entry" else "${chronologicalRecords.size} entries",
                    style = MaterialTheme.typography.labelSmall,
                    color = DuospectColors.TextSecondary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = timeSummary,
                style = MaterialTheme.typography.bodyMedium,
                color = DuospectColors.TextSecondary,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = durationLabel,
                style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFamily),
                color = DuospectColors.TextPrimary
            )
        }

        HorizontalDivider(color = DuospectColors.Hairline)

        chronologicalRecords.forEach { rec ->
            val entry = rec.spaceEntry.entry
            val hasLabel = !entry.label.isNullOrBlank()
            val actionTitle = entry.action_name?.takeIf { it.isNotBlank() } ?: entry.action_id
            val title = if (hasLabel) entry.label!! else actionTitle
            val sZdt = ZonedDateTime.ofInstant(rec.startInstant, zoneId)
            val eZdt = ZonedDateTime.ofInstant(rec.endInstant, zoneId)
            val entryDuration = formatExactDuration(rec.startInstant, rec.endInstant)
            val entryTimeText = formatDateAndRange(sZdt, eZdt, rec.startInstant, rec.endInstant)
            val isProspect = entry.mode == EntryMode.PROSPECT
            val palette = ActionColorHelper.computeCardPalette(
                actionColor = actionColorsById[entry.action_id],
                isProspect = isProspect
            )

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = palette.fillColor,
                border = BorderStroke(1.dp, palette.borderColor),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .clickable { onSelectEntry(rec.spaceEntry) }
                    .testTag("block_entry_item_${entry.id}")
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
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            actionColorsById[entry.action_id]?.let { dotColor ->
                                ActionColorDot(color = dotColor, sizeDp = 10)
                            }
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.titleColor
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        ModeTag(mode = entry.mode)
                    }
                    Text(
                        text = if (hasLabel) "$actionTitle · $entryTimeText · $entryDuration" else "$entryTimeText · $entryDuration",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.secondaryColor
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
    }
}

private val DETAIL_DAY_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.getDefault())

private val PRETTY_METADATA_JSON: Json = Json {
    prettyPrint = true
    prettyPrintIndent = "  "
}

@Composable
private fun EntryDetailSheetContent(
    detail: EntrySheetState.Detail,
    spaceMode: SpaceDisplayMode,
    actionColor: Color?,
    currentUserId: String?,
    zoneId: ZoneId,
    onDismissSheet: () -> Unit,
    onShowOnTimeline: ((SpaceEntry, Boolean) -> Unit)?,
    onEditClick: () -> Unit,
    onDeleteConfirmed: () -> Unit
) {
    val spaceEntry = detail.spaceEntry
    val entry = spaceEntry.entry
    val canDelete = currentUserId != null && entry.created_by == currentUserId
    var showDeleteConfirm by remember(entry.id) { mutableStateOf(false) }
    var showHiddenSpaceConfirm by remember(entry.id) { mutableStateOf(false) }
    var metadataExpanded by remember(entry.id) { mutableStateOf(false) }
    var copiedMetadata by remember(entry.id) { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val reducedMotion = rememberReducedMotionEnabled()
    val durationMs = DuospectMotion.effectiveDurationMs(DuospectMotion.SHEET_CONTENT_DURATION_MS, reducedMotion)

    BackHandler(enabled = true) {
        when {
            showDeleteConfirm -> showDeleteConfirm = false
            showHiddenSpaceConfirm -> showHiddenSpaceConfirm = false
            else -> onDismissSheet()
        }
    }

    val detailMode = when {
        showDeleteConfirm -> DetailDrawerMode.DELETE_CONFIRM
        showHiddenSpaceConfirm -> DetailDrawerMode.SHOW_HIDDEN_SPACE_CONFIRM
        else -> DetailDrawerMode.DETAIL
    }

    AnimatedContent(
        targetState = detailMode,
        transitionSpec = {
            val forward = targetState != DetailDrawerMode.DETAIL
            (fadeIn(tween(durationMs, easing = DuospectMotion.StandardEasing)) +
                slideInHorizontally(tween(durationMs, easing = DuospectMotion.StandardEasing)) { w ->
                    if (forward) w / 6 else -w / 6
                }) togetherWith
                (fadeOut(tween(durationMs, easing = DuospectMotion.StandardEasing)) +
                    slideOutHorizontally(tween(durationMs, easing = DuospectMotion.StandardEasing)) { w ->
                        if (forward) -w / 6 else w / 6
                    })
        },
        label = "entry_detail_drawer_content"
    ) { mode ->
        when (mode) {
            DetailDrawerMode.DELETE_CONFIRM -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                        .testTag("delete_entry_confirm_view"),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = "Delete entry?",
                        style = MaterialTheme.typography.titleLarge,
                        color = DuospectColors.TextPrimary
                    )
                    Text(
                        text = "Permanently remove this entry from ${spaceEntry.spaceName}.",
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
                                .height(48.dp)
                                .testTag("cancel_delete_button"),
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
                                .testTag("confirm_delete_button"),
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
                    Spacer(modifier = Modifier.height(6.dp))
                }
            }

            DetailDrawerMode.SHOW_HIDDEN_SPACE_CONFIRM -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                        .testTag("show_hidden_space_confirm_view"),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = "Space is turned off",
                        style = MaterialTheme.typography.titleLarge,
                        color = DuospectColors.TextPrimary
                    )
                    Text(
                        text = "${spaceEntry.spaceName} is currently hidden (Off). Turn it On to show this entry on the timeline?",
                        style = MaterialTheme.typography.bodyMedium,
                        color = DuospectColors.TextSecondary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { showHiddenSpaceConfirm = false },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("cancel_show_hidden_space_button"),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, DuospectColors.BorderMuted),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = DuospectColors.TextPrimary)
                        ) {
                            Text("Cancel")
                        }
                        Button(
                            onClick = {
                                showHiddenSpaceConfirm = false
                                onShowOnTimeline?.invoke(spaceEntry, true)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("confirm_show_hidden_space_button"),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = DuospectColors.PrimaryFill,
                                contentColor = DuospectColors.OnPrimaryFill
                            )
                        ) {
                            Text("Show Space")
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }
            }

            DetailDrawerMode.DETAIL -> {
            val startInstant = remember(entry.start_time) {
                TimelineEngine.parseInstantOrNull(entry.start_time) ?: Instant.now()
            }
            val endInstant = remember(entry.end_time, startInstant) {
                val parsed = TimelineEngine.parseInstantOrNull(entry.end_time) ?: startInstant
                if (parsed.isBefore(startInstant)) startInstant else parsed
            }
            val startZdt = remember(startInstant, zoneId) { ZonedDateTime.ofInstant(startInstant, zoneId) }
            val endZdt = remember(endInstant, zoneId) { ZonedDateTime.ofInstant(endInstant, zoneId) }

            val hasLabel = !entry.label.isNullOrBlank()
            val actionDisplay = entry.action_name?.takeIf { it.isNotBlank() } ?: entry.action_id
            val headerTitle = if (hasLabel) entry.label!! else actionDisplay
            val contextLine = if (hasLabel) {
                "${spaceEntry.spaceName} · $actionDisplay"
            } else {
                spaceEntry.spaceName
            }

            val durationLabel = remember(startInstant, endInstant) {
                formatExactDuration(startInstant, endInstant)
            }
            val isSameLocalDate = startZdt.toLocalDate() == endZdt.toLocalDate()
            val isInstant = startInstant == endInstant
            val durationSeconds = Duration.between(startInstant, endInstant).seconds.coerceAtLeast(0L)
            val showSeconds = isInstant || durationSeconds < 60L ||
                startZdt.second != 0 || endZdt.second != 0 ||
                startInstant.nano != 0 || endInstant.nano != 0
            val timeFmt = if (showSeconds) CHOOSER_TIME_FORMAT else TIME_BUTTON_FORMAT

            val formattedValue = remember(entry.value, entry.action_unit) {
                buildString {
                    append(DuospectViewModel.formatNumericValue(entry.value))
                    if (!entry.action_unit.isNullOrBlank()) {
                        append(" ")
                        append(entry.action_unit)
                    }
                }
            }
            val isPlaceholderValue = remember(entry.metadata) { isValueMarkedPlaceholder(entry.metadata) }
            val prettyMetadata = remember(entry.metadata) {
                if (entry.metadata.isEmpty()) "" else PRETTY_METADATA_JSON.encodeToString(entry.metadata)
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .testTag("entry_detail_sheet")
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (actionColor != null) {
                                Box(modifier = Modifier.padding(top = 6.dp)) {
                                    ActionColorDot(color = actionColor, sizeDp = 12)
                                }
                            }
                            Text(
                                text = headerTitle,
                                style = MaterialTheme.typography.titleLarge,
                                color = DuospectColors.TextPrimary,
                                modifier = Modifier.testTag("entry_detail_title")
                            )
                        }
                        Text(
                            text = entry.mode.displayLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = DuospectColors.TextMuted,
                            modifier = Modifier
                                .padding(top = 4.dp)
                                .testTag("entry_detail_mode")
                        )
                    }

                    Text(
                        text = contextLine,
                        style = MaterialTheme.typography.bodyMedium,
                        color = DuospectColors.TextSecondary,
                        modifier = Modifier.testTag("entry_detail_context")
                    )

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = DuospectColors.SurfaceElevated,
                        border = BorderStroke(1.dp, DuospectColors.BorderMuted),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("entry_detail_time_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = when {
                                        isInstant -> startZdt.format(CHOOSER_TIME_FORMAT)
                                        isSameLocalDate -> "${startZdt.format(timeFmt)} – ${endZdt.format(timeFmt)}"
                                        else -> "${startZdt.format(DATE_BUTTON_FORMAT)} ${startZdt.format(timeFmt)} → ${endZdt.format(DATE_BUTTON_FORMAT)} ${endZdt.format(timeFmt)}"
                                    },
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = DuospectColors.TextPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = DuospectColors.Background,
                                    border = BorderStroke(1.dp, DuospectColors.BorderMuted)
                                ) {
                                    Text(
                                        text = durationLabel,
                                        style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFamily),
                                        color = DuospectColors.TextPrimary,
                                        modifier = Modifier
                                            .padding(horizontal = 8.dp, vertical = 4.dp)
                                            .testTag("entry_detail_duration")
                                    )
                                }
                            }

                            Text(
                                text = if (isSameLocalDate) {
                                    startZdt.format(DETAIL_DAY_FORMAT)
                                } else {
                                    "${startZdt.format(DETAIL_DAY_FORMAT)} → ${endZdt.format(DETAIL_DAY_FORMAT)}"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = DuospectColors.TextSecondary
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = DuospectColors.SurfaceElevated,
                        border = BorderStroke(1.dp, DuospectColors.Hairline),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("entry_detail_value_card")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Value",
                                style = MaterialTheme.typography.labelMedium,
                                color = DuospectColors.TextMuted
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (isPlaceholderValue) {
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = DuospectColors.WarningSurface,
                                        border = BorderStroke(1.dp, DuospectColors.WarningBorder)
                                    ) {
                                        Text(
                                            text = "Placeholder",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = DuospectColors.WarningText,
                                            modifier = Modifier
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                                .testTag("entry_value_placeholder_badge")
                                        )
                                    }
                                }
                                Text(
                                    text = formattedValue,
                                    style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMonoFamily),
                                    color = DuospectColors.TextPrimary,
                                    modifier = Modifier.testTag("entry_detail_value")
                                )
                            }
                        }
                    }

                    if (!entry.entry_md.isNullOrBlank()) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .testTag("entry_detail_notes")
                        ) {
                            Text(
                                text = stringResource(R.string.notes),
                                style = MaterialTheme.typography.labelMedium,
                                color = DuospectColors.TextMuted
                            )
                            Text(
                                text = entry.entry_md,
                                style = MaterialTheme.typography.bodyLarge,
                                color = DuospectColors.TextPrimary
                            )
                        }
                    }

                    HorizontalDivider(color = DuospectColors.Hairline)

                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        SecondaryDetailRow("Creator", entry.created_by_name ?: entry.created_by)
                        SecondaryDetailRow("Start", startZdt.format(FULL_DATE_TIME_FORMAT))
                        SecondaryDetailRow("End", endZdt.format(FULL_DATE_TIME_FORMAT))
                    }

                    if (entry.metadata.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = DuospectColors.Background,
                            border = BorderStroke(1.dp, DuospectColors.Hairline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .clickable { metadataExpanded = !metadataExpanded }
                                        .padding(horizontal = 12.dp, vertical = 10.dp)
                                        .testTag("entry_metadata_toggle"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = stringResource(R.string.metadata),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = DuospectColors.TextSecondary
                                    )
                                    Icon(
                                        imageVector = if (metadataExpanded) {
                                            Icons.Default.KeyboardArrowUp
                                        } else {
                                            Icons.Default.KeyboardArrowDown
                                        },
                                        contentDescription = if (metadataExpanded) "Collapse metadata" else "Expand metadata",
                                        tint = DuospectColors.TextSecondary
                                    )
                                }

                                AnimatedVisibility(visible = metadataExpanded) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        HorizontalDivider(color = DuospectColors.Hairline)
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.End
                                        ) {
                                            TextButton(
                                                onClick = {
                                                    clipboard.setText(AnnotatedString(prettyMetadata))
                                                    copiedMetadata = true
                                                },
                                                modifier = Modifier
                                                    .defaultMinSize(minHeight = 40.dp)
                                                    .testTag("copy_metadata_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Outlined.ContentCopy,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(14.dp),
                                                    tint = DuospectColors.TextPrimary
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    text = if (copiedMetadata) stringResource(R.string.copied) else stringResource(R.string.copy),
                                                    color = DuospectColors.TextPrimary
                                                )
                                            }
                                        }
                                        Text(
                                            text = prettyMetadata,
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                            color = DuospectColors.TextSecondary,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState())
                                                .testTag("entry_metadata_json")
                                        )
                                    }
                                }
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
                }

                HorizontalDivider(color = DuospectColors.Hairline)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                        .testTag("entry_detail_footer"),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (onShowOnTimeline != null) {
                        OutlinedButton(
                            onClick = {
                                if (spaceMode == SpaceDisplayMode.OFF) {
                                    showHiddenSpaceConfirm = true
                                } else {
                                    onShowOnTimeline(spaceEntry, false)
                                }
                            },
                            enabled = !detail.isDeleting,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("show_on_timeline_button"),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, DuospectColors.BorderStrong),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = DuospectColors.TextPrimary
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Timeline,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.show_on_timeline))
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
                                .defaultMinSize(minHeight = 48.dp)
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
                                    .defaultMinSize(minHeight = 48.dp)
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
                }
            }
            }
        }
    }
}

@Composable
private fun SecondaryDetailRow(label: String, value: String) {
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
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = DuospectColors.TextSecondary
        )
    }
}

private fun formatDateAndRange(
    startZdt: ZonedDateTime,
    endZdt: ZonedDateTime,
    startInstant: Instant,
    endInstant: Instant
): String {
    val isInstant = startInstant == endInstant
    val durSec = Duration.between(startInstant, endInstant).seconds.coerceAtLeast(0L)
    val showSeconds = isInstant || durSec < 60L || startZdt.second != 0 || endZdt.second != 0
    val fmt = if (showSeconds) CHOOSER_TIME_FORMAT else TIME_BUTTON_FORMAT
    return when {
        isInstant -> "${startZdt.format(DATE_BUTTON_FORMAT)} ${startZdt.format(CHOOSER_TIME_FORMAT)}"
        startZdt.toLocalDate() != endZdt.toLocalDate() ->
            "${startZdt.format(DATE_BUTTON_FORMAT)} ${startZdt.format(fmt)} – ${endZdt.format(DATE_BUTTON_FORMAT)} ${endZdt.format(fmt)}"
        else -> "${startZdt.format(DATE_BUTTON_FORMAT)} · ${startZdt.format(fmt)}–${endZdt.format(fmt)}"
    }
}

internal fun isValueMarkedPlaceholder(metadata: JsonObject): Boolean {
    if (metadata.isEmpty()) return false
    val boolKeys = listOf("placeholder", "is_placeholder", "value_placeholder", "placeholder_value")
    for (k in boolKeys) {
        val prim = metadata[k] as? JsonPrimitive ?: continue
        if (prim.booleanOrNull == true) return true
        if (prim.content.equals("true", ignoreCase = true) || prim.content.equals("placeholder", ignoreCase = true)) {
            return true
        }
    }
    val statusKeys = listOf("value_status", "status")
    for (k in statusKeys) {
        val prim = metadata[k] as? JsonPrimitive ?: continue
        if (prim.content.equals("placeholder", ignoreCase = true)) return true
    }
    return false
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

@Composable
private fun EntryFormSheetContent(
    form: EntryFormState,
    spaces: List<Space>,
    recentUsageByActionId: Map<String, Long>,
    zoneId: ZoneId,
    showDiscardConfirm: Boolean,
    onSetShowDiscardConfirm: (Boolean) -> Unit,
    onSpaceSelected: (String) -> Unit,
    onRetryActions: () -> Unit,
    onActionQueryChanged: (String) -> Unit,
    onActionFieldFocusChanged: (Boolean) -> Unit,
    onActionSuggestionsDismissed: () -> Unit,
    onActionSuggestionSelected: (ActionItem) -> Unit,
    onClearSelectedAction: () -> Unit,
    onCreateActionFromQuery: (String) -> Unit,
    onFormStepSelected: (EntryFormStep) -> Unit,
    onNextFormStep: () -> Unit,
    onPreviousFormStep: () -> Unit,
    onFormModeSelected: (EntryMode) -> Unit,
    onStartInstantChanged: (Instant) -> Unit,
    onEndInstantChanged: (Instant) -> Unit,
    onFormValueChanged: (String) -> Unit,
    onUpdateForm: ((EntryFormState) -> EntryFormState) -> Unit,
    onSubmit: () -> Unit,
    onDiscardAndClose: () -> Unit
) {
    val isEdit = form.editingEntry != null
    val focusManager = LocalFocusManager.current
    val selectedAction: ActionItem? = when (val st = form.actionsState) {
        is ActionsLoadState.Loaded -> st.actions.firstOrNull { it.id == form.selectedActionId }
        else -> null
    }
    val actionUnit = selectedAction?.unit ?: form.editingEntry?.entry?.action_unit

    var pickerTarget by remember { mutableStateOf<DateTimePickerTarget?>(null) }
    val stepScrollStates = remember { EntryFormStep.entries.associateWith { ScrollState(0) } }
    val reducedMotion = rememberReducedMotionEnabled()
    val stepDurationMs = DuospectMotion.effectiveDurationMs(DuospectMotion.STEP_DURATION_MS, reducedMotion)
    val sheetSwitchDurationMs = DuospectMotion.effectiveDurationMs(DuospectMotion.SHEET_CONTENT_DURATION_MS, reducedMotion)

    val requestClose = {
        if (!form.isSubmitting) {
            if (form.hasUnsavedEdits()) {
                onSetShowDiscardConfirm(true)
            } else {
                onDiscardAndClose()
            }
        }
    }

    BackHandler(enabled = true) {
        when {
            showDiscardConfirm -> onSetShowDiscardConfirm(false)
            pickerTarget != null -> pickerTarget = null
            else -> requestClose()
        }
    }

    val overlayMode = when {
        showDiscardConfirm -> FormDrawerOverlayMode.DISCARD_CONFIRM
        pickerTarget != null -> FormDrawerOverlayMode.PICKER
        else -> FormDrawerOverlayMode.STEPS
    }

    AnimatedContent(
        targetState = overlayMode,
        transitionSpec = {
            val forward = targetState != FormDrawerOverlayMode.STEPS
            (fadeIn(tween(sheetSwitchDurationMs, easing = DuospectMotion.StandardEasing)) +
                slideInHorizontally(tween(sheetSwitchDurationMs, easing = DuospectMotion.StandardEasing)) { w ->
                    if (forward) w / 6 else -w / 6
                }) togetherWith
                (fadeOut(tween(sheetSwitchDurationMs, easing = DuospectMotion.StandardEasing)) +
                    slideOutHorizontally(tween(sheetSwitchDurationMs, easing = DuospectMotion.StandardEasing)) { w ->
                        if (forward) -w / 6 else w / 6
                    })
        },
        label = "entry_form_overlay_switch"
    ) { mode ->
        when (mode) {
            FormDrawerOverlayMode.DISCARD_CONFIRM -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                        .testTag("discard_draft_confirm_view"),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = stringResource(R.string.discard_draft_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = DuospectColors.TextPrimary
                    )
                    Text(
                        text = stringResource(R.string.discard_draft_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = DuospectColors.TextSecondary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onSetShowDiscardConfirm(false) },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("keep_editing_draft_button"),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, DuospectColors.BorderMuted),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = DuospectColors.TextPrimary)
                        ) {
                            Text(stringResource(R.string.keep_editing))
                        }
                        Button(
                            onClick = onDiscardAndClose,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("confirm_discard_draft_button"),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = DuospectColors.ErrorSurface,
                                contentColor = DuospectColors.ErrorText
                            ),
                            border = BorderStroke(1.dp, DuospectColors.ErrorBorder)
                        ) {
                            Text(stringResource(R.string.discard))
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }
            }

            FormDrawerOverlayMode.PICKER -> {
                val activeTarget = pickerTarget
                if (activeTarget != null) {
                    InlineDateTimePickerView(
                        target = activeTarget,
                        startInstant = form.startInstant,
                        endInstant = form.endInstant,
                        zoneId = zoneId,
                        onDismiss = { pickerTarget = null },
                        onApplyStart = { updated ->
                            onStartInstantChanged(updated)
                            pickerTarget = null
                        },
                        onApplyEnd = { updated ->
                            onEndInstantChanged(updated)
                            pickerTarget = null
                        }
                    )
                }
            }

            FormDrawerOverlayMode.STEPS -> {
                val isReadyToSubmit = remember(form) {
                    EntryValidator.validateCreateOrEdit(
                        spaceId = form.selectedSpaceId,
                        actionId = form.selectedActionId,
                        mode = form.mode,
                        labelText = form.labelText,
                        valueText = form.valueText,
                        startTime = form.startInstant,
                        endTime = form.endInstant,
                        entryMdText = form.entryMdText,
                        metadataText = form.metadataText
                    ) is ValidationResult.Valid
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .imePadding()
                        .navigationBarsPadding()
                        .testTag("entry_form_drawer")
                ) {
                    // 1. Stable Header + Compact 4-Step Indicator + Submit Error
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (isEdit) "Edit Entry" else "New Entry",
                                style = MaterialTheme.typography.titleLarge,
                                color = DuospectColors.TextPrimary
                            )
                            IconButton(
                                onClick = requestClose,
                                enabled = !form.isSubmitting,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("entry_drawer_close_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Clear,
                                    contentDescription = "Close",
                                    tint = DuospectColors.TextSecondary
                                )
                            }
                        }

                        EntryStepIndicatorRow(
                            currentStep = form.currentStep,
                            fieldErrors = form.fieldErrors,
                            enabled = !form.isSubmitting,
                            onSelectStep = { step ->
                                focusManager.clearFocus()
                                onFormStepSelected(step)
                            }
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
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = DuospectColors.Hairline)

                    // 2. Animated Directional Step Body (preserves per-step scroll position & draft inputs)
                    Box(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .fillMaxWidth()
                    ) {
                        AnimatedContent(
                            targetState = form.currentStep,
                            transitionSpec = {
                                val forward = targetState.ordinal >= initialState.ordinal
                                (fadeIn(tween(stepDurationMs, easing = DuospectMotion.StandardEasing)) +
                                    slideInHorizontally(tween(stepDurationMs, easing = DuospectMotion.StandardEasing)) { w ->
                                        if (forward) w / 6 else -w / 6
                                    }) togetherWith
                                    (fadeOut(tween(stepDurationMs, easing = DuospectMotion.StandardEasing)) +
                                        slideOutHorizontally(tween(stepDurationMs, easing = DuospectMotion.StandardEasing)) { w ->
                                            if (forward) -w / 6 else w / 6
                                        })
                            },
                            label = "entry_step_body"
                        ) { targetStep ->
                            val stepScroll = stepScrollStates[targetStep] ?: rememberScrollState()
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(stepScroll)
                                    .padding(horizontal = 20.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                when (targetStep) {
                                    EntryFormStep.SPACE_ACTION -> StepSpaceAndActionContent(
                                        form = form,
                                        isEdit = isEdit,
                                        spaces = spaces,
                                        selectedAction = selectedAction,
                                        recentUsageByActionId = recentUsageByActionId,
                                        onSpaceSelected = onSpaceSelected,
                                        onRetryActions = onRetryActions,
                                        onActionQueryChanged = onActionQueryChanged,
                                        onActionFieldFocusChanged = onActionFieldFocusChanged,
                                        onActionSuggestionsDismissed = onActionSuggestionsDismissed,
                                        onActionSuggestionSelected = onActionSuggestionSelected,
                                        onClearSelectedAction = onClearSelectedAction,
                                        onCreateActionFromQuery = onCreateActionFromQuery
                                    )

                                    EntryFormStep.TIME_MODE -> StepTimeAndModeContent(
                                        form = form,
                                        isEdit = isEdit,
                                        zoneId = zoneId,
                                        onPickTarget = { pickerTarget = it },
                                        onModeSelected = onFormModeSelected
                                    )

                                    EntryFormStep.VALUE_LABEL -> StepValueAndLabelContent(
                                        form = form,
                                        actionUnit = actionUnit,
                                        onValueChanged = onFormValueChanged,
                                        onLabelChanged = { value ->
                                            onUpdateForm {
                                                val errs = it.fieldErrors.toMutableMap().apply { remove("label") }
                                                it.copy(labelText = value, fieldErrors = errs)
                                            }
                                        }
                                    )

                                    EntryFormStep.NOTES_METADATA -> StepNotesAndMetadataContent(
                                        form = form,
                                        onNotesChanged = { value ->
                                            onUpdateForm {
                                                val errs = it.fieldErrors.toMutableMap().apply { remove("entry_md") }
                                                it.copy(entryMdText = value, fieldErrors = errs)
                                            }
                                        },
                                        onToggleMetadata = {
                                            onUpdateForm { it.copy(metadataExpanded = !it.metadataExpanded) }
                                        },
                                        onMetadataChanged = { value ->
                                            onUpdateForm {
                                                val errs = it.fieldErrors.toMutableMap().apply { remove("metadata") }
                                                it.copy(metadataText = value, fieldErrors = errs)
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // 3. Stable Footer (Cancel/Back, optional early Create entry when valid, Next / primary Create entry)
                    HorizontalDivider(color = DuospectColors.Hairline)
                    val submitLabel = if (isEdit) "Save changes" else stringResource(R.string.create_entry)
                    val isFirstStep = form.currentStep == EntryFormStep.SPACE_ACTION
                    val isLastStep = form.currentStep == EntryFormStep.NOTES_METADATA

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 12.dp)
                            .testTag("entry_form_footer"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = {
                                focusManager.clearFocus()
                                if (isFirstStep) requestClose() else onPreviousFormStep()
                            },
                            enabled = !form.isSubmitting,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag(if (isFirstStep) "entry_cancel_button" else "entry_back_step_button"),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, DuospectColors.BorderMuted),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = DuospectColors.TextSecondary
                            )
                        ) {
                            Text(if (isFirstStep) "Cancel" else "Back", maxLines = 1)
                        }

                        if (!isLastStep && isReadyToSubmit) {
                            OutlinedButton(
                                onClick = {
                                    focusManager.clearFocus()
                                    onSubmit()
                                },
                                enabled = !form.isSubmitting,
                                modifier = Modifier
                                    .weight(1.15f)
                                    .height(48.dp)
                                    .testTag("save_entry_button"),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, DuospectColors.BorderContrast),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = DuospectColors.TextPrimary
                                )
                            ) {
                                if (form.isSubmitting) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = DuospectColors.TextSecondary
                                    )
                                } else {
                                    Text(submitLabel, maxLines = 1)
                                }
                            }
                        }

                        if (!isLastStep) {
                            Button(
                                onClick = {
                                    focusManager.clearFocus()
                                    onNextFormStep()
                                },
                                enabled = !form.isSubmitting,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("entry_next_step_button"),
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = DuospectColors.PrimaryFill,
                                    contentColor = DuospectColors.OnPrimaryFill,
                                    disabledContainerColor = DuospectColors.SurfaceHover,
                                    disabledContentColor = DuospectColors.TextMuted
                                )
                            ) {
                                Text("Next", maxLines = 1)
                            }
                        } else {
                            Button(
                                onClick = {
                                    focusManager.clearFocus()
                                    onSubmit()
                                },
                                enabled = !form.isSubmitting,
                                modifier = Modifier
                                    .weight(1.35f)
                                    .height(48.dp)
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
                                    Text(submitLabel, maxLines = 1)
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
private fun EntryStepIndicatorRow(
    currentStep: EntryFormStep,
    fieldErrors: Map<String, String>,
    enabled: Boolean,
    onSelectStep: (EntryFormStep) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("entry_step_indicator"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        EntryFormStep.entries.forEach { step ->
            val isCurrent = currentStep == step
            val stepNumber = step.ordinal + 1
            val hasError = when (step) {
                EntryFormStep.SPACE_ACTION -> fieldErrors.containsKey("space") || fieldErrors.containsKey("action")
                EntryFormStep.TIME_MODE -> fieldErrors.containsKey("time")
                EntryFormStep.VALUE_LABEL -> fieldErrors.containsKey("value") || fieldErrors.containsKey("label")
                EntryFormStep.NOTES_METADATA -> fieldErrors.containsKey("entry_md") || fieldErrors.containsKey("metadata")
            }
            val a11yText = buildString {
                append("Step $stepNumber of 4: ${step.title}")
                if (isCurrent) append(", selected")
                if (hasError) append(", needs attention")
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .clickable(enabled = enabled, role = Role.Tab) { onSelectStep(step) }
                    .semantics {
                        selected = isCurrent
                        contentDescription = a11yText
                    }
                    .testTag(step.testTag),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = when {
                        isCurrent -> DuospectColors.PrimaryFill
                        hasError -> DuospectColors.ErrorSurface
                        else -> DuospectColors.SurfaceElevated
                    },
                    border = BorderStroke(
                        1.dp,
                        when {
                            hasError -> DuospectColors.ErrorBorder
                            isCurrent -> DuospectColors.PrimaryFill
                            else -> DuospectColors.Hairline
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    ) {
                        Text(
                            text = "$stepNumber. ${step.shortLabel}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = when {
                                isCurrent -> DuospectColors.OnPrimaryFill
                                hasError -> DuospectColors.ErrorText
                                else -> DuospectColors.TextSecondary
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StepSpaceAndActionContent(
    form: EntryFormState,
    isEdit: Boolean,
    spaces: List<Space>,
    selectedAction: ActionItem?,
    recentUsageByActionId: Map<String, Long>,
    onSpaceSelected: (String) -> Unit,
    onRetryActions: () -> Unit,
    onActionQueryChanged: (String) -> Unit,
    onActionFieldFocusChanged: (Boolean) -> Unit,
    onActionSuggestionsDismissed: () -> Unit,
    onActionSuggestionSelected: (ActionItem) -> Unit,
    onClearSelectedAction: () -> Unit,
    onCreateActionFromQuery: (String) -> Unit
) {
    val focusManager = LocalFocusManager.current

    if (isEdit) {
        val editing = form.editingEntry!!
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
                DetailRow("Space", editing.spaceName)
                DetailRow("Action", editing.entry.action_name ?: editing.entry.action_id)
                DetailRow("Mode", editing.entry.mode.displayLabel)
                DetailRow("Creator", editing.entry.created_by_name ?: editing.entry.created_by)
            }
        }
        return
    }

    // Space selection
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

    // Searchable Action autocomplete field
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val actState = form.actionsState
        val isActionsLoaded = actState is ActionsLoadState.Loaded
        val selectedColor = ActionColorHelper.resolveActionColor(selectedAction)

        OutlinedTextField(
            value = form.actionQueryText,
            onValueChange = onActionQueryChanged,
            enabled = !form.isSubmitting && isActionsLoaded,
            label = { Text("Action") },
            placeholder = {
                Text(
                    when (actState) {
                        ActionsLoadState.Idle -> "Choose a Space first"
                        ActionsLoadState.Loading -> "Loading Actions…"
                        is ActionsLoadState.Error -> "Actions failed to load"
                        is ActionsLoadState.Loaded -> if (actState.actions.isEmpty()) {
                            "Type a new Action name"
                        } else {
                            "Search or create an Action"
                        }
                    }
                )
            },
            singleLine = true,
            leadingIcon = if (selectedAction != null && selectedColor != null) {
                {
                    ActionColorDot(
                        color = selectedColor,
                        sizeDp = 12
                    )
                }
            } else {
                null
            },
            trailingIcon = {
                when {
                    form.selectedActionId != null || form.actionQueryText.isNotEmpty() -> {
                        IconButton(
                            onClick = onClearSelectedAction,
                            enabled = !form.isSubmitting && isActionsLoaded,
                            modifier = Modifier.testTag("clear_action_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Clear,
                                contentDescription = "Clear action",
                                tint = DuospectColors.TextSecondary
                            )
                        }
                    }

                    isActionsLoaded -> {
                        IconButton(
                            onClick = {
                                if (form.actionSuggestionsExpanded) {
                                    onActionSuggestionsDismissed()
                                } else {
                                    onActionFieldFocusChanged(true)
                                }
                            },
                            enabled = !form.isSubmitting,
                            modifier = Modifier.testTag("toggle_action_suggestions_button")
                        ) {
                            Icon(
                                imageVector = if (form.actionSuggestionsExpanded) {
                                    Icons.Default.KeyboardArrowUp
                                } else {
                                    Icons.Default.KeyboardArrowDown
                                },
                                contentDescription = if (form.actionSuggestionsExpanded) {
                                    "Hide action suggestions"
                                } else {
                                    "Show action suggestions"
                                },
                                tint = DuospectColors.TextSecondary
                            )
                        }
                    }
                }
            },
            isError = form.fieldErrors.containsKey("action"),
            colors = monochromeTextFieldColors(),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { focusState ->
                    onActionFieldFocusChanged(focusState.isFocused)
                }
                .testTag("action_autocomplete_input")
        )

        if (selectedAction != null) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = DuospectColors.SurfaceElevated,
                border = BorderStroke(1.dp, DuospectColors.Hairline),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("selected_action_summary")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (selectedColor != null) {
                        ActionColorDot(
                            color = selectedColor,
                            sizeDp = 12,
                            modifier = Modifier.testTag("selected_action_color_dot")
                        )
                    }
                    Text(
                        text = selectedAction.name,
                        style = MaterialTheme.typography.labelLarge,
                        color = DuospectColors.TextPrimary
                    )
                    if (!selectedAction.unit.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = DuospectColors.Surface,
                            border = BorderStroke(1.dp, DuospectColors.Hairline)
                        ) {
                            Text(
                                text = selectedAction.unit,
                                style = MaterialTheme.typography.labelSmall,
                                color = DuospectColors.TextSecondary,
                                modifier = Modifier
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                    .testTag("selected_action_unit_badge")
                            )
                        }
                    }
                }
            }
        }

        when (actState) {
            ActionsLoadState.Idle -> {
                Text(
                    text = "Choose a Space above.",
                    style = MaterialTheme.typography.bodySmall,
                    color = DuospectColors.TextMuted,
                    modifier = Modifier.testTag("actions_idle_hint")
                )
            }

            ActionsLoadState.Loading -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.testTag("actions_loading_row")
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
                        TextButton(
                            onClick = onRetryActions,
                            modifier = Modifier.testTag("retry_actions_button")
                        ) {
                            Text("Retry", color = DuospectColors.TextPrimary)
                        }
                    }
                }
            }

            is ActionsLoadState.Loaded -> {
                val trimmedQuery = form.actionQueryText.trim()
                val suggestions = remember(actState.actions, form.actionQueryText, recentUsageByActionId) {
                    ActionSuggestionEngine.suggestionsFor(
                        actions = actState.actions,
                        rawQuery = form.actionQueryText,
                        recentUsageMsByActionId = recentUsageByActionId,
                        maxInitialCount = 5
                    )
                }
                val hasExactMatch = remember(actState.actions, form.actionQueryText) {
                    ActionSuggestionEngine.hasExactMatch(actState.actions, form.actionQueryText)
                }
                val showCreateRow = trimmedQuery.isNotEmpty() && !hasExactMatch

                if (form.selectedActionId == null && (form.actionSuggestionsExpanded || trimmedQuery.isNotEmpty())) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = DuospectColors.SurfaceElevated,
                        border = BorderStroke(1.dp, DuospectColors.BorderMuted),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("action_suggestions_list")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 220.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            when {
                                actState.actions.isEmpty() -> {
                                    Text(
                                        text = "No Actions yet. Type a name to create one.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = DuospectColors.TextSecondary,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp)
                                            .testTag("actions_empty_box")
                                    )
                                }

                                suggestions.isEmpty() && trimmedQuery.isNotEmpty() -> {
                                    Text(
                                        text = "No Actions matching \"$trimmedQuery\".",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = DuospectColors.TextSecondary,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp)
                                            .testTag("actions_no_match_box")
                                    )
                                }

                                else -> {
                                    suggestions.forEachIndexed { idx, action ->
                                        val actionColor = ActionColorHelper.resolveActionColor(action)
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .defaultMinSize(minHeight = 48.dp)
                                                .clickable(enabled = !form.isSubmitting) {
                                                    onActionSuggestionSelected(action)
                                                    focusManager.clearFocus()
                                                }
                                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                                .testTag("action_suggestion_${action.id}"),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            if (actionColor != null) {
                                                ActionColorDot(
                                                    color = actionColor,
                                                    sizeDp = 12,
                                                    modifier = Modifier.testTag("suggestion_swatch_${action.id}")
                                                )
                                            }
                                            Text(
                                                text = action.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = DuospectColors.TextPrimary,
                                                modifier = Modifier.weight(1f)
                                            )
                                            if (!action.unit.isNullOrBlank()) {
                                                Text(
                                                    text = action.unit,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = DuospectColors.TextMuted
                                                )
                                            }
                                        }
                                        if (idx < suggestions.lastIndex || showCreateRow) {
                                            HorizontalDivider(color = DuospectColors.Hairline)
                                        }
                                    }
                                }
                            }

                            if (showCreateRow) {
                                if (actState.actions.isEmpty() || (suggestions.isEmpty() && trimmedQuery.isNotEmpty())) {
                                    HorizontalDivider(color = DuospectColors.Hairline)
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .clickable(enabled = !form.isSubmitting) {
                                            focusManager.clearFocus()
                                            onCreateActionFromQuery(trimmedQuery)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp)
                                        .testTag("create_action_suggestion_row"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = null,
                                        tint = DuospectColors.TextPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "Create ‘$trimmedQuery’…",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = DuospectColors.TextPrimary
                                    )
                                }
                            }
                        }
                    }
                } else if (actState.actions.isEmpty() && form.selectedActionId == null) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = DuospectColors.SurfaceElevated,
                        border = BorderStroke(1.dp, DuospectColors.BorderMuted),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("actions_empty_box")
                    ) {
                        Text(
                            text = "No Actions yet. Tap Action above to create one.",
                            style = MaterialTheme.typography.bodySmall,
                            color = DuospectColors.TextSecondary,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }
        }
        form.fieldErrors["action"]?.let { FieldErrorText(it) }
    }
}

@Composable
private fun StepTimeAndModeContent(
    form: EntryFormState,
    isEdit: Boolean,
    zoneId: ZoneId,
    onPickTarget: (DateTimePickerTarget) -> Unit,
    onModeSelected: (EntryMode) -> Unit
) {
    val startZdt = remember(form.startInstant, zoneId) { ZonedDateTime.ofInstant(form.startInstant, zoneId) }
    val endZdt = remember(form.endInstant, zoneId) { ZonedDateTime.ofInstant(form.endInstant, zoneId) }
    val durationLabel = remember(form.startInstant, form.endInstant) {
        if (form.endInstant.isBefore(form.startInstant)) "Invalid" else formatExactDuration(form.startInstant, form.endInstant)
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "Time (${zoneId.id})",
            style = MaterialTheme.typography.labelMedium,
            color = DuospectColors.TextSecondary
        )

        DateTimeRow(
            prefix = "Start",
            zdt = startZdt,
            enabled = !form.isSubmitting,
            onPickDate = { onPickTarget(DateTimePickerTarget.START_DATE) },
            onPickTime = { onPickTarget(DateTimePickerTarget.START_TIME) }
        )

        DateTimeRow(
            prefix = "End",
            zdt = endZdt,
            enabled = !form.isSubmitting,
            onPickDate = { onPickTarget(DateTimePickerTarget.END_DATE) },
            onPickTime = { onPickTarget(DateTimePickerTarget.END_TIME) }
        )

        Surface(
            shape = RoundedCornerShape(10.dp),
            color = DuospectColors.SurfaceElevated,
            border = BorderStroke(1.dp, DuospectColors.Hairline),
            modifier = Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {}
                .testTag("entry_form_duration")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Duration",
                    style = MaterialTheme.typography.labelMedium,
                    color = DuospectColors.TextMuted
                )
                Text(
                    text = durationLabel,
                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFamily),
                    color = if (form.endInstant.isBefore(form.startInstant)) DuospectColors.ErrorText else DuospectColors.TextPrimary
                )
            }
        }

        val liveTimeError = form.fieldErrors["time"]
            ?: if (form.endInstant.isBefore(form.startInstant)) {
                "End time must be on or after start time."
            } else {
                null
            }
        liveTimeError?.let { FieldErrorText(it) }
    }

    if (!isEdit) {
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
                        onClick = { onModeSelected(modeOption) },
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
}

@Composable
private fun StepValueAndLabelContent(
    form: EntryFormState,
    actionUnit: String?,
    onValueChanged: (String) -> Unit,
    onLabelChanged: (String) -> Unit
) {
    OutlinedTextField(
        value = form.valueText,
        onValueChange = onValueChanged,
        enabled = !form.isSubmitting,
        label = {
            Text(if (!actionUnit.isNullOrBlank()) "Value ($actionUnit)" else "Value")
        },
        placeholder = { Text("Enter value") },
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

    OutlinedTextField(
        value = form.labelText,
        onValueChange = onLabelChanged,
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
}

@Composable
private fun StepNotesAndMetadataContent(
    form: EntryFormState,
    onNotesChanged: (String) -> Unit,
    onToggleMetadata: () -> Unit,
    onMetadataChanged: (String) -> Unit
) {
    OutlinedTextField(
        value = form.entryMdText,
        onValueChange = onNotesChanged,
        enabled = !form.isSubmitting,
        label = { Text(stringResource(R.string.notes)) },
        minLines = 3,
        maxLines = 6,
        isError = form.fieldErrors.containsKey("entry_md"),
        supportingText = form.fieldErrors["entry_md"]?.let { { Text(it) } },
        colors = monochromeTextFieldColors(),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("entry_notes_input")
    )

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
                    .clickable(onClick = onToggleMetadata)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("metadata_accordion_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Metadata (optional JSON)",
                    style = MaterialTheme.typography.titleSmall,
                    color = DuospectColors.TextSecondary
                )
                Icon(
                    imageVector = if (form.metadataExpanded) {
                        Icons.Default.KeyboardArrowUp
                    } else {
                        Icons.Default.KeyboardArrowDown
                    },
                    contentDescription = if (form.metadataExpanded) "Collapse metadata" else "Expand metadata",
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
                        onValueChange = onMetadataChanged,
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
private fun InlineDateTimePickerView(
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
    val isDateTarget = target == DateTimePickerTarget.START_DATE || target == DateTimePickerTarget.END_DATE
    val initialMillis = zdt.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    val datePickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
    val timePickerState = rememberTimePickerState(
        initialHour = zdt.hour,
        initialMinute = zdt.minute,
        is24Hour = true
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("inline_datetime_picker"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = target.title,
            style = MaterialTheme.typography.titleLarge,
            color = DuospectColors.TextPrimary,
            modifier = Modifier.padding(horizontal = 4.dp)
        )

        if (isDateTarget) {
            DatePicker(
                state = datePickerState,
                title = null,
                headline = null,
                showModeToggle = false,
                colors = DatePickerDefaults.colors(
                    containerColor = DuospectColors.Surface,
                    titleContentColor = DuospectColors.TextPrimary,
                    headlineContentColor = DuospectColors.TextPrimary,
                    weekdayContentColor = DuospectColors.TextMuted,
                    subheadContentColor = DuospectColors.TextSecondary,
                    yearContentColor = DuospectColors.TextPrimary,
                    currentYearContentColor = DuospectColors.TextPrimary,
                    selectedYearContentColor = DuospectColors.OnPrimaryFill,
                    selectedYearContainerColor = DuospectColors.PrimaryFill,
                    dayContentColor = DuospectColors.TextPrimary,
                    selectedDayContentColor = DuospectColors.OnPrimaryFill,
                    selectedDayContainerColor = DuospectColors.PrimaryFill,
                    todayContentColor = DuospectColors.TextPrimary,
                    todayDateBorderColor = DuospectColors.BorderStrong
                )
            )
        } else {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                TimePicker(
                    state = timePickerState,
                    colors = TimePickerDefaults.colors(
                        clockDialColor = DuospectColors.SurfaceElevated,
                        selectorColor = DuospectColors.PrimaryFill,
                        containerColor = DuospectColors.Surface,
                        timeSelectorSelectedContainerColor = DuospectColors.PrimaryFill,
                        timeSelectorSelectedContentColor = DuospectColors.OnPrimaryFill,
                        timeSelectorUnselectedContainerColor = DuospectColors.SurfaceElevated,
                        timeSelectorUnselectedContentColor = DuospectColors.TextPrimary
                    )
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("inline_picker_cancel_button"),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, DuospectColors.BorderMuted),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = DuospectColors.TextSecondary)
            ) {
                Text("Cancel")
            }
            Button(
                onClick = {
                    val initialDate = zdt.toLocalDate()
                    val initialHour = zdt.hour
                    val initialMinute = zdt.minute
                    if (isDateTarget) {
                        val selectedMillis = datePickerState.selectedDateMillis
                        if (selectedMillis != null) {
                            val chosenDate = Instant.ofEpochMilli(selectedMillis)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                            if (chosenDate == initialDate) {
                                onDismiss()
                            } else {
                                // Date-only edit preserves exact local time including seconds & nanos.
                                val updated = ZonedDateTime.of(chosenDate, zdt.toLocalTime(), zoneId).toInstant()
                                if (target == DateTimePickerTarget.START_DATE) {
                                    onApplyStart(updated)
                                } else {
                                    onApplyEnd(updated)
                                }
                            }
                        } else {
                            onDismiss()
                        }
                    } else {
                        if (timePickerState.hour == initialHour && timePickerState.minute == initialMinute) {
                            // Unchanged HH:mm preserves exact original instant including seconds & nanos.
                            onDismiss()
                        } else {
                            val updatedTime = LocalTime.of(timePickerState.hour, timePickerState.minute, 0, 0)
                            val updated = ZonedDateTime.of(initialDate, updatedTime, zoneId).toInstant()
                            if (target == DateTimePickerTarget.START_TIME) {
                                onApplyStart(updated)
                            } else {
                                onApplyEnd(updated)
                            }
                        }
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("inline_picker_apply_button"),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = DuospectColors.PrimaryFill,
                    contentColor = DuospectColors.OnPrimaryFill
                )
            ) {
                Text("Apply")
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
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
    if (start == end) return "0s (instant)"
    val duration = Duration.between(start, end)
    val totalSec = duration.seconds.coerceAtLeast(0L)
    if (totalSec == 0L) {
        val millis = duration.toMillis().coerceAtLeast(0L)
        return if (millis > 0L) "${millis}ms" else "<1s"
    }
    val hours = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return buildList {
        if (hours > 0L) add("${hours}h")
        if (mins > 0L) add("${mins}m")
        if (secs > 0L) add("${secs}s")
    }.joinToString(" ")
}
