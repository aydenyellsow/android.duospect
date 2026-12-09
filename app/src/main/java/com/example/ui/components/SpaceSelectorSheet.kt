package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.Space
import com.example.domain.SpaceDisplayMode
import com.example.ui.theme.DuospectColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpaceSelectorSheet(
    spaces: List<Space>,
    spaceModes: Map<String, SpaceDisplayMode>,
    onSelectMode: (spaceId: String, mode: SpaceDisplayMode) -> Unit,
    onOpenSpaceManager: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = DuospectColors.Surface,
        contentColor = DuospectColors.TextPrimary
    ) {
        BackHandler(enabled = true) {
            onDismiss()
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .testTag("space_selector_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.spaces),
                    style = MaterialTheme.typography.titleLarge,
                    color = DuospectColors.TextPrimary
                )
                Text(
                    text = "Show individual entries (On), continuous blocks (Block), or hide (Off).",
                    style = MaterialTheme.typography.bodySmall,
                    color = DuospectColors.TextSecondary
                )
            }

            if (spaces.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = DuospectColors.SurfaceElevated,
                    border = BorderStroke(1.dp, DuospectColors.Hairline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(R.string.no_spaces_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = DuospectColors.TextSecondary,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (space in spaces) {
                        val selectedMode = spaceModes[space.id] ?: SpaceDisplayMode.ON
                        SpacePresentationRow(
                            space = space,
                            selectedMode = selectedMode,
                            onSelectMode = { mode -> onSelectMode(space.id, mode) }
                        )
                    }
                }
            }

            HorizontalDivider(color = DuospectColors.Hairline)

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = DuospectColors.SurfaceElevated,
                border = BorderStroke(1.dp, DuospectColors.BorderMuted),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .clickable {
                        onDismiss()
                        onOpenSpaceManager()
                    }
                    .testTag("selector_manage_spaces_row")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.FolderOpen,
                        contentDescription = null,
                        tint = DuospectColors.TextPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = stringResource(R.string.manage_spaces),
                        style = MaterialTheme.typography.titleSmall,
                        color = DuospectColors.TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        tint = DuospectColors.TextMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}

@Composable
private fun SpacePresentationRow(
    space: Space,
    selectedMode: SpaceDisplayMode,
    onSelectMode: (SpaceDisplayMode) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = DuospectColors.SurfaceElevated,
        border = BorderStroke(1.dp, DuospectColors.Hairline),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("space_selector_row_${space.id}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = space.name,
                style = MaterialTheme.typography.titleSmall,
                color = DuospectColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = DuospectColors.Background,
                border = BorderStroke(1.dp, DuospectColors.BorderMuted),
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    for (mode in SpaceDisplayMode.entries) {
                        val isSelected = mode == selectedMode
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (isSelected) DuospectColors.PrimaryFill else DuospectColors.Background,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .selectable(
                                    selected = isSelected,
                                    role = Role.RadioButton,
                                    onClick = { onSelectMode(mode) }
                                )
                                .semantics {
                                    contentDescription = "${space.name}, ${mode.label}"
                                }
                                .testTag("space_mode_${space.id}_${mode.storageKey}")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                                    ),
                                    color = if (isSelected) DuospectColors.OnPrimaryFill else DuospectColors.TextSecondary,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
