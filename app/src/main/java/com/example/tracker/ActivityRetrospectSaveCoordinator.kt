package com.example.tracker

import com.example.data.auth.AuthExpiredException
import com.example.data.model.ActionItem
import com.example.data.model.Space
import com.example.data.prefs.InMemoryTrackerDestinationPrefsStore
import com.example.data.prefs.TrackerDestinationPrefsStore
import com.example.data.repo.DuospectRepository
import com.example.data.repo.WriteOutcome
import com.example.domain.ValidationResult
import com.example.domain.tracker.ActivityRetrospectConverter
import com.example.domain.tracker.PendingRunReview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale

enum class DestinationLoadPhase {
    IDLE,
    LOADING,
    READY,
    ERROR
}

enum class SaveExecutionPhase {
    IDLE,
    SAVING,
    SAVED,
    ERROR
}

data class SavedRunConfirmation(
    val runId: String,
    val savedCount: Int,
    val spaceName: String,
    val actionName: String
)

data class TimelineSavedEvent(
    val minStartMs: Long,
    val maxEndMs: Long,
    val savedCount: Int
)

data class RetrospectSaveUiState(
    val activeRunId: String? = null,
    val showingEmptySessionNotice: Boolean = false,
    val isSignedIn: Boolean = false,
    val accountKey: String? = null,
    val destinationPhase: DestinationLoadPhase = DestinationLoadPhase.IDLE,
    val destinationError: String? = null,
    val spaces: List<Space> = emptyList(),
    val actionsBySpaceId: Map<String, List<ActionItem>> = emptyMap(),
    val loadingActionSpaceIds: Set<String> = emptySet(),
    val actionErrorBySpaceId: Map<String, String> = emptyMap(),
    val selectedSpaceId: String? = null,
    val selectedActionId: String? = null,
    val savedChoiceNotice: String? = null,
    val savePhase: SaveExecutionPhase = SaveExecutionPhase.IDLE,
    val saveError: String? = null,
    val saveProgressCurrent: Int = 0,
    val saveProgressTotal: Int = 0,
    val lastSavedConfirmation: SavedRunConfirmation? = null
) {
    val timeBasedActionsForSelectedSpace: List<ActionItem>
        get() {
            val sid = selectedSpaceId ?: return emptyList()
            return actionsBySpaceId[sid].orEmpty().filter { ActivityRetrospectConverter.isTimeBasedAction(it) }
        }

    val selectedSpace: Space?
        get() = selectedSpaceId?.let { sid -> spaces.firstOrNull { it.id == sid } }

    val selectedAction: ActionItem?
        get() = selectedActionId?.let { aid ->
            timeBasedActionsForSelectedSpace.firstOrNull { it.id == aid }
        }
}

class ActivityRetrospectSaveCoordinator(
    private val repository: DuospectRepository,
    private val trackerController: ActivityTrackerController,
    private val destinationPrefsStore: TrackerDestinationPrefsStore = InMemoryTrackerDestinationPrefsStore(),
    private val isSignedInProvider: () -> Boolean,
    private val accountKeyProvider: () -> String?,
    private val onAuthExpired: (String?) -> Unit = {},
    dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val saveMutex = Mutex()
    private var destinationLoadJob: Job? = null
    private var activeSaveJob: Job? = null
    private val actionLoadJobs = HashMap<String, Job>()

    private var appliedPrefillForAccountKey: String? = null
    private var userModifiedSpaceInSession: Boolean = false
    private var userModifiedActionInSession: Boolean = false
    private var lastSeenNewestPendingRunId: String? = trackerController.snapshot.value.pendingReviews.lastOrNull()?.runId
    private var lastSeenFinishedReviewUtc: String? = trackerController.snapshot.value.lastCompletedRunReview?.finishedAtUtc
    private var lastAuthAccountKey: String? = if (isSignedInProvider()) accountKeyProvider() else null

    private val _state = MutableStateFlow(
        RetrospectSaveUiState(
            activeRunId = trackerController.snapshot.value.pendingReviews.lastOrNull()?.runId,
            showingEmptySessionNotice = trackerController.snapshot.value.latestReviewIsEmptySession,
            isSignedIn = isSignedInProvider(),
            accountKey = if (isSignedInProvider()) accountKeyProvider() else null
        )
    )
    val state: StateFlow<RetrospectSaveUiState> = _state.asStateFlow()

    private val _savedTimelineEvents = MutableSharedFlow<TimelineSavedEvent>(extraBufferCapacity = 8)
    val savedTimelineEvents: SharedFlow<TimelineSavedEvent> = _savedTimelineEvents.asSharedFlow()

    init {
        scope.launch {
            trackerController.snapshot.collect { snap ->
                onTrackerSnapshotUpdated(snap)
            }
        }
    }

    private fun onTrackerSnapshotUpdated(snap: com.example.domain.tracker.TrackerLiveSnapshot) {
        val newestRunId = snap.pendingReviews.lastOrNull()?.runId
        val newestRunChanged = newestRunId != lastSeenNewestPendingRunId
        lastSeenNewestPendingRunId = newestRunId

        val finishedUtc = snap.lastCompletedRunReview?.finishedAtUtc
        val finishedReviewChanged = finishedUtc != null && finishedUtc != lastSeenFinishedReviewUtc
        if (finishedUtc != null) {
            lastSeenFinishedReviewUtc = finishedUtc
        }

        _state.update { st ->
            var nextActiveId = st.activeRunId
            var nextShowingEmpty = st.showingEmptySessionNotice
            var nextSavePhase = st.savePhase
            var nextSaveError = st.saveError
            var nextSavedConfirm = st.lastSavedConfirmation

            if (snap.isTracking) {
                nextSavedConfirm = null
                nextShowingEmpty = false
                if (st.savePhase == SaveExecutionPhase.SAVED) {
                    nextSavePhase = SaveExecutionPhase.IDLE
                }
            }

            if (newestRunChanged && newestRunId != null) {
                nextActiveId = newestRunId
                nextShowingEmpty = false
                nextSavedConfirm = null
                if (st.savePhase != SaveExecutionPhase.SAVING) {
                    nextSavePhase = SaveExecutionPhase.IDLE
                    nextSaveError = null
                }
            } else if (finishedReviewChanged && snap.latestReviewIsEmptySession && !snap.isTracking) {
                nextShowingEmpty = true
                nextSavedConfirm = null
                if (st.savePhase != SaveExecutionPhase.SAVING) {
                    nextSavePhase = SaveExecutionPhase.IDLE
                    nextSaveError = null
                }
            } else if (nextActiveId != null && snap.pendingReviews.none { it.runId == nextActiveId }) {
                nextActiveId = newestRunId
            } else if (nextActiveId == null && newestRunId != null && !nextShowingEmpty) {
                nextActiveId = newestRunId
            }

            st.copy(
                activeRunId = nextActiveId,
                showingEmptySessionNotice = nextShowingEmpty,
                savePhase = nextSavePhase,
                saveError = nextSaveError,
                lastSavedConfirmation = nextSavedConfirm
            )
        }
    }

    fun syncAuthState(isSignedIn: Boolean, accountKey: String?) {
        val effectiveAccount = if (isSignedIn) accountKey?.takeIf { it.isNotBlank() } ?: "default" else null
        val changed = (lastAuthAccountKey != effectiveAccount) || (_state.value.isSignedIn != isSignedIn)
        lastAuthAccountKey = effectiveAccount

        if (!isSignedIn) {
            destinationLoadJob?.cancel()
            actionLoadJobs.values.forEach { it.cancel() }
            actionLoadJobs.clear()
            appliedPrefillForAccountKey = null
            userModifiedSpaceInSession = false
            userModifiedActionInSession = false
            _state.update { st ->
                st.copy(
                    isSignedIn = false,
                    accountKey = null,
                    destinationPhase = DestinationLoadPhase.IDLE,
                    destinationError = null,
                    spaces = emptyList(),
                    actionsBySpaceId = emptyMap(),
                    loadingActionSpaceIds = emptySet(),
                    actionErrorBySpaceId = emptyMap(),
                    selectedSpaceId = null,
                    selectedActionId = null,
                    savedChoiceNotice = null,
                    savePhase = if (st.savePhase == SaveExecutionPhase.SAVED) SaveExecutionPhase.IDLE else st.savePhase,
                    lastSavedConfirmation = null
                )
            }
            return
        }

        if (changed) {
            appliedPrefillForAccountKey = null
            userModifiedSpaceInSession = false
            userModifiedActionInSession = false
            _state.update { st ->
                st.copy(
                    isSignedIn = true,
                    accountKey = effectiveAccount,
                    destinationPhase = DestinationLoadPhase.IDLE,
                    destinationError = null,
                    spaces = emptyList(),
                    actionsBySpaceId = emptyMap(),
                    loadingActionSpaceIds = emptySet(),
                    actionErrorBySpaceId = emptyMap(),
                    selectedSpaceId = null,
                    selectedActionId = null,
                    savedChoiceNotice = null,
                    saveError = if (st.savePhase == SaveExecutionPhase.ERROR) null else st.saveError,
                    savePhase = if (st.savePhase == SaveExecutionPhase.ERROR || st.savePhase == SaveExecutionPhase.SAVED) {
                        SaveExecutionPhase.IDLE
                    } else {
                        st.savePhase
                    },
                    lastSavedConfirmation = null
                )
            }
        } else {
            _state.update { it.copy(isSignedIn = true, accountKey = effectiveAccount) }
        }
    }

    fun ensureDestinationsLoaded(forceRefresh: Boolean = false) {
        val signedIn = isSignedInProvider()
        val acct = if (signedIn) accountKeyProvider()?.takeIf { it.isNotBlank() } ?: "default" else null
        syncAuthState(signedIn, acct)
        if (!signedIn) return

        val cur = _state.value
        if (!forceRefresh && cur.destinationPhase == DestinationLoadPhase.LOADING) return
        if (!forceRefresh && cur.destinationPhase == DestinationLoadPhase.READY && cur.spaces.isNotEmpty() && appliedPrefillForAccountKey == cur.accountKey) {
            revalidateSelectionsLocked()
            return
        }

        destinationLoadJob?.cancel()
        _state.update {
            it.copy(
                destinationPhase = DestinationLoadPhase.LOADING,
                destinationError = null
            )
        }

        destinationLoadJob = scope.launch {
            try {
                var resolvedAcct = cur.accountKey ?: accountKeyProvider()?.takeIf { it.isNotBlank() }
                if (resolvedAcct == null || resolvedAcct == "default") {
                    runCatching { repository.getProfile() }
                        .onSuccess { p -> resolvedAcct = p.id }
                        .onFailure { err ->
                            if (err is AuthExpiredException) throw err
                        }
                }
                val finalAcct = resolvedAcct ?: "default"
                lastAuthAccountKey = finalAcct

                val spacesResult = repository.listSpaces()
                val loadedSpaces = spacesResult.getOrElse { err ->
                    _state.update { st ->
                        st.copy(
                            accountKey = finalAcct,
                            destinationPhase = DestinationLoadPhase.ERROR,
                            destinationError = err.message ?: "Unable to load Spaces. Check your connection and retry."
                        )
                    }
                    return@launch
                }

                val savedChoice = destinationPrefsStore.loadChoice(finalAcct)
                val activeRun = activePendingRunOrNull()
                val partialSpaceId = activeRun?.takeIf { it.confirmedSegmentCount > 0 }?.targetSpaceIdForPartialSave
                val partialActionId = activeRun?.takeIf { it.confirmedSegmentCount > 0 }?.targetActionIdForPartialSave

                val preferredSpaceId = when {
                    userModifiedSpaceInSession -> _state.value.selectedSpaceId
                    partialSpaceId != null -> partialSpaceId
                    else -> savedChoice?.spaceId
                }

                var nextSpaceId: String? = null
                var nextActionId: String? = _state.value.selectedActionId
                var nextNotice: String? = null
                var actionIdToValidate: String? = null

                if (loadedSpaces.isEmpty()) {
                    nextSpaceId = null
                    nextActionId = null
                    nextNotice = "No writable Spaces found. Create or join a Space first."
                } else if (preferredSpaceId != null) {
                    val spaceExists = loadedSpaces.any { it.id == preferredSpaceId }
                    if (spaceExists) {
                        nextSpaceId = preferredSpaceId
                        actionIdToValidate = when {
                            userModifiedActionInSession -> _state.value.selectedActionId
                            partialActionId != null -> partialActionId
                            savedChoice?.spaceId == preferredSpaceId -> savedChoice.actionId
                            else -> null
                        }
                    } else {
                        nextSpaceId = null
                        nextActionId = null
                        nextNotice = "Your saved Space is no longer available. Choose a Space and time-based Action."
                    }
                } else {
                    nextSpaceId = null
                    nextActionId = null
                }

                appliedPrefillForAccountKey = finalAcct
                _state.update { st ->
                    st.copy(
                        accountKey = finalAcct,
                        destinationPhase = DestinationLoadPhase.READY,
                        destinationError = null,
                        spaces = loadedSpaces,
                        selectedSpaceId = nextSpaceId,
                        selectedActionId = nextActionId,
                        savedChoiceNotice = nextNotice
                    )
                }

                if (nextSpaceId != null) {
                    loadActionsForSpace(
                        spaceId = nextSpaceId,
                        forceRefresh = forceRefresh,
                        validateActionId = actionIdToValidate
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthExpiredException) {
                handleCoordinatorAuthExpired(e.message)
            }
        }
    }

    fun selectPendingRun(runId: String) {
        if (_state.value.savePhase == SaveExecutionPhase.SAVING) return
        val exists = trackerController.snapshot.value.pendingReviews.any { it.runId == runId }
        if (!exists) return
        _state.update { st ->
            st.copy(
                activeRunId = runId,
                showingEmptySessionNotice = false,
                savePhase = SaveExecutionPhase.IDLE,
                saveError = null,
                lastSavedConfirmation = null
            )
        }
        ensureDestinationsLoaded(forceRefresh = false)
    }

    fun selectSpace(spaceId: String) {
        if (_state.value.savePhase == SaveExecutionPhase.SAVING) return
        if (_state.value.spaces.none { it.id == spaceId }) return
        val changed = _state.value.selectedSpaceId != spaceId
        userModifiedSpaceInSession = true
        if (changed) {
            userModifiedActionInSession = false
        }
        _state.update { st ->
            st.copy(
                selectedSpaceId = spaceId,
                selectedActionId = if (changed) null else st.selectedActionId,
                savedChoiceNotice = null,
                saveError = null,
                savePhase = if (st.savePhase == SaveExecutionPhase.ERROR || st.savePhase == SaveExecutionPhase.SAVED) {
                    SaveExecutionPhase.IDLE
                } else {
                    st.savePhase
                },
                lastSavedConfirmation = null
            )
        }
        loadActionsForSpace(spaceId = spaceId, forceRefresh = false, validateActionId = null)
    }

    fun selectAction(actionId: String) {
        if (_state.value.savePhase == SaveExecutionPhase.SAVING) return
        val sid = _state.value.selectedSpaceId ?: return
        val action = _state.value.actionsBySpaceId[sid].orEmpty().firstOrNull { it.id == actionId } ?: return
        if (!ActivityRetrospectConverter.isTimeBasedAction(action)) return
        userModifiedActionInSession = true
        _state.update { st ->
            st.copy(
                selectedActionId = action.id,
                savedChoiceNotice = null,
                saveError = null,
                savePhase = if (st.savePhase == SaveExecutionPhase.ERROR || st.savePhase == SaveExecutionPhase.SAVED) {
                    SaveExecutionPhase.IDLE
                } else {
                    st.savePhase
                },
                lastSavedConfirmation = null
            )
        }
    }

    fun retryLoadActions(spaceId: String) {
        val acct = _state.value.accountKey
        val saved = acct?.let { destinationPrefsStore.loadChoice(it) }
        val validateId = if (!userModifiedActionInSession && saved?.spaceId == spaceId) saved.actionId else _state.value.selectedActionId
        loadActionsForSpace(spaceId = spaceId, forceRefresh = true, validateActionId = validateId)
    }

    fun notifySpacesOrActionsMutated() {
        if (!_state.value.isSignedIn) return
        ensureDestinationsLoaded(forceRefresh = true)
    }

    private fun loadActionsForSpace(
        spaceId: String,
        forceRefresh: Boolean,
        validateActionId: String?
    ) {
        val existing = _state.value.actionsBySpaceId[spaceId]
        if (!forceRefresh && existing != null) {
            applyLoadedActionsForSpace(spaceId, existing, validateActionId)
            return
        }

        actionLoadJobs[spaceId]?.cancel()
        _state.update { st ->
            st.copy(
                loadingActionSpaceIds = st.loadingActionSpaceIds + spaceId,
                actionErrorBySpaceId = st.actionErrorBySpaceId - spaceId
            )
        }

        actionLoadJobs[spaceId] = scope.launch {
            try {
                val res = repository.loadActions(spaceId)
                res.fold(
                    onSuccess = { loaded ->
                        val sorted = loaded.sortedBy { it.name.lowercase(Locale.getDefault()) }
                        applyLoadedActionsForSpace(spaceId, sorted, validateActionId)
                    },
                    onFailure = { err ->
                        _state.update { st ->
                            st.copy(
                                loadingActionSpaceIds = st.loadingActionSpaceIds - spaceId,
                                actionErrorBySpaceId = st.actionErrorBySpaceId + (
                                    spaceId to (err.message ?: "Failed to load Actions for this Space.")
                                    )
                            )
                        }
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthExpiredException) {
                _state.update { st ->
                    st.copy(loadingActionSpaceIds = st.loadingActionSpaceIds - spaceId)
                }
                handleCoordinatorAuthExpired(e.message)
            }
        }
    }

    private fun applyLoadedActionsForSpace(
        spaceId: String,
        actions: List<ActionItem>,
        validateActionId: String?
    ) {
        _state.update { st ->
            val updatedMap = st.actionsBySpaceId + (spaceId to actions)
            var nextActionId = st.selectedActionId
            var nextNotice = st.savedChoiceNotice

            if (st.selectedSpaceId == spaceId) {
                val candidateId = validateActionId ?: st.selectedActionId
                if (candidateId != null) {
                    val found = actions.firstOrNull { it.id == candidateId }
                    if (found != null && ActivityRetrospectConverter.isTimeBasedAction(found)) {
                        nextActionId = found.id
                    } else {
                        nextActionId = null
                        nextNotice = "Your saved Action is no longer available or time-based. Choose a time-based Action."
                    }
                } else {
                    val timeActions = actions.filter { ActivityRetrospectConverter.isTimeBasedAction(it) }
                    if (timeActions.isEmpty()) {
                        nextActionId = null
                    }
                }
            }

            st.copy(
                actionsBySpaceId = updatedMap,
                loadingActionSpaceIds = st.loadingActionSpaceIds - spaceId,
                actionErrorBySpaceId = st.actionErrorBySpaceId - spaceId,
                selectedActionId = nextActionId,
                savedChoiceNotice = nextNotice
            )
        }
    }

    private fun revalidateSelectionsLocked() {
        _state.update { st ->
            val sid = st.selectedSpaceId ?: return@update st
            if (st.spaces.none { it.id == sid }) {
                return@update st.copy(
                    selectedSpaceId = null,
                    selectedActionId = null,
                    savedChoiceNotice = "Your saved Space is no longer available. Choose a Space and time-based Action."
                )
            }
            val aid = st.selectedActionId ?: return@update st
            val actions = st.actionsBySpaceId[sid] ?: return@update st
            val action = actions.firstOrNull { it.id == aid }
            if (action == null || !ActivityRetrospectConverter.isTimeBasedAction(action)) {
                return@update st.copy(
                    selectedActionId = null,
                    savedChoiceNotice = "Your saved Action is no longer available or time-based. Choose a time-based Action."
                )
            }
            st
        }
    }

    fun savePendingRun(runId: String): Job {
        val currentJob = activeSaveJob
        if (currentJob != null && currentJob.isActive) {
            return currentJob
        }
        val launched = scope.launch {
            saveMutex.withLock {
                performSavePendingRun(runId)
            }
        }
        activeSaveJob = launched
        return launched
    }

    private suspend fun performSavePendingRun(runId: String) {
        if (_state.value.savePhase == SaveExecutionPhase.SAVING) return

        val signedIn = isSignedInProvider()
        val currentAcct = if (signedIn) {
            _state.value.accountKey ?: accountKeyProvider()?.takeIf { it.isNotBlank() } ?: "default"
        } else {
            null
        }
        if (!signedIn || currentAcct == null) {
            _state.update {
                it.copy(
                    isSignedIn = false,
                    accountKey = null,
                    savePhase = SaveExecutionPhase.ERROR,
                    saveError = "Sign in to Duospect to save Retrospects."
                )
            }
            return
        }

        val initialRun = trackerController.pendingReviewById(runId)
        if (initialRun == null) {
            _state.update {
                it.copy(
                    savePhase = SaveExecutionPhase.ERROR,
                    saveError = "This session could not be found."
                )
            }
            return
        }
        if (initialRun.segments.isEmpty()) {
            _state.update {
                it.copy(
                    savePhase = SaveExecutionPhase.ERROR,
                    saveError = initialRun.legacyRecoveryUnavailableReason
                        ?: "There are no foreground intervals in this session to save."
                )
            }
            return
        }

        val snapshotState = _state.value
        val chosenSpace = snapshotState.selectedSpace
        val chosenAction = snapshotState.selectedAction

        if (chosenSpace == null) {
            _state.update {
                it.copy(
                    savePhase = SaveExecutionPhase.ERROR,
                    saveError = "Choose a writable Space first."
                )
            }
            return
        }
        if (chosenAction == null || !ActivityRetrospectConverter.isTimeBasedAction(chosenAction)) {
            _state.update {
                it.copy(
                    savePhase = SaveExecutionPhase.ERROR,
                    saveError = "Choose a time-based Action (unit such as s, min, or hr)."
                )
            }
            return
        }

        val validatedSegments = initialRun.segments.mapIndexed { index, seg ->
            val key = ActivityRetrospectConverter.segmentKey(index, seg)
            when (val res = ActivityRetrospectConverter.buildValidatedRetrospectInput(chosenSpace.id, chosenAction, seg)) {
                is ValidationResult.Invalid -> {
                    val firstErr = res.errors.values.firstOrNull() ?: "Segment ${index + 1} could not be validated."
                    _state.update {
                        it.copy(
                            savePhase = SaveExecutionPhase.ERROR,
                            saveError = firstErr
                        )
                    }
                    return
                }
                is ValidationResult.Valid -> key to res.value
            }
        }

        trackerController.resetPartialProgressIfDestinationChanged(
            runId = runId,
            spaceId = chosenSpace.id,
            actionId = chosenAction.id
        )

        val totalSegments = validatedSegments.size
        val startingConfirmed = trackerController.pendingReviewById(runId)?.confirmedSegmentCount ?: 0
        _state.update {
            it.copy(
                savePhase = SaveExecutionPhase.SAVING,
                saveError = null,
                saveProgressCurrent = startingConfirmed,
                saveProgressTotal = totalSegments,
                lastSavedConfirmation = null
            )
        }

        try {
            for ((index, pair) in validatedSegments.withIndex()) {
                val (segKey, input) = pair
                val latestRun = trackerController.pendingReviewById(runId) ?: break
                if (latestRun.confirmedEntryIdsBySegmentKey.containsKey(segKey)) {
                    _state.update {
                        it.copy(saveProgressCurrent = latestRun.confirmedSegmentCount)
                    }
                    continue
                }

                if (latestRun.uncertainSegmentKeys.contains(segKey)) {
                    val existing = try {
                        repository.findMatchingRetrospectEntry(input)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: AuthExpiredException) {
                        throw e
                    } catch (e: Exception) {
                        _state.update {
                            it.copy(
                                savePhase = SaveExecutionPhase.ERROR,
                                saveError = e.message
                                    ?: "Unable to verify previous segment timeout before retrying. Tap Retry to check safely."
                            )
                        }
                        return
                    }

                    if (existing != null) {
                        trackerController.markSegmentConfirmed(
                            runId = runId,
                            segmentKey = segKey,
                            entryId = existing.id,
                            spaceId = chosenSpace.id,
                            actionId = chosenAction.id
                        )
                        val count = trackerController.pendingReviewById(runId)?.confirmedSegmentCount ?: (index + 1)
                        _state.update { it.copy(saveProgressCurrent = count) }
                        continue
                    }
                }

                trackerController.markSegmentUncertain(
                    runId = runId,
                    segmentKey = segKey,
                    spaceId = chosenSpace.id,
                    actionId = chosenAction.id
                )

                when (val outcome = repository.createEntry(input)) {
                    is WriteOutcome.Success -> {
                        trackerController.markSegmentConfirmed(
                            runId = runId,
                            segmentKey = segKey,
                            entryId = outcome.value.id,
                            spaceId = chosenSpace.id,
                            actionId = chosenAction.id
                        )
                        val count = trackerController.pendingReviewById(runId)?.confirmedSegmentCount ?: (index + 1)
                        _state.update { it.copy(saveProgressCurrent = count) }
                    }

                    is WriteOutcome.UncertainTimeout -> {
                        _state.update {
                            it.copy(
                                savePhase = SaveExecutionPhase.ERROR,
                                saveError = "Connection timed out while saving (${index + 1} of $totalSegments). Tap Retry to verify and finish without duplicates."
                            )
                        }
                        return
                    }

                    is WriteOutcome.Error -> {
                        _state.update {
                            it.copy(
                                savePhase = SaveExecutionPhase.ERROR,
                                saveError = outcome.message
                            )
                        }
                        return
                    }
                }
            }

            destinationPrefsStore.saveChoice(currentAcct, chosenSpace.id, chosenAction.id)

            val minStartMs = validatedSegments.minOf { it.second.startTime.toEpochMilli() }
            val maxEndMs = validatedSegments.maxOf { it.second.endTime.toEpochMilli() }
            repository.invalidateChunksInRange(minStartMs, maxEndMs)

            trackerController.completePendingRunSaved(runId)
            val remainingNewestId = trackerController.snapshot.value.pendingReviews.lastOrNull()?.runId
            userModifiedSpaceInSession = false
            userModifiedActionInSession = false

            _state.update {
                it.copy(
                    activeRunId = remainingNewestId,
                    showingEmptySessionNotice = false,
                    savePhase = SaveExecutionPhase.SAVED,
                    saveError = null,
                    saveProgressCurrent = totalSegments,
                    saveProgressTotal = totalSegments,
                    lastSavedConfirmation = SavedRunConfirmation(
                        runId = runId,
                        savedCount = totalSegments,
                        spaceName = chosenSpace.name,
                        actionName = chosenAction.name
                    )
                )
            }
            _savedTimelineEvents.tryEmit(
                TimelineSavedEvent(
                    minStartMs = minStartMs,
                    maxEndMs = maxEndMs,
                    savedCount = totalSegments
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthExpiredException) {
            handleCoordinatorAuthExpired(e.message)
        }
    }

    private fun handleCoordinatorAuthExpired(message: String?) {
        onAuthExpired(message)
        _state.update { st ->
            st.copy(
                isSignedIn = false,
                accountKey = null,
                savePhase = SaveExecutionPhase.ERROR,
                saveError = message ?: "Your session expired. Sign in to Duospect and tap Retry."
            )
        }
    }

    private fun activePendingRunOrNull(): PendingRunReview? {
        val targetId = _state.value.activeRunId
        val list = trackerController.snapshot.value.pendingReviews
        return if (targetId != null) {
            list.firstOrNull { it.runId == targetId } ?: list.lastOrNull()
        } else {
            list.lastOrNull()
        }
    }
}
