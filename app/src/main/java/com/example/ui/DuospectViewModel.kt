package com.example.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.auth.AuthExpiredException
import com.example.data.auth.OAuthFlowException
import com.example.data.auth.OAuthManager
import com.example.data.model.ActionItem
import com.example.data.model.EntryItem
import com.example.data.model.EntryMode
import com.example.data.model.Profile
import com.example.data.model.Space
import com.example.data.model.SpaceEntry
import com.example.data.model.SpaceLoadFailure
import com.example.data.repo.DuospectRepository
import com.example.data.repo.WindowTimelineSnapshot
import com.example.data.repo.WriteOutcome
import com.example.domain.EntryValidator
import com.example.domain.TimelineCoordinateMath
import com.example.domain.TimelineEngine
import com.example.domain.TimelineRecord
import com.example.domain.ValidationResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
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

data class EntryFormState(
    val editingEntry: SpaceEntry? = null,
    val selectedSpaceId: String? = null,
    val selectedActionId: String? = null,
    val mode: EntryMode = EntryMode.RETROSPECT,
    val labelText: String = "",
    val valueText: String = "1",
    val startInstant: Instant,
    val endInstant: Instant,
    val entryMdText: String = "",
    val metadataText: String = "",
    val metadataExpanded: Boolean = false,
    val actionsState: ActionsLoadState = ActionsLoadState.Idle,
    val fieldErrors: Map<String, String> = emptyMap(),
    val submitError: String? = null,
    val isSubmitting: Boolean = false
)

sealed interface EntrySheetState {
    data object Closed : EntrySheetState
    data class CandidatePicker(
        val candidates: List<TimelineRecord>
    ) : EntrySheetState

    data class Detail(
        val spaceEntry: SpaceEntry,
        val isDeleting: Boolean = false,
        val deleteError: String? = null
    ) : EntrySheetState

    data class Form(val form: EntryFormState) : EntrySheetState
}

data class TimelineViewportState(
    val topTimeMs: Long,
    val dpPerSecond: Double,
    val viewportHeightDp: Float = 680f,
    val hasInitializedViewport: Boolean = false
) {
    fun visibleDurationMs(): Long {
        val sec = (viewportHeightDp.coerceAtLeast(120f).toDouble() / dpPerSecond.coerceAtLeast(1e-6))
        return (sec * 1000.0).roundToLong().coerceAtLeast(1000L)
    }

    fun visibleEndTimeMs(): Long = topTimeMs + visibleDurationMs()
}

data class TimelineUiState(
    val zoneId: ZoneId = ZoneId.systemDefault(),
    val isLoading: Boolean = false,
    val spaces: List<Space> = emptyList(),
    val records: List<TimelineRecord> = emptyList(),
    val partialFailures: List<SpaceLoadFailure> = emptyList(),
    val hasNoSpaces: Boolean = false,
    val errorMessage: String? = null,
    val noticeMessage: String? = null,
    val retainedChunkCount: Int = 0,
    val evictedChunkCount: Int = 0
)

class DuospectViewModel(
    private val oauthManager: OAuthManager,
    private val repository: DuospectRepository,
    private val clockNowMillis: () -> Long = { System.currentTimeMillis() },
    private val zoneProvider: () -> ZoneId = { ZoneId.systemDefault() }
) : ViewModel() {

    private val _authState = MutableStateFlow<AuthUiState>(
        if (oauthManager.hasActiveSession()) {
            AuthUiState.SignedIn(userId = oauthManager.currentSession()?.userId)
        } else {
            AuthUiState.SignedOut
        }
    )
    val authState: StateFlow<AuthUiState> = _authState.asStateFlow()

    private val _authError = MutableStateFlow<String?>(null)
    val authError: StateFlow<String?> = _authError.asStateFlow()

    private val initialDpPerSecond = TimelineCoordinateMath.defaultDpPerSecond(680f)
    private val initialNow = clockNowMillis()
    private val _viewportState = MutableStateFlow(
        TimelineViewportState(
            topTimeMs = initialNow - (2.4 * 3600.0 * 1000.0).roundToLong(),
            dpPerSecond = initialDpPerSecond,
            viewportHeightDp = 680f,
            hasInitializedViewport = false
        )
    )
    val viewportState: StateFlow<TimelineViewportState> = _viewportState.asStateFlow()

    private val _timelineState = MutableStateFlow(
        TimelineUiState(zoneId = zoneProvider())
    )
    val timelineState: StateFlow<TimelineUiState> = _timelineState.asStateFlow()

    private val _sheetState = MutableStateFlow<EntrySheetState>(EntrySheetState.Closed)
    val sheetState: StateFlow<EntrySheetState> = _sheetState.asStateFlow()

    private val actionsCache = mutableMapOf<String, List<ActionItem>>()
    private var windowLoadJob: Job? = null
    private var prefetchJob: Job? = null
    private var debounceLoadJob: Job? = null
    private var actionsLoadJob: Job? = null
    private var windowGeneration: Long = 0L
    private var lastLoadedStartChunk: Long? = null
    private var lastLoadedEndChunk: Long? = null
    private var lastTravelDirection: Int = 0

    init {
        if (oauthManager.hasActiveSession()) {
            loadProfileAndInitialWindow()
        }
    }

    fun startSignIn(onLaunchBrowser: (Uri) -> Unit) {
        if (_authState.value is AuthUiState.SigningIn) return
        _authError.value = null
        _authState.value = AuthUiState.SigningIn
        viewModelScope.launch {
            try {
                val uri = oauthManager.prepareAuthorizationUri()
                onLaunchBrowser(uri)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _authState.value = AuthUiState.SignedOut
                _authError.value = e.message ?: "Unable to start Duospect sign-in."
            }
        }
    }

    fun onOAuthCallback(uri: Uri) {
        _authError.value = null
        _authState.value = AuthUiState.SigningIn
        viewModelScope.launch {
            try {
                val session = oauthManager.handleAuthorizationCallback(uri)
                clearTimelineMemory()
                _authState.value = AuthUiState.SignedIn(userId = session.userId)
                loadProfileAndInitialWindow()
            } catch (e: CancellationException) {
                throw e
            } catch (e: OAuthFlowException) {
                _authState.value = AuthUiState.SignedOut
                _authError.value = e.message
            } catch (e: Exception) {
                _authState.value = AuthUiState.SignedOut
                _authError.value = e.message ?: "Sign-in failed."
            }
        }
    }

    fun onResumeWithoutOAuthCallback() {
        if (_authState.value is AuthUiState.SigningIn && oauthManager.hasPendingAuthorization()) {
            oauthManager.cancelPendingAuthorization()
            _authState.value = AuthUiState.SignedOut
            _authError.value = "Sign-in was cancelled before returning to Duospect."
        }
    }

    fun dismissAuthError() {
        _authError.value = null
    }

    fun signOut() {
        windowLoadJob?.cancel()
        prefetchJob?.cancel()
        debounceLoadJob?.cancel()
        actionsLoadJob?.cancel()
        oauthManager.signOut()
        viewModelScope.launch { clearTimelineMemory() }
        _authError.value = null
        _authState.value = AuthUiState.SignedOut
    }

    fun onViewportMeasured(viewportHeightDp: Float) {
        if (viewportHeightDp <= 0f) return
        val current = _viewportState.value
        val minDp = TimelineCoordinateMath.minDpPerSecond(viewportHeightDp)
        val maxDp = TimelineCoordinateMath.maxDpPerSecond(viewportHeightDp)

        if (!current.hasInitializedViewport) {
            val defaultScale = TimelineCoordinateMath.defaultDpPerSecond(viewportHeightDp)
            val nowMs = clockNowMillis()
            val spanMs = (viewportHeightDp / defaultScale * 1000.0).roundToLong()
            _viewportState.value = current.copy(
                topTimeMs = nowMs - (spanMs * 0.30).roundToLong(),
                dpPerSecond = defaultScale,
                viewportHeightDp = viewportHeightDp,
                hasInitializedViewport = true
            )
            if (_authState.value is AuthUiState.SignedIn) {
                scheduleWindowLoad(debounceMs = 0L, direction = 0)
            }
        } else if (kotlin.math.abs(current.viewportHeightDp - viewportHeightDp) > 1f) {
            // Across rotation or split-screen resize, preserve topTimeMs and clamp scale cleanly
            val clampedScale = current.dpPerSecond.coerceIn(minDp, maxDp)
            _viewportState.value = current.copy(
                dpPerSecond = clampedScale,
                viewportHeightDp = viewportHeightDp
            )
            if (_authState.value is AuthUiState.SignedIn) {
                scheduleWindowLoad(debounceMs = 0L, direction = 0)
            }
        }
    }

    /**
     * Called when the viewport settles or when scrolling crosses loaded chunk bounds.
     * Never runs inside the active gesture loop when chunks are already cached.
     */
    fun onViewportGestureUpdate(
        topTimeMs: Long,
        dpPerSecond: Double,
        isGestureActive: Boolean
    ) {
        val prev = _viewportState.value
        val minDp = TimelineCoordinateMath.minDpPerSecond(prev.viewportHeightDp)
        val maxDp = TimelineCoordinateMath.maxDpPerSecond(prev.viewportHeightDp)
        val clampedDp = dpPerSecond.coerceIn(minDp, maxDp)
        val direction = when {
            topTimeMs < prev.topTimeMs -> -1
            topTimeMs > prev.topTimeMs -> 1
            else -> lastTravelDirection
        }
        lastTravelDirection = direction

        _viewportState.value = prev.copy(
            topTimeMs = topTimeMs,
            dpPerSecond = clampedDp,
            hasInitializedViewport = true
        )

        val newStart = topTimeMs
        val newEnd = _viewportState.value.visibleEndTimeMs()
        val needChunkStart = DuospectRepository.chunkIndexFor(newStart - DuospectRepository.DEFAULT_BUFFER_MS)
        val needChunkEnd = DuospectRepository.chunkIndexFor(newEnd + DuospectRepository.DEFAULT_BUFFER_MS)

        val crossesLoadedBounds = lastLoadedStartChunk == null ||
            lastLoadedEndChunk == null ||
            needChunkStart < lastLoadedStartChunk!! ||
            needChunkEnd > lastLoadedEndChunk!!

        if (crossesLoadedBounds) {
            scheduleWindowLoad(
                debounceMs = if (isGestureActive) 120L else 20L,
                direction = direction
            )
        }
    }

    fun jumpToNow() {
        val current = _viewportState.value
        val nowMs = clockNowMillis()
        val spanMs = current.visibleDurationMs()
        val targetTop = nowMs - (spanMs * 0.30).roundToLong()
        val dir = if (targetTop < current.topTimeMs) -1 else 1
        _viewportState.value = current.copy(
            topTimeMs = targetTop,
            hasInitializedViewport = true
        )
        scheduleWindowLoadIfNeeded(debounceMs = 0L, direction = dir)
    }

    fun zoomByFactor(factor: Double, anchorRatioY: Float = 0.5f) {
        val current = _viewportState.value
        val heightDp = current.viewportHeightDp.coerceAtLeast(120f)
        val minDp = TimelineCoordinateMath.minDpPerSecond(heightDp)
        val maxDp = TimelineCoordinateMath.maxDpPerSecond(heightDp)
        val newDp = (current.dpPerSecond * factor).coerceIn(minDp, maxDp)
        val anchorDp = heightDp * anchorRatioY.coerceIn(0f, 1f)
        val newTop = TimelineCoordinateMath.zoomAndPanTopTimeMs(
            oldTopTimeMs = current.topTimeMs,
            oldPxPerMs = current.dpPerSecond / 1000.0,
            newPxPerMs = newDp / 1000.0,
            prevAnchorY = anchorDp,
            currAnchorY = anchorDp
        )
        _viewportState.value = current.copy(
            topTimeMs = newTop,
            dpPerSecond = newDp,
            hasInitializedViewport = true
        )
        scheduleWindowLoadIfNeeded(debounceMs = 40L, direction = 0)
    }

    fun scrollByViewportFraction(fraction: Double) {
        val current = _viewportState.value
        val deltaMs = (current.visibleDurationMs().toDouble() * fraction).roundToLong()
        val newTop = current.topTimeMs + deltaMs
        val dir = if (deltaMs < 0L) -1 else 1
        _viewportState.value = current.copy(
            topTimeMs = newTop,
            hasInitializedViewport = true
        )
        scheduleWindowLoadIfNeeded(debounceMs = 40L, direction = dir)
    }

    private fun scheduleWindowLoadIfNeeded(debounceMs: Long, direction: Int) {
        val vp = _viewportState.value
        val needStart = DuospectRepository.chunkIndexFor(vp.topTimeMs - DuospectRepository.DEFAULT_BUFFER_MS)
        val needEnd = DuospectRepository.chunkIndexFor(vp.visibleEndTimeMs() + DuospectRepository.DEFAULT_BUFFER_MS)
        val crosses = lastLoadedStartChunk == null ||
            lastLoadedEndChunk == null ||
            needStart < lastLoadedStartChunk!! ||
            needEnd > lastLoadedEndChunk!!
        if (crosses) {
            scheduleWindowLoad(debounceMs = debounceMs, direction = direction)
        }
    }

    fun refreshTimeline(refreshSpaces: Boolean = true) {
        loadVisibleWindowNow(
            refreshSpaces = refreshSpaces,
            forceReloadVisible = true,
            direction = 0
        )
    }

    fun dismissNotice() {
        _timelineState.update { it.copy(noticeMessage = null) }
    }

    private fun loadProfileAndInitialWindow() {
        viewModelScope.launch {
            try {
                val profile = repository.getProfile()
                val current = _authState.value
                if (current is AuthUiState.SignedIn) {
                    if (current.userId != null && current.userId != profile.id) {
                        clearTimelineMemory()
                    }
                    _authState.value = AuthUiState.SignedIn(profile = profile, userId = profile.id)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthExpiredException) {
                handleSessionExpired(e.message)
                return@launch
            } catch (_: Exception) {
                // Window loader will surface connection failures if offline
            }
            loadVisibleWindowNow(refreshSpaces = true, forceReloadVisible = false, direction = 0)
        }
    }

    private fun scheduleWindowLoad(debounceMs: Long, direction: Int) {
        debounceLoadJob?.cancel()
        debounceLoadJob = viewModelScope.launch {
            if (debounceMs > 0L) {
                delay(debounceMs)
            }
            loadVisibleWindowNow(refreshSpaces = false, forceReloadVisible = false, direction = direction)
        }
    }

    private fun loadVisibleWindowNow(
        refreshSpaces: Boolean,
        forceReloadVisible: Boolean,
        direction: Int
    ) {
        windowLoadJob?.cancel()
        prefetchJob?.cancel()
        val generation = ++windowGeneration
        val vp = _viewportState.value
        val visStart = vp.topTimeMs
        val visEnd = vp.visibleEndTimeMs()
        val zoneId = zoneProvider()

        _timelineState.update {
            it.copy(
                zoneId = zoneId,
                isLoading = true,
                errorMessage = null
            )
        }

        windowLoadJob = viewModelScope.launch {
            try {
                val snapshot = repository.loadWindow(
                    visibleStartMs = visStart,
                    visibleEndMs = visEnd,
                    bufferMs = DuospectRepository.DEFAULT_BUFFER_MS,
                    refreshSpaces = refreshSpaces,
                    forceReloadVisible = forceReloadVisible
                )
                if (generation != windowGeneration) return@launch

                applySnapshot(snapshot)
                lastLoadedStartChunk = DuospectRepository.chunkIndexFor(visStart - DuospectRepository.DEFAULT_BUFFER_MS)
                lastLoadedEndChunk = DuospectRepository.chunkIndexFor(visEnd + DuospectRepository.DEFAULT_BUFFER_MS)

                if (snapshot is WindowTimelineSnapshot.Ready) {
                    launchPrefetch(generation, direction)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthExpiredException) {
                if (generation == windowGeneration) {
                    handleSessionExpired(e.message)
                }
            }
        }
    }

    private fun launchPrefetch(generation: Long, direction: Int) {
        prefetchJob = viewModelScope.launch {
            try {
                val vp = _viewportState.value
                val visStart = vp.topTimeMs
                val visEnd = vp.visibleEndTimeMs()
                val snapshot = repository.prefetchAdjacent(
                    visibleStartMs = visStart,
                    visibleEndMs = visEnd,
                    bufferMs = DuospectRepository.DEFAULT_BUFFER_MS,
                    direction = direction
                ) ?: return@launch

                if (generation != windowGeneration) return@launch
                applySnapshot(snapshot)
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthExpiredException) {
                if (generation == windowGeneration) {
                    handleSessionExpired(e.message)
                }
            } catch (_: Exception) {
                // Non-fatal background prefetch failure
            }
        }
    }

    private fun applySnapshot(snapshot: WindowTimelineSnapshot) {
        when (snapshot) {
            is WindowTimelineSnapshot.Ready -> {
                _timelineState.update {
                    it.copy(
                        isLoading = false,
                        spaces = snapshot.spaces,
                        records = snapshot.records,
                        partialFailures = snapshot.visibleFailures,
                        hasNoSpaces = false,
                        errorMessage = snapshot.visibleAllFailedError,
                        retainedChunkCount = snapshot.retainedChunkCount,
                        evictedChunkCount = snapshot.evictedChunkCount
                    )
                }
            }

            is WindowTimelineSnapshot.NoSpaces -> {
                _timelineState.update {
                    it.copy(
                        isLoading = false,
                        spaces = emptyList(),
                        records = emptyList(),
                        partialFailures = emptyList(),
                        hasNoSpaces = true,
                        errorMessage = null
                    )
                }
            }

            is WindowTimelineSnapshot.SpacesFailure -> {
                _timelineState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = snapshot.message
                    )
                }
            }
        }
    }

    fun openNewEntrySheet() {
        val spaces = _timelineState.value.spaces
        val preselectedSpaceId = if (spaces.size == 1) spaces.first().id else null
        val vp = _viewportState.value
        val nowMs = clockNowMillis()
        val visStart = vp.topTimeMs
        val visEnd = vp.visibleEndTimeMs()
        val anchorMs = if (nowMs in visStart..visEnd) nowMs else visStart + (visEnd - visStart) / 2L
        val roundedSec = (anchorMs / 60_000L) * 60L
        val defaultStart = Instant.ofEpochSecond(roundedSec)
        val defaultEnd = defaultStart.plusSeconds(30 * 60L)

        val initialForm = EntryFormState(
            editingEntry = null,
            selectedSpaceId = preselectedSpaceId,
            selectedActionId = null,
            mode = EntryMode.RETROSPECT,
            labelText = "",
            valueText = "1",
            startInstant = defaultStart,
            endInstant = defaultEnd,
            entryMdText = "",
            metadataText = "",
            actionsState = ActionsLoadState.Idle
        )
        _sheetState.value = EntrySheetState.Form(initialForm)

        if (preselectedSpaceId != null) {
            loadActionsForForm(preselectedSpaceId)
        }
    }

    fun openCandidatePicker(candidates: List<TimelineRecord>) {
        _sheetState.value = EntrySheetState.CandidatePicker(
            candidates = candidates
        )
    }

    fun openEntryDetail(spaceEntry: SpaceEntry) {
        _sheetState.value = EntrySheetState.Detail(spaceEntry = spaceEntry)
    }

    fun openEditFromDetail(spaceEntry: SpaceEntry) {
        val entry = spaceEntry.entry
        val start = TimelineEngine.parseInstantOrNull(entry.start_time) ?: Instant.now()
        val end = TimelineEngine.parseInstantOrNull(entry.end_time) ?: start
        val metaText = if (entry.metadata.isEmpty()) "" else entry.metadata.toString()

        val form = EntryFormState(
            editingEntry = spaceEntry,
            selectedSpaceId = entry.space_id,
            selectedActionId = entry.action_id,
            mode = entry.mode,
            labelText = entry.label.orEmpty(),
            valueText = formatNumericValue(entry.value),
            startInstant = start,
            endInstant = end,
            entryMdText = entry.entry_md.orEmpty(),
            metadataText = metaText,
            metadataExpanded = entry.metadata.isNotEmpty(),
            actionsState = ActionsLoadState.Loaded(
                listOf(
                    ActionItem(
                        id = entry.action_id,
                        space_id = entry.space_id,
                        name = entry.action_name ?: "Action",
                        unit = entry.action_unit
                    )
                )
            )
        )
        _sheetState.value = EntrySheetState.Form(form)
    }

    fun closeSheet() {
        val current = _sheetState.value
        if (current is EntrySheetState.Form && current.form.isSubmitting) return
        if (current is EntrySheetState.Detail && current.isDeleting) return
        actionsLoadJob?.cancel()
        _sheetState.value = EntrySheetState.Closed
    }

    fun onFormSpaceSelected(spaceId: String) {
        val current = (_sheetState.value as? EntrySheetState.Form)?.form ?: return
        if (current.editingEntry != null || current.isSubmitting) return
        if (current.selectedSpaceId == spaceId) return

        val updatedErrors = current.fieldErrors.toMutableMap().apply {
            remove("space")
            remove("action")
        }
        _sheetState.value = EntrySheetState.Form(
            current.copy(
                selectedSpaceId = spaceId,
                selectedActionId = null,
                fieldErrors = updatedErrors,
                submitError = null,
                actionsState = ActionsLoadState.Loading
            )
        )
        loadActionsForForm(spaceId)
    }

    fun retryLoadActions() {
        val current = (_sheetState.value as? EntrySheetState.Form)?.form ?: return
        val spaceId = current.selectedSpaceId ?: return
        actionsCache.remove(spaceId)
        loadActionsForForm(spaceId)
    }

    private fun loadActionsForForm(spaceId: String) {
        actionsLoadJob?.cancel()
        val cached = actionsCache[spaceId]
        if (cached != null) {
            updateFormIfSpaceMatches(spaceId) { form ->
                val defaultActionId = if (cached.size == 1) cached.first().id else form.selectedActionId
                form.copy(
                    selectedActionId = defaultActionId,
                    actionsState = ActionsLoadState.Loaded(cached)
                )
            }
            return
        }

        updateFormIfSpaceMatches(spaceId) { form ->
            form.copy(actionsState = ActionsLoadState.Loading)
        }

        actionsLoadJob = viewModelScope.launch {
            try {
                val result = repository.loadActions(spaceId)
                result.fold(
                    onSuccess = { actions ->
                        actionsCache[spaceId] = actions
                        updateFormIfSpaceMatches(spaceId) { form ->
                            val preselect = if (actions.size == 1 && form.selectedActionId == null) {
                                actions.first().id
                            } else {
                                form.selectedActionId
                            }
                            form.copy(
                                selectedActionId = preselect,
                                actionsState = ActionsLoadState.Loaded(actions)
                            )
                        }
                    },
                    onFailure = { err ->
                        updateFormIfSpaceMatches(spaceId) { form ->
                            form.copy(
                                actionsState = ActionsLoadState.Error(
                                    err.message ?: "Failed to load actions for this space."
                                )
                            )
                        }
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthExpiredException) {
                handleSessionExpired(e.message)
            }
        }
    }

    private inline fun updateFormIfSpaceMatches(
        spaceId: String,
        transform: (EntryFormState) -> EntryFormState
    ) {
        val current = (_sheetState.value as? EntrySheetState.Form)?.form ?: return
        if (current.selectedSpaceId == spaceId) {
            _sheetState.value = EntrySheetState.Form(transform(current))
        }
    }

    fun updateForm(transform: (EntryFormState) -> EntryFormState) {
        val current = (_sheetState.value as? EntrySheetState.Form)?.form ?: return
        if (current.isSubmitting) return
        _sheetState.value = EntrySheetState.Form(transform(current))
    }

    fun submitForm() {
        val current = (_sheetState.value as? EntrySheetState.Form)?.form ?: return
        if (current.isSubmitting) return

        val validation = EntryValidator.validateCreateOrEdit(
            spaceId = current.selectedSpaceId,
            actionId = current.selectedActionId,
            mode = current.mode,
            labelText = current.labelText,
            valueText = current.valueText,
            startTime = current.startInstant,
            endTime = current.endInstant,
            entryMdText = current.entryMdText,
            metadataText = current.metadataText
        )

        when (validation) {
            is ValidationResult.Invalid -> {
                val expandMeta = current.metadataExpanded || validation.errors.containsKey("metadata")
                _sheetState.value = EntrySheetState.Form(
                    current.copy(
                        fieldErrors = validation.errors,
                        metadataExpanded = expandMeta,
                        submitError = null
                    )
                )
                return
            }

            is ValidationResult.Valid -> {
                val input = validation.value
                _sheetState.value = EntrySheetState.Form(
                    current.copy(
                        fieldErrors = emptyMap(),
                        submitError = null,
                        isSubmitting = true
                    )
                )
                viewModelScope.launch {
                    try {
                        val existing = current.editingEntry?.entry
                        val outcome: WriteOutcome<EntryItem> = if (existing == null) {
                            repository.createEntry(input)
                        } else {
                            repository.updateEntry(existing, input)
                        }

                        when (outcome) {
                            is WriteOutcome.Success -> {
                                val minInv = minOf(
                                    input.startTime.toEpochMilli(),
                                    existing?.let { TimelineEngine.parseInstantOrNull(it.start_time)?.toEpochMilli() }
                                        ?: input.startTime.toEpochMilli()
                                )
                                val maxInv = maxOf(
                                    input.endTime.toEpochMilli(),
                                    existing?.let { TimelineEngine.parseInstantOrNull(it.end_time)?.toEpochMilli() }
                                        ?: input.endTime.toEpochMilli()
                                )
                                repository.invalidateChunksInRange(minInv, maxInv)
                                _sheetState.value = EntrySheetState.Closed
                                refreshTimeline(refreshSpaces = false)
                            }

                            is WriteOutcome.UncertainTimeout -> {
                                refreshTimeline(refreshSpaces = false)
                                val latest = (_sheetState.value as? EntrySheetState.Form)?.form ?: current
                                _sheetState.value = EntrySheetState.Form(
                                    latest.copy(
                                        isSubmitting = false,
                                        submitError = "Connection timed out — refreshed timeline so you can verify whether this entry was saved before retrying."
                                    )
                                )
                            }

                            is WriteOutcome.Error -> {
                                val latest = (_sheetState.value as? EntrySheetState.Form)?.form ?: current
                                _sheetState.value = EntrySheetState.Form(
                                    latest.copy(
                                        isSubmitting = false,
                                        submitError = outcome.message
                                    )
                                )
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: AuthExpiredException) {
                        handleSessionExpired(e.message)
                    }
                }
            }
        }
    }

    fun deleteEntry(entryId: String) {
        val current = _sheetState.value as? EntrySheetState.Detail ?: return
        if (current.isDeleting) return

        _sheetState.value = current.copy(isDeleting = true, deleteError = null)
        viewModelScope.launch {
            try {
                when (val outcome = repository.deleteEntry(entryId)) {
                    is WriteOutcome.Success -> {
                        val entry = current.spaceEntry.entry
                        val startMs = TimelineEngine.parseInstantOrNull(entry.start_time)?.toEpochMilli()
                            ?: _viewportState.value.topTimeMs
                        val endMs = TimelineEngine.parseInstantOrNull(entry.end_time)?.toEpochMilli()
                            ?: startMs
                        repository.invalidateChunksInRange(startMs, endMs)
                        _sheetState.value = EntrySheetState.Closed
                        refreshTimeline(refreshSpaces = false)
                    }

                    is WriteOutcome.UncertainTimeout -> {
                        refreshTimeline(refreshSpaces = false)
                        _sheetState.value = current.copy(
                            isDeleting = false,
                            deleteError = "Connection timed out — refreshed timeline to check if the entry was deleted."
                        )
                    }

                    is WriteOutcome.Error -> {
                        _sheetState.value = current.copy(
                            isDeleting = false,
                            deleteError = outcome.message
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthExpiredException) {
                handleSessionExpired(e.message)
            }
        }
    }

    private fun handleSessionExpired(message: String?) {
        windowLoadJob?.cancel()
        prefetchJob?.cancel()
        debounceLoadJob?.cancel()
        actionsLoadJob?.cancel()
        oauthManager.signOut()
        viewModelScope.launch { clearTimelineMemory() }
        _authState.value = AuthUiState.SignedOut
        _authError.value = message ?: "Your session expired. Please sign in again."
    }

    private suspend fun clearTimelineMemory() {
        actionsCache.clear()
        repository.clearTimelineCache()
        lastLoadedStartChunk = null
        lastLoadedEndChunk = null
        _sheetState.value = EntrySheetState.Closed
        _timelineState.value = TimelineUiState(zoneId = zoneProvider())
    }

    companion object {
        fun formatNumericValue(value: Double): String {
            return if (value % 1.0 == 0.0 && value in -1e12..1e12) {
                value.toLong().toString()
            } else {
                value.toString()
            }
        }
    }
}
