package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.domain.DailySummaryEngine
import com.example.domain.DailySummaryState
import com.example.ui.theme.DuospectColors

@Composable
fun DailySummaryBar(
    summary: DailySummaryState,
    modifier: Modifier = Modifier
) {
    val stopsArray = remember(summary.gradientStops) {
        if (summary.gradientStops.size >= 2) {
            summary.gradientStops.map { it.fraction to it.color }.toTypedArray()
        } else {
            arrayOf(0f to DuospectColors.Background, 1f to DuospectColors.Background)
        }
    }
    val horizontalBrush = remember(stopsArray) {
        Brush.horizontalGradient(colorStops = stopsArray)
    }
    val verticalFadeBrush = remember {
        Brush.verticalGradient(
            0f to DuospectColors.Background.copy(alpha = 0.25f),
            0.35f to Color.Transparent,
            0.72f to Color.Transparent,
            1f to DuospectColors.Background
        )
    }

    val talkBackSummary = remember(
        summary.date,
        summary.isLoading,
        summary.prospect.totalDurationMs,
        summary.retrospect.totalDurationMs
    ) {
        if (summary.isLoading) {
            "Daily summary loading for ${summary.date}"
        } else {
            val prospectLabel = DailySummaryEngine.formatSummaryDuration(summary.prospect.totalDurationMs)
            val retrospectLabel = DailySummaryEngine.formatSummaryDuration(summary.retrospect.totalDurationMs)
            "Daily summary for ${summary.date}: Prospect $prospectLabel, Retrospect $retrospectLabel"
        }
    }

    // Generous breathing room below status bar with one continuous gradient field
    // (no visible labels, numbers, bars, or track outlines).
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(DuospectColors.Background)
            .padding(top = 12.dp, bottom = 10.dp)
            .height(28.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = talkBackSummary
            }
            .testTag("daily_summary_bar")
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .testTag("daily_summary_gradient")
        ) {
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            drawRect(brush = horizontalBrush)
            drawRect(brush = verticalFadeBrush)
        }
    }
}
