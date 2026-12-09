package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.EntryMode
import com.example.data.model.Space
import com.example.data.model.SpaceEntry
import com.example.domain.ActionColorHelper
import com.example.domain.EntrySearchEngine
import com.example.domain.SearchMatchResult
import com.example.domain.SpaceDisplayMode
import com.example.ui.EntrySearchUiState
import com.example.ui.theme.DuospectColors
import com.example.ui.theme.DuospectMotion
import com.example.ui.theme.rememberReducedMotionEnabled
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val SEARCH_DATE_FMT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault())
private val SEARCH_SHORT_DATE_FMT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d", Locale.getDefault())
private val SEARCH_TIME_HH_MM: DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm", Locale.US)
private val SEARCH_TIME_HH_MM_SS: DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)

private enum class SearchRangePickerTarget {
    START,
    END
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchEntriesSheet(
    state: EntrySearchUiState,
    spaces: List<Space>,
    spaceModes: Map<String, SpaceDisplayMode>,
    actionColorsById: Map<String, Color>,
    zoneId: ZoneId,
    onQueryChanged: (String) -> Unit,
    onRangeChanged: (LocalDate, LocalDate) -> Unit,
    onRetry: () -> Unit,
    onSelectResult: (SpaceEntry, Int, Int) -> Unit,
    onDismiss: () -> Unit
) {
    if (!state.isOpen) return

    val modalSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showRangePicker by remember(state.sessionToken) { mutableStateOf(false) }
    val reducedMotion = rememberReducedMotionEnabled()
    val durationMs = DuospectMotion.effectiveDurationMs(DuospectMotion.SHEET_CONTENT_DURATION_MS, reducedMotion)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = modalSheetState,
        containerColor = DuospectColors.Surface,
        contentColor = DuospectColors.TextPrimary
    ) {
        BackHandler(enabled = true) {
            if (showRangePicker) {
                showRangePicker = false
            } else {
                onDismiss()
            }
        }

        AnimatedContent(
            targetState = showRangePicker,
            transitionSpec = {
                fadeIn(tween(durationMs, easing = DuospectMotion.StandardEasing)) togetherWith
                    fadeOut(tween(durationMs, easing = DuospectMotion.StandardEasing))
            },
            label = "search_sheet_content"
        ) { inRangePicker ->
            if (inRangePicker) {
                SearchRangePickerSubView(
                    initialStartDate = state.startDate,
                    initialEndDate = state.endDate,
                    onCancel = { showRangePicker = false },
                    onApply = { chosenStart, chosenEnd ->
                        showRangePicker = false
                        onRangeChanged(chosenStart, chosenEnd)
                    }
                )
            } else {
                SearchEntriesMainContent(
                    state = state,
                    spaces = spaces,
                    spaceModes = spaceModes,
                    actionColorsById = actionColorsById,
                    zoneId = zoneId,
                    onQueryChanged = onQueryChanged,
                    onRangeChanged = onRangeChanged,
                    onOpenCustomRange = { showRangePicker = true },
                    onRetry = onRetry,
                    onSelectResult = onSelectResult,
                    onDismiss = onDismiss
                )
            }
        }
    }
}

@Composable
private fun SearchEntriesMainContent(
    state: EntrySearchUiState,
    spaces: List<Space>,
    spaceModes: Map<String, SpaceDisplayMode>,
    actionColorsById: Map<String, Color>,
    zoneId: ZoneId,
    onQueryChanged: (String) -> Unit,
    onRangeChanged: (LocalDate, LocalDate) -> Unit,
    onOpenCustomRange: () -> Unit,
    onRetry: () -> Unit,
    onSelectResult: (SpaceEntry, Int, Int) -> Unit,
    onDismiss: () -> Unit
) {
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = state.savedScrollIndex,
        initialFirstVisibleItemScrollOffset = state.savedScrollOffset
    )

    LaunchedEffect(state.sessionToken, state.isOpen) {
        if (state.isOpen) {
            runCatching { focusRequester.requestFocus() }
            keyboardController?.show()
        }
    }

    val daysCount = EntrySearchEngine.inclusiveDaysCount(state.startDate, state.endDate)
    val rangeLabel = remember(state.startDate, state.endDate) {
        if (state.startDate.year == state.endDate.year) {
            "${state.startDate.format(SEARCH_SHORT_DATE_FMT)} – ${state.endDate.format(SEARCH_DATE_FMT)}"
        } else {
            "${state.startDate.format(SEARCH_DATE_FMT)} – ${state.endDate.format(SEARCH_DATE_FMT)}"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 20.dp, vertical = 4.dp)
            .testTag("search_entries_sheet"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.search_entries),
                style = MaterialTheme.typography.titleLarge,
                color = DuospectColors.TextPrimary
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("search_close_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.close_search),
                    tint = DuospectColors.TextSecondary
                )
            }
        }

        // Focused Search Query Input
        OutlinedTextField(
            value = state.query,
            onValueChange = onQueryChanged,
            singleLine = true,
            placeholder = {
                Text(
                    text = stringResource(R.string.search_entries_placeholder),
                    style = MaterialTheme.typography.bodyMedium,
                    color = DuospectColors.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = null,
                    tint = DuospectColors.TextSecondary
                )
            },
            trailingIcon = {
                if (state.query.isNotEmpty()) {
                    IconButton(
                        onClick = { onQueryChanged("") },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("search_clear_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Clear,
                            contentDescription = stringResource(R.string.clear_search),
                            tint = DuospectColors.TextSecondary
                        )
                    }
                }
            },
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = DuospectColors.TextPrimary,
                unfocusedTextColor = DuospectColors.TextPrimary,
                focusedBorderColor = DuospectColors.BorderContrast,
                unfocusedBorderColor = DuospectColors.BorderMuted,
                cursorColor = DuospectColors.TextPrimary
            ),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester)
                .testTag("search_query_input")
        )

        // Clearly displayed active search range + quick presets + custom range picker trigger
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("search_range_bar"),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CalendarToday,
                        contentDescription = null,
                        tint = DuospectColors.TextSecondary,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "$rangeLabel ($daysCount ${if (daysCount == 1L) "day" else "days"})",
                        style = MaterialTheme.typography.labelLarge,
                        color = DuospectColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("search_range_label")
                    )
                }
                TextButton(
                    onClick = onOpenCustomRange,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 40.dp)
                        .testTag("search_custom_range_button")
                ) {
                    Text(
                        text = "Change range",
                        style = MaterialTheme.typography.labelLarge,
                        color = DuospectColors.TextPrimary
                    )
                }
            }

            val anchor = state.anchorDate
            val preset7Start = anchor.minusDays(3)
            val preset7End = anchor.plusDays(3)
            val preset30Start = anchor.minusDays(15)
            val preset30End = anchor.plusDays(14)
            val preset90Start = anchor.minusDays(45)
            val preset90End = anchor.plusDays(44)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RangePresetChip(
                    label = "7 days",
                    selected = state.startDate == preset7Start && state.endDate == preset7End,
                    testTag = "search_range_chip_7d",
                    onClick = { onRangeChanged(preset7Start, preset7End) }
                )
                RangePresetChip(
                    label = "30 days",
                    selected = state.startDate == preset30Start && state.endDate == preset30End,
                    testTag = "search_range_chip_30d",
                    onClick = { onRangeChanged(preset30Start, preset30End) }
                )
                RangePresetChip(
                    label = "90 days",
                    selected = state.startDate == preset90Start && state.endDate == preset90End,
                    testTag = "search_range_chip_90d",
                    onClick = { onRangeChanged(preset90Start, preset90End) }
                )
            }
        }

        if (!state.rangeError.isNullOrBlank()) {
            Text(
                text = state.rangeError,
                style = MaterialTheme.typography.bodySmall,
                color = DuospectColors.ErrorText,
                modifier = Modifier.testTag("search_range_error")
            )
        }

        if (state.isLoading) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("search_loading_indicator"),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = DuospectColors.TextPrimary,
                    trackColor = DuospectColors.SurfaceElevated
                )
                Text(
                    text = if (state.totalSpaces > 0) {
                        "Loading spaces (${state.completedSpaces}/${state.totalSpaces})…"
                    } else {
                        "Loading entries…"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = DuospectColors.TextSecondary
                )
            }
        }

        if (state.failedSpaces.isNotEmpty()) {
            val failedNames = state.failedSpaces.joinToString(", ") { it.spaceName }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = DuospectColors.WarningSurface,
                border = BorderStroke(1.dp, DuospectColors.WarningBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("search_partial_failure_banner")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Failed to load: $failedNames",
                        style = MaterialTheme.typography.bodySmall,
                        color = DuospectColors.WarningText,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = onRetry,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 40.dp)
                            .testTag("search_retry_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = DuospectColors.TextPrimary
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.retry),
                            color = DuospectColors.TextPrimary
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = DuospectColors.Hairline)

        when {
            spaces.isEmpty() -> {
                SearchStatusBox(
                    text = stringResource(R.string.no_spaces_title),
                    testTag = "search_no_spaces"
                )
            }

            state.query.isBlank() -> {
                val hint = if (state.isLoading && state.recordsInRange.isEmpty()) {
                    "Fetching entries across $rangeLabel…"
                } else {
                    "Type to search ${state.recordsInRange.size} loaded entries across $rangeLabel."
                }
                SearchStatusBox(
                    text = hint,
                    testTag = "search_idle_hint"
                )
            }

            state.results.isEmpty() && state.isLoading -> {
                SearchStatusBox(
                    text = "Searching entries for \"${state.query}\"…",
                    testTag = "search_searching_empty"
                )
            }

            state.results.isEmpty() && state.failedSpaces.isNotEmpty() -> {
                SearchStatusBox(
                    text = "No matches in loaded spaces. Some spaces failed to load—tap Retry above to check them.",
                    testTag = "search_failed_empty_results"
                )
            }

            state.results.isEmpty() -> {
                SearchStatusBox(
                    text = "No entries matching \"${state.query}\" in $rangeLabel.",
                    testTag = "search_empty_results"
                )
            }

            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 160.dp, max = 400.dp)
                        .testTag("search_results_list"),
                    contentPadding = PaddingValues(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(
                        items = state.results,
                        key = { it.record.spaceEntry.entry.id }
                    ) { match ->
                        SearchResultCard(
                            match = match,
                            spaceMode = spaceModes[match.record.spaceEntry.entry.space_id]
                                ?: SpaceDisplayMode.ON,
                            actionColor = actionColorsById[match.record.spaceEntry.entry.action_id],
                            zoneId = zoneId,
                            onClick = {
                                onSelectResult(
                                    match.record.spaceEntry,
                                    listState.firstVisibleItemIndex,
                                    listState.firstVisibleItemScrollOffset
                                )
                            }
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun RangePresetChip(
    label: String,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, maxLines = 1) },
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
        ),
        modifier = Modifier
            .defaultMinSize(minHeight = 40.dp)
            .testTag(testTag)
    )
}

@Composable
private fun SearchStatusBox(
    text: String,
    testTag: String
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp, horizontal = 8.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = DuospectColors.TextSecondary
        )
    }
}

@Composable
private fun SearchResultCard(
    match: SearchMatchResult,
    spaceMode: SpaceDisplayMode,
    actionColor: Color?,
    zoneId: ZoneId,
    onClick: () -> Unit
) {
    val rec = match.record
    val entry = rec.spaceEntry.entry
    val hasLabel = !entry.label.isNullOrBlank()
    val actionTitle = entry.action_name?.takeIf { it.isNotBlank() } ?: entry.action_id
    val primaryTitle = if (hasLabel) entry.label!! else actionTitle
    val isProspect = entry.mode == EntryMode.PROSPECT
    val palette = ActionColorHelper.computeCardPalette(
        actionColor = actionColor,
        isProspect = isProspect
    )

    val startZdt = remember(rec.startMs, zoneId) { ZonedDateTime.ofInstant(rec.startInstant, zoneId) }
    val endZdt = remember(rec.endMs, zoneId) { ZonedDateTime.ofInstant(rec.endInstant, zoneId) }
    val timeSummary = remember(rec.startMs, rec.endMs, zoneId) {
        val durSec = Duration.between(rec.startInstant, rec.endInstant).seconds.coerceAtLeast(0L)
        val showSeconds = rec.isZeroDuration || durSec < 60L ||
            startZdt.second != 0 || endZdt.second != 0
        val fmt = if (showSeconds) SEARCH_TIME_HH_MM_SS else SEARCH_TIME_HH_MM
        when {
            rec.isZeroDuration -> "${startZdt.format(SEARCH_SHORT_DATE_FMT)} · ${startZdt.format(SEARCH_TIME_HH_MM_SS)}"
            startZdt.toLocalDate() != endZdt.toLocalDate() ->
                "${startZdt.format(SEARCH_SHORT_DATE_FMT)} ${startZdt.format(fmt)} – ${endZdt.format(SEARCH_SHORT_DATE_FMT)} ${endZdt.format(fmt)}"
            else -> "${startZdt.format(SEARCH_SHORT_DATE_FMT)} · ${startZdt.format(fmt)}–${endZdt.format(fmt)}"
        }
    }

    val spaceDisplay = when (spaceMode) {
        SpaceDisplayMode.OFF -> "${rec.spaceEntry.spaceName} (Off)"
        SpaceDisplayMode.BLOCK -> "${rec.spaceEntry.spaceName} (Block)"
        SpaceDisplayMode.ON -> rec.spaceEntry.spaceName
    }
    val secondaryLine = if (hasLabel) {
        "$spaceDisplay · $actionTitle · $timeSummary"
    } else {
        "$spaceDisplay · $timeSummary"
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.fillColor,
        border = BorderStroke(1.dp, palette.borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clickable(onClick = onClick)
            .testTag("search_result_${entry.id}")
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
                    if (actionColor != null) {
                        ActionColorDot(color = actionColor, sizeDp = 10)
                    }
                    Text(
                        text = primaryTitle,
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.titleColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                SearchModeBadge(mode = entry.mode)
            }

            Text(
                text = secondaryLine,
                style = MaterialTheme.typography.bodySmall,
                color = palette.secondaryColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            if (!match.noteSnippet.isNullOrBlank()) {
                Text(
                    text = match.noteSnippet,
                    style = MaterialTheme.typography.bodySmall,
                    color = DuospectColors.TextMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SearchModeBadge(mode: EntryMode) {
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchRangePickerSubView(
    initialStartDate: LocalDate,
    initialEndDate: LocalDate,
    onCancel: () -> Unit,
    onApply: (LocalDate, LocalDate) -> Unit
) {
    var activeTarget by remember { mutableStateOf(SearchRangePickerTarget.START) }
    var draftStart by remember(initialStartDate) { mutableStateOf(initialStartDate) }
    var draftEnd by remember(initialEndDate) { mutableStateOf(initialEndDate) }
    var validationError by remember { mutableStateOf<String?>(null) }

    val startPickerState = rememberDatePickerState(
        initialSelectedDateMillis = initialStartDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    )
    val endPickerState = rememberDatePickerState(
        initialSelectedDateMillis = initialEndDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    )

    LaunchedEffect(startPickerState.selectedDateMillis) {
        val millis = startPickerState.selectedDateMillis ?: return@LaunchedEffect
        draftStart = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
        validationError = null
    }
    LaunchedEffect(endPickerState.selectedDateMillis) {
        val millis = endPickerState.selectedDateMillis ?: return@LaunchedEffect
        draftEnd = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
        validationError = null
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("search_range_picker"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Search date range",
            style = MaterialTheme.typography.titleLarge,
            color = DuospectColors.TextPrimary
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            RangeTargetButton(
                label = "Start: ${draftStart.format(SEARCH_DATE_FMT)}",
                selected = activeTarget == SearchRangePickerTarget.START,
                testTag = "search_range_start_tab",
                modifier = Modifier.weight(1f),
                onClick = { activeTarget = SearchRangePickerTarget.START }
            )
            RangeTargetButton(
                label = "End: ${draftEnd.format(SEARCH_DATE_FMT)}",
                selected = activeTarget == SearchRangePickerTarget.END,
                testTag = "search_range_end_tab",
                modifier = Modifier.weight(1f),
                onClick = { activeTarget = SearchRangePickerTarget.END }
            )
        }

        val activeState = if (activeTarget == SearchRangePickerTarget.START) {
            startPickerState
        } else {
            endPickerState
        }

        DatePicker(
            state = activeState,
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

        if (!validationError.isNullOrBlank()) {
            Text(
                text = validationError!!,
                style = MaterialTheme.typography.bodySmall,
                color = DuospectColors.ErrorText,
                modifier = Modifier.testTag("search_range_picker_error")
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("search_range_cancel_button"),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, DuospectColors.BorderMuted),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = DuospectColors.TextSecondary)
            ) {
                Text("Cancel")
            }
            Button(
                onClick = {
                    if (draftEnd.isBefore(draftStart)) {
                        validationError = "End date must be on or after start date."
                    } else {
                        onApply(draftStart, draftEnd)
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("search_range_apply_button"),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = DuospectColors.PrimaryFill,
                    contentColor = DuospectColors.OnPrimaryFill
                )
            ) {
                Text("Apply")
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
    }
}

@Composable
private fun RangeTargetButton(
    label: String,
    selected: Boolean,
    testTag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) DuospectColors.PrimaryFill else DuospectColors.SurfaceElevated,
        border = BorderStroke(
            1.dp,
            if (selected) DuospectColors.PrimaryFill else DuospectColors.BorderMuted
        ),
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag(testTag)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) DuospectColors.OnPrimaryFill else DuospectColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
