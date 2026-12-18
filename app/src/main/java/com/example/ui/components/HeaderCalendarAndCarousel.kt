package com.example.ui.components

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.DuospectColors
import com.example.ui.theme.DuospectMotion
import com.example.ui.theme.rememberReducedMotionEnabled
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

object HeaderCarouselTokens {
    const val PAGE_CURRENT = 0
    const val PAGE_ACTIVITY = 1
    const val ROTATION_INTERVAL_MS = 6_000L
}

private val MONTH_YEAR_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())

@Composable
fun rememberTouchExplorationEnabled(): Boolean {
    val context = LocalContext.current
    val am = remember(context) {
        context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
    }
    var enabled by remember(am) {
        mutableStateOf(am != null && am.isEnabled && am.isTouchExplorationEnabled)
    }
    DisposableEffect(am) {
        if (am == null) return@DisposableEffect onDispose {}
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { isTouchExploration ->
            enabled = am.isEnabled && isTouchExploration
        }
        am.addTouchExplorationStateChangeListener(listener)
        onDispose {
            am.removeTouchExplorationStateChangeListener(listener)
        }
    }
    return enabled
}

@Composable
fun AnchoredDateHeaderAndCalendar(
    activeDate: LocalDate,
    todayDate: LocalDate,
    dateLabel: String,
    isCalendarExpanded: Boolean,
    maxAvailableHeight: Dp,
    backdropState: TimelineBackdropState?,
    useBackdropBlur: Boolean,
    onToggleCalendar: () -> Unit,
    onDismissCalendar: () -> Unit,
    onSelectDate: (LocalDate) -> Unit,
    modifier: Modifier = Modifier
) {
    val reducedMotion = rememberReducedMotionEnabled()
    val isBrowsingOtherDay = activeDate != todayDate
    val expandDurationMs = DuospectMotion.effectiveDurationMs(220, reducedMotion)

    if (isCalendarExpanded) {
        BackHandler(enabled = true) {
            onDismissCalendar()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (isCalendarExpanded) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismissCalendar
                    )
                    .testTag("calendar_dismiss_scrim")
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = DuospectHeaderTokens.FadeOverlap + 6.dp, end = 12.dp, start = 62.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            val dateDescription = if (isBrowsingOtherDay) {
                "Browsing $dateLabel. Tap to ${if (isCalendarExpanded) "close" else "open"} calendar"
            } else {
                "Select date, currently $dateLabel"
            }
            FrostedPillSurface(
                onClick = onToggleCalendar,
                backdropState = backdropState,
                useBackdropBlur = useBackdropBlur,
                shape = CircleShape,
                borderColor = if (isCalendarExpanded || isBrowsingOtherDay) {
                    DuospectColors.BorderStrong.copy(alpha = 0.95f)
                } else {
                    DuospectColors.BorderMuted.copy(alpha = 0.85f)
                },
                shadowElevation = 3.dp,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = dateDescription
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
                        tint = if (isBrowsingOtherDay) DuospectColors.TextPrimary else DuospectColors.TextSecondary,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = dateLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = DuospectColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Icon(
                        imageVector = if (isCalendarExpanded) {
                            Icons.Outlined.KeyboardArrowUp
                        } else {
                            Icons.Outlined.KeyboardArrowDown
                        },
                        contentDescription = null,
                        tint = DuospectColors.TextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            AnimatedVisibility(
                visible = isCalendarExpanded,
                enter = fadeIn(tween(expandDurationMs, easing = DuospectMotion.StandardEasing)) +
                    expandVertically(
                        animationSpec = tween(expandDurationMs, easing = DuospectMotion.StandardEasing),
                        expandFrom = Alignment.Top
                    ),
                exit = fadeOut(tween(expandDurationMs, easing = DuospectMotion.StandardEasing)) +
                    shrinkVertically(
                        animationSpec = tween(expandDurationMs, easing = DuospectMotion.StandardEasing),
                        shrinkTowards = Alignment.Top
                    )
            ) {
                InlineCalendarDropdown(
                    selectedDate = activeDate,
                    todayDate = todayDate,
                    maxCalendarHeight = (maxAvailableHeight - 136.dp).coerceAtLeast(220.dp),
                    onSelectDate = onSelectDate
                )
            }
        }
    }
}

@Composable
private fun InlineCalendarDropdown(
    selectedDate: LocalDate,
    todayDate: LocalDate,
    maxCalendarHeight: Dp,
    onSelectDate: (LocalDate) -> Unit
) {
    var displayedMonth by remember(selectedDate) { mutableStateOf(YearMonth.from(selectedDate)) }
    val firstDayOfWeek = remember { WeekFields.of(Locale.getDefault()).firstDayOfWeek }
    val weekdayHeaders = remember(firstDayOfWeek) {
        (0 until 7).map { offset ->
            val dow = DayOfWeek.of(((firstDayOfWeek.value - 1 + offset) % 7) + 1)
            dow.getDisplayName(TextStyle.NARROW, Locale.getDefault())
        }
    }
    val calendarDays = remember(displayedMonth, firstDayOfWeek) {
        buildMonthGridDays(displayedMonth, firstDayOfWeek)
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = DuospectColors.Surface,
        border = BorderStroke(1.dp, DuospectColors.BorderStrong),
        shadowElevation = 10.dp,
        modifier = Modifier
            .widthIn(min = 280.dp, max = 356.dp)
            .heightIn(max = maxCalendarHeight)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
            .testTag("inline_calendar_panel")
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CalendarMonthGrid(
                displayedMonth = displayedMonth,
                selectedDate = selectedDate,
                todayDate = todayDate,
                weekdayHeaders = weekdayHeaders,
                calendarDays = calendarDays,
                onPrevMonth = { displayedMonth = displayedMonth.minusMonths(1) },
                onNextMonth = { displayedMonth = displayedMonth.plusMonths(1) },
                onSelectDate = onSelectDate,
                dayTagPrefix = "calendar_day_"
            )
        }
    }
}

@Composable
fun CalendarMonthGrid(
    displayedMonth: YearMonth,
    selectedDate: LocalDate,
    todayDate: LocalDate,
    weekdayHeaders: List<String>,
    calendarDays: List<LocalDate>,
    onPrevMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onSelectDate: (LocalDate) -> Unit,
    dayTagPrefix: String = "calendar_day_"
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        IconButton(
            onClick = onPrevMonth,
            modifier = Modifier
                .size(48.dp)
                .testTag("calendar_prev_month")
        ) {
            Icon(
                imageVector = Icons.Outlined.ChevronLeft,
                contentDescription = stringResource(R.string.previous_month),
                tint = DuospectColors.TextPrimary
            )
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = displayedMonth.atDay(1).format(MONTH_YEAR_FORMATTER),
                style = MaterialTheme.typography.titleSmall,
                color = DuospectColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        IconButton(
            onClick = onNextMonth,
            modifier = Modifier
                .size(48.dp)
                .testTag("calendar_next_month")
        ) {
            Icon(
                imageVector = Icons.Outlined.ChevronRight,
                contentDescription = stringResource(R.string.next_month),
                tint = DuospectColors.TextPrimary
            )
        }
    }

    if (selectedDate != todayDate || displayedMonth != YearMonth.from(todayDate)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(
                onClick = { onSelectDate(todayDate) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 40.dp)
                    .testTag("calendar_today_button")
            ) {
                Text(
                    text = stringResource(R.string.today),
                    style = MaterialTheme.typography.labelLarge,
                    color = DuospectColors.TextPrimary
                )
            }
        }
    }

    Row(modifier = Modifier.fillMaxWidth()) {
        for (header in weekdayHeaders) {
            Text(
                text = header,
                style = MaterialTheme.typography.labelMedium,
                color = DuospectColors.TextMuted,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.weight(1f)
            )
        }
    }

    calendarDays.chunked(7).forEach { week ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            for (day in week) {
                val isInMonth = YearMonth.from(day) == displayedMonth
                val isSelected = day == selectedDate
                val isToday = day == todayDate

                val containerColor = when {
                    isSelected -> DuospectColors.PrimaryFill
                    else -> Color.Transparent
                }
                val textColor = when {
                    isSelected -> DuospectColors.OnPrimaryFill
                    isInMonth -> DuospectColors.TextPrimary
                    else -> DuospectColors.TextMuted.copy(alpha = 0.45f)
                }
                val borderMod = if (isToday && !isSelected) {
                    Modifier.border(1.dp, DuospectColors.BorderContrast, CircleShape)
                } else {
                    Modifier
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp)
                        .clip(CircleShape)
                        .background(containerColor)
                        .then(borderMod)
                        .clickable(role = Role.Button) {
                            onSelectDate(day)
                        }
                        .semantics {
                            contentDescription = day.toString()
                        }
                        .testTag("$dayTagPrefix$day"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = day.dayOfMonth.toString(),
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = if (isSelected || isToday) FontWeight.SemiBold else FontWeight.Normal
                        ),
                        color = textColor,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

fun buildMonthGridDays(month: YearMonth, firstDayOfWeek: DayOfWeek): List<LocalDate> {
    val firstOfMonth = month.atDay(1)
    val diff = (firstOfMonth.dayOfWeek.value - firstDayOfWeek.value + 7) % 7
    val gridStart = firstOfMonth.minusDays(diff.toLong())
    val lastOfMonth = month.atEndOfMonth()
    val daysNeeded = diff + lastOfMonth.dayOfMonth
    val totalCells = if (daysNeeded <= 35) 35 else 42
    return List(totalCells) { offset -> gridStart.plusDays(offset.toLong()) }
}
