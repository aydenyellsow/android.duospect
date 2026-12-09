package com.example.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object DuospectIcons {

    val CalendarPlus: ImageVector by lazy {
        ImageVector.Builder(
            name = "CalendarPlus",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            val strokeBrush = SolidColor(Color.Black)

            // Rounded outer calendar body (x: 3.5..20.5, y: 4.5..20.5)
            path(
                stroke = strokeBrush,
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(5.5f, 4.5f)
                horizontalLineTo(18.5f)
                quadTo(20.5f, 4.5f, 20.5f, 6.5f)
                verticalLineTo(18.5f)
                quadTo(20.5f, 20.5f, 18.5f, 20.5f)
                horizontalLineTo(5.5f)
                quadTo(3.5f, 20.5f, 3.5f, 18.5f)
                verticalLineTo(6.5f)
                quadTo(3.5f, 4.5f, 5.5f, 4.5f)
                close()
            }

            // Calendar binding rings + header divider
            path(
                stroke = strokeBrush,
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(8f, 2.5f)
                verticalLineTo(6f)
                moveTo(16f, 2.5f)
                verticalLineTo(6f)
                moveTo(3.5f, 9.5f)
                horizontalLineTo(20.5f)
            }

            // Plus glyph inside calendar body
            path(
                stroke = strokeBrush,
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 12f)
                verticalLineTo(18f)
                moveTo(9f, 15f)
                horizontalLineTo(15f)
            }
        }.build()
    }
}
