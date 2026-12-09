package com.example.ui

import androidx.compose.ui.graphics.Color
import com.example.data.model.ActionItem
import com.example.data.model.EntryMode
import com.example.data.model.Profile
import com.example.data.model.Space
import com.example.data.model.SpaceEntry
import com.example.data.model.SpaceLoadFailure
import com.example.data.model.SpaceMember
import com.example.domain.ActiveProspectSummary
import com.example.domain.DailySummaryState
import com.example.domain.SearchMatchResult
import com.example.domain.SpaceBlock
import com.example.domain.SpaceColorPalette
import com.example.domain.SpaceDisplayMode
import com.example.domain.TimelineCoordinateMath
import com.example.domain.TimelineDisplayItem
import com.example.domain.TimelineRecord
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToLong

sealed interface AuthUiState {
    data object SignedOut : AuthUiState
    data object SigningIn : AuthUiState
    data class SignedIn(
        val profile: Profile? = null,
        val userId: String? = null
    ) : AuthUiState
}

sealed interface ActionsLoadState {
    data object Idle : ActionsLoadState
    data object Loading : ActionsLoadState
    data class Loaded(val actions: List<ActionItem>) : ActionsLoadState
    data class Error(val message: String) : ActionsLoadState
}

enum class EntryFormStep(
    val title: String,
    val shortLabel: String,
    val testTag: String
) {
    SPACE_ACTION("Space & Action", "Action", "entry_step_space_action"),
    TIME_MODE("Time & Mode", "Time", "entry_step_time_mode"),
    VALUE_LABEL("Value & Label", "Value", "entry_step_value_label"),
    NOTES_METADATA("Notes & Metadata", "Notes", "entry_step_notes_metadata")
}

data class EntryDraftBaseline(
    val selectedSpaceId: String?,
    val selectedActionId: String?,
    val mode: EntryMode,
    val labelText: String,
    val valueText: String,
    val startInstant: Instant,
    val endInstant: Instant,
    val entryMdText: String,
    val metadataText: String
)

data class EntryFormState(
    val editingEntry: SpaceEntry? = null,
    val selectedSpaceId: String? = null,
    val selectedActionId: String? = null,
    val actionQueryText: String = "",
    val actionSuggestionsExpanded: Boolean = false,
    val mode: EntryMode = EntryMode.RETROSPECT,
    val labelText: String = "",
    val valueText: String = "",
    val startInstant: Instant,
    val endInstant: Instant,
    val entryMdText: String = "",
    val metadataText: String = "",
    val metadataExpanded: Boolean = false,
    val actionsState: ActionsLoadState = ActionsLoadState.Idle,
    val fieldErrors: Map<String, String> = emptyMap(),
    val submitError: String? = null,
    val isSubmitting: Boolean = false,
    val currentStep: EntryFormStep = EntryFormStep.SPACE_ACTION,
    val modeManuallySelected: Boolean = false,
    val valueManuallyEdited: Boolean = false,
    val baseline: EntryDraftBaseline? = null
) {
    fun hasUnsavedEdits(): Boolean {
        val base = baseline ?: return (
            selectedActionId != null ||
                actionQueryText.isNotBlank() ||
                labelText.isNotBlank() ||
                valueManuallyEdited ||
                entryMdText.isNotBlank() ||
                metadataText.isNotBlank() ||
                modeManuallySelected
            )
        return selectedSpaceId != base.selectedSpaceId ||
            selectedActionId != base.selectedActionId ||
            (selectedActionId == null && actionQueryText.isNotBlank()) ||
            mode != base.mode ||
            labelText != base.labelText ||
            (valueManuallyEdited && valueText != base.valueText) ||
            (editingEntry != null && valueText != base.valueText) ||
            startInstant != base.startInstant ||
            endInstant != base.endInstant ||
            entryMdText != base.entryMdText ||
            metadataText != base.metadataText
    }
}

sealed interface EntrySheetState {
    data object Closed : EntrySheetState
    data class CandidatePicker(
        val candidates: List<TimelineRecord>
    ) : EntrySheetState

    data class SpaceBlockDetail(
        val block: SpaceBlock
    ) : EntrySheetState

    data class Detail(
        val spaceEntry: SpaceEntry,
        val isDeleting: Boolean = false,
        val deleteError: String? = null,
        val returnToSearchOnDismiss: Boolean = false
    ) : EntrySheetState

    data class Form(val form: EntryFormState) : EntrySheetState
}

data class TimelineJumpRequest(
    val requestId: Long,
    val targetTopMs: Long
)

data class TimelineViewportState(
    val topTimeMs: Long,
    val dpPerSecond: Double,
    val viewportHeightDp: Float = 680f,
    val hasInitializedViewport: Boolean = false,
    val viewportCommandVersion: Long = 0L,
    val pendingJump: TimelineJumpRequest? = null
) {
    fun visibleDurationMs(): Long {
        val sec = (viewportHeightDp.coerceAtLeast(120f).toDouble() / dpPerSecond.coerceAtLeast(1e-6))
        return (sec * 1000.0).roundToLong().coerceAtLeast(1000L)
    }

    fun visibleEndTimeMs(): Long = topTimeMs + visibleDurationMs()
}

data class EntrySearchUiState(
    val isOpen: Boolean = false,
    val query: String = "",
    val anchorDate: LocalDate = LocalDate.now(),
    val startDate: LocalDate = LocalDate.now().minusDays(3),
    val endDate: LocalDate = LocalDate.now().plusDays(3),
    val rangeError: String? = null,
    val isLoading: Boolean = false,
    val completedSpaces: Int = 0,
    val totalSpaces: Int = 0,
    val recordsInRange: List<TimelineRecord> = emptyList(),
    val results: List<SearchMatchResult> = emptyList(),
    val failedSpaces: List<SpaceLoadFailure> = emptyList(),
    val hasCompletedFetchForCurrentRange: Boolean = false,
    val savedScrollIndex: Int = 0,
    val savedScrollOffset: Int = 0,
    val sessionToken: Long = 0L
)

data class TimelineUiState(
    val zoneId: ZoneId = ZoneId.systemDefault(),
    val isLoading: Boolean = false,
    val spaces: List<Space> = emptyList(),
    val records: List<TimelineRecord> = emptyList(),
    val spaceModes: Map<String, SpaceDisplayMode> = emptyMap(),
    val displayItems: List<TimelineDisplayItem> = emptyList(),
    val allSpacesHidden: Boolean = false,
    val activeDate: LocalDate = LocalDate.now(),
    val dailySummary: DailySummaryState = DailySummaryState(date = LocalDate.now(), isLoading = true),
    val prevDaySummary: DailySummaryState? = null,
    val nextDaySummary: DailySummaryState? = null,
    val highlightedItemId: String? = null,
    val actionsBySpace: Map<String, List<ActionItem>> = emptyMap(),
    val actionColorsById: Map<String, Color> = emptyMap(),
    val spaceColorsById: Map<String, SpaceColorPalette> = emptyMap(),
    val partialFailures: List<SpaceLoadFailure> = emptyList(),
    val hasNoSpaces: Boolean = false,
    val errorMessage: String? = null,
    val noticeMessage: String? = null,
    val retainedChunkCount: Int = 0,
    val evictedChunkCount: Int = 0,
    val activeProspect: ActiveProspectSummary? = null
)

data class ActionFormState(
    val editingAction: ActionItem? = null,
    val selectedSpaceId: String? = null,
    val nameText: String = "",
    val unitText: String = "",
    val colorHexInput: String = "",
    val colorTouched: Boolean = false,
    val actionMdText: String = "",
    val additionalMetadataText: String = "",
    val advancedExpanded: Boolean = false,
    val fieldErrors: Map<String, String> = emptyMap(),
    val submitError: String? = null,
    val isSubmitting: Boolean = false,
    val returnToEntryDraft: EntryFormState? = null
)

sealed interface ActionManagerSubScreen {
    data object List : ActionManagerSubScreen
    data class Detail(
        val action: ActionItem,
        val isDeleting: Boolean = false,
        val deleteError: String? = null
    ) : ActionManagerSubScreen

    data class Form(val form: ActionFormState) : ActionManagerSubScreen
}

sealed interface ActionManagerState {
    data object Closed : ActionManagerState
    data class Open(
        val selectedSpaceId: String?,
        val searchQuery: String = "",
        val actionsState: ActionsLoadState = ActionsLoadState.Idle,
        val subScreen: ActionManagerSubScreen = ActionManagerSubScreen.List
    ) : ActionManagerState
}

sealed interface SpaceMembersLoadState {
    data object Idle : SpaceMembersLoadState
    data object Loading : SpaceMembersLoadState
    data class Loaded(val members: List<SpaceMember>) : SpaceMembersLoadState
    data class Error(val message: String) : SpaceMembersLoadState
}

sealed interface SpaceManagerSubScreen {
    data object List : SpaceManagerSubScreen
    data class Detail(
        val space: Space,
        val isLoadingDetail: Boolean = false,
        val detailError: String? = null,
        val membersState: SpaceMembersLoadState = SpaceMembersLoadState.Idle,
        val isLeaving: Boolean = false,
        val leaveError: String? = null
    ) : SpaceManagerSubScreen

    data class Edit(
        val space: Space,
        val nameText: String,
        val spaceMdText: String,
        val primaryColorHex: String = "",
        val prospectColorHex: String = "",
        val retrospectColorHex: String = "",
        val initialPrimaryHex: String? = null,
        val initialProspectHex: String? = null,
        val initialRetrospectHex: String? = null,
        val fieldErrors: Map<String, String> = emptyMap(),
        val submitError: String? = null,
        val isSubmitting: Boolean = false
    ) : SpaceManagerSubScreen
}

sealed interface SpaceDialogState {
    data object None : SpaceDialogState
    data class Create(
        val nameText: String = "",
        val error: String? = null,
        val isSubmitting: Boolean = false
    ) : SpaceDialogState

    data class Join(
        val inviteCodeText: String = "",
        val error: String? = null,
        val isSubmitting: Boolean = false
    ) : SpaceDialogState
}

sealed interface SpaceManagerState {
    data object Closed : SpaceManagerState
    data class Open(
        val isLoadingSpaces: Boolean = false,
        val loadError: String? = null,
        val subScreen: SpaceManagerSubScreen = SpaceManagerSubScreen.List,
        val dialog: SpaceDialogState = SpaceDialogState.None
    ) : SpaceManagerState
}
