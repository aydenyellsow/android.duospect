package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.ActionColorHelper
import com.example.ui.theme.DuospectColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HexColorPickerSection(
    title: String,
    hexInput: String,
    errorMessage: String?,
    enabled: Boolean,
    previewTitle: String,
    fallbackLabel: String,
    sectionTag: String,
    clearButtonTag: String,
    swatchTagPrefix: String,
    hexInputTag: String,
    previewTag: String,
    fieldColors: TextFieldColors,
    onHexChanged: (String) -> Unit,
    onClear: () -> Unit,
    isProspectPreview: Boolean = false
) {
    val previewHex = ActionColorHelper.normalizeHexInput(hexInput)
    val previewColor = ActionColorHelper.parseComposeColor(previewHex)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(sectionTag),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = DuospectColors.TextSecondary
            )
            if (hexInput.isNotBlank()) {
                TextButton(
                    onClick = onClear,
                    enabled = enabled,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag(clearButtonTag)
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
                        .clickable(enabled = enabled) { onHexChanged(hex) }
                        .testTag("${swatchTagPrefix}_$hex"),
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
            value = hexInput,
            onValueChange = onHexChanged,
            enabled = enabled,
            label = { Text("Hex color (e.g. #64A8FF)") },
            placeholder = { Text("#64A8FF") },
            singleLine = true,
            isError = errorMessage != null,
            supportingText = errorMessage?.let { { Text(it) } },
            colors = fieldColors,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(hexInputTag)
        )

        val palette = ActionColorHelper.computeCardPalette(previewColor, isProspect = isProspectPreview)
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = palette.fillColor,
            border = BorderStroke(1.dp, palette.borderColor),
            modifier = Modifier
                .fillMaxWidth()
                .testTag(previewTag)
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
                    text = if (previewHex != null) {
                        "$previewTitle ($previewHex)"
                    } else {
                        "$previewTitle ($fallbackLabel)"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.titleColor,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                )
            }
        }
    }
}
