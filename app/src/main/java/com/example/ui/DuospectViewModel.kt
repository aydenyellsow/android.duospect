package com.example.ui

import android.net.Uri
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.auth.AuthExpiredException
import com.example.data.auth.OAuthFlowException
import com.example.data.auth.OAuthManager
import com.example.data.model.ActionItem
import com.example.data.model.EntryItem
import com.example.data.model.EntryMode
import com.example.data.model.Space
import com.example.data.model.SpaceEntry
import com.example.data.prefs.InMemorySpacePresentationStore
import com.example.data.prefs.InMemoryTrackerDestinationPrefsStore
import com.example.data.prefs.SpacePresentationStore
import com.example.data.prefs.TrackerDestinationPrefsStore
import com.example.data.repo.DuospectRepository
import com.example.data.repo.WindowTimelineSnapshot
import com.example.data.repo.WriteOutcome
import com.example.data.tracker.InMemoryActivityTrackerStore
import com.example.data.tracker.NoOpActivitySignalSource
import com.example.domain.ActionColorHelper
import com.example.domain.ActionValidator
import com.example.domain.ActionValueDefaults
import com.example.domain.ActiveProspectSummary
import com.example.domain.CurrentProspectResolver
import com.example.domain.DailySummaryEngine
import com.example.domain.DailySummaryState
import com.example.domain.EntrySearchEngine
import com.example.domain.EntryValidator
import com.example.domain.PersistedIslandProspectSnapshot
import com.example.domain.SpaceBlock
import com.example.domain.SpaceBlockEngine
import com.example.domain.SpaceColorHelper
import com.example.domain.SpaceColorPalette
import com.example.domain.SpaceColorSlot
import com.example.domain.SpaceDisplayMode
import com.example.domain.SpaceValidator
import com.example.domain.TimelineCoordinateMath
import com.example.domain.TimelineDisplayItem
import com.example.domain.TimelineEngine
import com.example.domain.TimelineRecord
import com.example.domain.ValidationResult
import com.example.domain.tracker.TrackerLiveSnapshot
import com.example.tracker.ActivityRetrospectSaveCoordinator
import com.example.tracker.ActivityTrackerController
import com.example.tracker.DuospectIslandState
import com.example.tracker.RetrospectSaveUiState
import com.example.ui.components.HeaderCarouselTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

class DuospectViewModel(
    private val oauthManager: OAuthManager,
    private val repository: DuospectRepository,
    private val clockNowMillis: () -> Long = { System.currentTimeMillis() },
    private val zoneProvider: () -> ZoneId = { ZoneId.systemDefault() },
    private val spacePresentationStore: SpacePresentationStore = InMemorySpacePresentationStore(),
    private val trackerController: ActivityTrackerController = ActivityTrackerController(
        store = InMemoryActivityTrackerStore(),
        signalSource = NoOpActivitySignalSource()
    ),
    private val destinationPrefsStore: TrackerDestinationPrefsStore = InMemoryTrackerDestinationPrefsStore(),
    externalSaveCoordinator: ActivityRetrospectSaveCoordinator? = null,
    externalAuthExpiredEvents: SharedFlow<String?>? = null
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
    private val initialTopMs = initialNow - (2.4 * 3600.0 * 1000.0).roundToLong()
    private val initialZone = zoneProvider()
    private val initialDate = Instant.ofEpochMilli(initialTopMs).atZone(initialZone).toLocalDate()
    private val _viewportState = MutableStateFlow(
        TimelineViewportState(
            topTimeMs = initialTopMs,
            dpPerSecond = initialDpPerSecond,
            viewportHeightDp = 680f,
            hasInitializedViewport = false
        )
    )
    val viewportState: StateFlow<TimelineViewportState> = _viewportState.asStateFlow()

    private val _timelineState = MutableStateFlow(
        TimelineUiState(
            zoneId = initialZone,
            activeDate = initialDate,
            dailySummary = DailySummaryEngine.compute(
                date = initialDate,
                zoneId = initialZone,
                records = emptyList(),
                spaceModes = emptyMap(),
                isLoading = true
            )
        )
    )
    val timelineState: StateFlow<TimelineUiState> = _timelineState.asStateFlow()

    private val _sheetState = MutableStateFlow<EntrySheetState>(EntrySheetState.Closed)
    val sheetState: StateFlow<EntrySheetState> = _sheetState.asStateFlow()

    private val _actionManagerState = MutableStateFlow<ActionManagerState>(ActionManagerState.Closed)
    val actionManagerState: StateFlow<ActionManagerState> = _actionManagerState.asStateFlow()

    private val _spaceManagerState = MutableStateFlow<SpaceManagerState>(SpaceManagerState.Closed)
    val spaceManagerState: StateFlow<SpaceManagerState> = _spaceManagerState.asStateFlow()

    private val _searchState = MutableStateFlow(
        EntrySearchUiState(
            anchorDate = initialDate,
            startDate = initialDate.minusDays(3),
            endDate = initialDate.plusDays(3)
        )
    )
    val searchState: StateFlow<EntrySearchUiState> = _searchState.asStateFlow()

    val trackerSnapshot: StateFlow<TrackerLiveSnapshot> = trackerController.snapshot
    val islandState: StateFlow<DuospectIslandState> = trackerController.islandState

    private val saveCoordinator: ActivityRetrospectSaveCoordinator = externalSaveCoordinator
        ?: ActivityRetrospectSaveCoordinator(
            repository = repository,
            trackerController = trackerController,
            destinationPrefsStore = destinationPrefsStore,
            isSignedInProvider = { oauthManager.hasActiveSession() || _authState.value is AuthUiState.SignedIn },
            accountKeyProvider = {
                val signed = _authState.value as? AuthUiState.SignedIn
                signed?.profile?.id ?: signed?.userId ?: oauthManager.currentSession()?.userId
            },
            onAuthExpired = { msg ->
                if (_authState.value is AuthUiState.SignedIn) {
                    handleSessionExpired(msg)
                }
            }
        )
    val trackerSaveState: StateFlow<RetrospectSaveUiState> = saveCoordinator.state

    private val _isTrackerSheetOpen = MutableStateFlow(false)
    val isTrackerSheetOpen: StateFlow<Boolean> = _isTrackerSheetOpen.asStateFlow()

    private val _carouselPageRequest = MutableStateFlow<Pair<Int, Long>?>(null)
    val carouselPageRequest: StateFlow<Pair<Int, Long>?> = _carouselPageRequest.asStateFlow()

    private val actionsCache = mutableMapOf<String, List<ActionItem>>()
    private var windowLoadJob: Job? = null
    private var prefetchJob: Job? = null
    private var debounceLoadJob: Job? = null
    private var actionsLoadJob: Job? = null
    private var batchActionsJob: Job? = null
    private var managerActionsLoadJob: Job? = null
    private var spaceDetailLoadJob: Job? = null
    private var searchLoadJob: Job? = null
    private var trackerUiTickerJob: Job? = null
    private var windowGeneration: Long = 0L
    private var jumpRequestSeq: Long = 0L
    private var viewportCommandSeq: Long = 0L
    private var searchSessionSeq: Long = 0L
    private var carouselRequestSeq: Long = 0L
    private var pendingHighlightEntryId: String? = null
    private var pendingCenterOnEntryId: String? = null
    private var lastLoadedStartChunk: Long? = null
    private var lastLoadedEndChunk: Long? = null
    private var activeLoadChunkRange: LongRange? = null
    private var lastTravelDirection: Int = 0
    private var recordsAtNow: List<TimelineRecord> = emptyList()
    private var hasLoadedNowWindow: Boolean = false
    private var hasNowWindowError: Boolean = false
    private var nowWindowCoveredUntilMs: Long = Long.MIN_VALUE

    private var lastDisplayBuildRecordsRef: List<TimelineRecord>? = null
    private var lastDisplayBuildModes: Map<String, SpaceDisplayMode>? = null
    private var lastBuiltDisplayItems: List<TimelineDisplayItem> = emptyList()

    private var lastSummaryZoneId: ZoneId? = null
    private var lastSummaryRecordsRef: List<TimelineRecord>? = null
    private var lastSummaryIncludedSpaces: Set<String>? = null
    private var lastSummaryColors: Map<String, SpaceColorPalette>? = null
    private val cachedSummariesByDate = HashMap<LocalDate, DailySummaryState>()

    private data class LoadedSearchRangeKey(
        val startDate: LocalDate,
        val endDate: LocalDate,
        val zoneId: ZoneId,
        val spaceIds: Set<String>
    )

    private var completedSearchRangeKey: LoadedSearchRangeKey? = null

    init {
        trackerController.updateSelectedTimelineDate(initialDate)
        viewModelScope.launch {
            saveCoordinator.savedTimelineEvents.collect { event ->
                completedSearchRangeKey = null
                val nowMs = clockNowMillis()
                if (nowMs in (event.minStartMs - 1_000L)..(event.maxEndMs + 1_000L) ||
                    !repository.isRangeLoadedSync(nowMs, nowMs)
                ) {
                    hasLoadedNowWindow = false
                    recordsAtNow = emptyList()
                }
                if (_authState.value is AuthUiState.SignedIn) {
                    refreshTimeline(refreshSpaces = false)
                }
            }
        }
        if (externalAuthExpiredEvents != null) {
            viewModelScope.launch {
                externalAuthExpiredEvents.collect { msg ->
                    if (_authState.value is AuthUiState.SignedIn) {
                        handleSessionExpired(msg)
                    }
                }
            }
        }
        if (oauthManager.hasActiveSession()) {
            saveCoordinator.syncAuthState(true, oauthManager.currentSession()?.userId)
            loadProfileAndInitialWindow()
        } else {
            saveCoordinator.syncAuthState(false, null)
            syncIslandProspectSnapshot()
        }
        if (trackerController.snapshot.value.isTracking) {
            startTrackerUiTicker()
        }
    }

    // ---- Duospect Island & Activity Tracker Controls ----

    fun setIslandEnabled(enabled: Boolean): Boolean {
        return trackerController.setIslandEnabled(enabled)
    }

    fun recheckSpecialAccessPermissions() {
        trackerController.refreshPermissionAndResumeServiceIfNeeded()
    }

    private fun dismissInAppOverlaysForNavigation() {
        searchLoadJob?.cancel()
        _sheetState.value = EntrySheetState.Closed
        _actionManagerState.value = ActionManagerState.Closed
        _spaceManagerState.value = SpaceManagerState.Closed
        _searchState.update { it.copy(isOpen = false) }
        _isTrackerSheetOpen.value = false
    }

    fun openTimelineAtDateFromIsland(date: LocalDate) {
        dismissInAppOverlaysForNavigation()
        pendingHighlightEntryId = null
        pendingCenterOnEntryId = null
        jumpToDate(date)
    }

    fun openTimelineTodayFromIsland() {
        dismissInAppOverlaysForNavigation()
        pendingHighlightEntryId = null
        pendingCenterOnEntryId = null
        jumpToNow()
    }

    fun openTimelineAtEntryFromIsland(entryId: String, entryStartMs: Long? = null) {
        dismissInAppOverlaysForNavigation()
        val loadedRecord = _timelineState.value.records.firstOrNull { it.spaceEntry.entry.id == entryId }
            ?: recordsAtNow.firstOrNull { it.spaceEntry.entry.id == entryId }
        if (loadedRecord != null) {
            pendingCenterOnEntryId = null
            showEntryOnTimeline(loadedRecord.spaceEntry, enableOffSpaceIfNeeded = true)
            return
        }

        pendingHighlightEntryId = entryId
        pendingCenterOnEntryId = entryId
        val fallbackCandidate = trackerController.currentProspectSnapshot()
            .candidates
            .firstOrNull { it.entryId == entryId }
        val focusMs = entryStartMs?.takeIf { it > 0L }
            ?: fallbackCandidate?.startMs
            ?: clockNowMillis()
        val vp = _viewportState.value
        val targetTopMs = focusMs - (vp.visibleDurationMs() * 0.35).roundToLong()
        jumpToTimeMs(targetTopMs)
    }

    fun openTrackerSheet() {
        trackerController.refreshPermissionAndResumeServiceIfNeeded()
        saveCoordinator.ensureDestinationsLoaded(forceRefresh = false)
        _isTrackerSheetOpen.value = true
    }

    fun closeTrackerSheet() {
        _isTrackerSheetOpen.value = false
    }

    fun recheckUsageAccessPermission() {
        trackerController.refreshPermissionAndResumeServiceIfNeeded()
    }

    fun setTrackerAppInForeground(inForeground: Boolean) {
        trackerController.setAppInForeground(inForeground)
    }

    fun sampleTrackerNow() {
        trackerController.sampleNow()
        refreshActiveProspectNow()
    }

    fun startActivityTracking(): Boolean {
        val started = trackerController.startTracking()
        if (started) {
            _carouselPageRequest.value = HeaderCarouselTokens.PAGE_ACTIVITY to ++carouselRequestSeq
            startTrackerUiTicker()
        }
        return started
    }

    fun finishActivitySession() {
        trackerUiTickerJob?.cancel()
        trackerUiTickerJob = null
        trackerController.finishSession()
        saveCoordinator.ensureDestinationsLoaded(forceRefresh = false)
    }

    fun selectTrackerPendingRun(runId: String) {
        saveCoordinator.selectPendingRun(runId)
    }

    fun selectTrackerSaveSpace(spaceId: String) {
        saveCoordinator.selectSpace(spaceId)
    }

    fun selectTrackerSaveAction(actionId: String) {
        saveCoordinator.selectAction(actionId)
    }

    fun savePendingRunAsRetrospect(runId: String) {
        saveCoordinator.savePendingRun(runId)
    }

    fun retryTrackerSaveDestinations() {
        saveCoordinator.ensureDestinationsLoaded(forceRefresh = true)
    }

    fun retryTrackerSaveActions(spaceId: String) {
        saveCoordinator.retryLoadActions(spaceId)
    }

    private fun startTrackerUiTicker() {
        if (trackerUiTickerJob?.isActive == true) return
        trackerUiTickerJob = viewModelScope.launch {
            while (isActive) {
                if (!trackerController.snapshot.value.isTracking) break
                trackerController.sampleNow()
                trackerController.refreshLiveDisplayTick()
                refreshActiveProspectNow()
                delay(1_000L)
            }
        }
    }

    fun refreshActiveProspectNow() {
        val st = _timelineState.value
        val updated = resolveActiveProspectForState(
            records = st.records,
            spaceModes = st.spaceModes,
            zoneId = st.zoneId
        )
        if (updated != st.activeProspect) {
            _timelineState.update { it.copy(activeProspect = updated) }
        }
        syncIslandProspectSnapshot()
    }

    private fun resolveActiveProspectForState(
        records: List<TimelineRecord>,
        spaceModes: Map<String, SpaceDisplayMode>,
        zoneId: ZoneId
    ): ActiveProspectSummary? {
        val nowMs = clockNowMillis()
        if (repository.isRangeLoadedSync(nowMs, nowMs)) {
            recordsAtNow = records
            hasLoadedNowWindow = true
            nowWindowCoveredUntilMs = max(nowWindowCoveredUntilMs, nowMs + DuospectRepository.DEFAULT_BUFFER_MS)
        }
        val sourceRecords = if (hasLoadedNowWindow) recordsAtNow else records
        return CurrentProspectResolver.resolve(
            records = sourceRecords,
            spaceModes = spaceModes,
            nowMs = nowMs,
            zoneId = zoneId
        )
    }

    private fun syncIslandProspectSnapshot() {
        val authSignedIn = _authState.value is AuthUiState.SignedIn
        val st = _timelineState.value
        if (!authSignedIn) {
            trackerController.updateProspectSnapshot(
                PersistedIslandProspectSnapshot(
                    authSignedIn = false,
                    hasLoadedNowWindow = false,
                    hasNowWindowError = false,
                    zoneId = st.zoneId.id
                )
            )
            return
        }

        if (!hasLoadedNowWindow && !hasNowWindowError) {
            val existing = trackerController.currentProspectSnapshot()
            if (existing.authSignedIn && existing.hasLoadedNowWindow && !existing.hasNowWindowError) {
                return
            }
        }

        val nowMs = clockNowMillis()
        val sourceRecords = if (hasLoadedNowWindow) recordsAtNow else st.records
        val candidates = CurrentProspectResolver.extractCandidates(
            records = sourceRecords,
            spaceModes = st.spaceModes
        )
        trackerController.updateProspectSnapshot(
            PersistedIslandProspectSnapshot(
                authSignedIn = true,
                hasLoadedNowWindow = hasLoadedNowWindow,
                hasNowWindowError = hasNowWindowError,
                coveredUntilMs = if (hasLoadedNowWindow && !st.hasNoSpaces) nowWindowCoveredUntilMs else Long.MIN_VALUE,
                syncedAtWallMs = nowMs,
                zoneId = st.zoneId.id,
                candidates = candidates
            )
        )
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
                saveCoordinator.syncAuthState(true, session.userId)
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
        batchActionsJob?.cancel()
        managerActionsLoadJob?.cancel()
        spaceDetailLoadJob?.cancel()
        searchLoadJob?.cancel()
        oauthManager.signOut()
        viewModelScope.launch { clearTimelineMemory() }
        _authError.value = null
        _authState.value = AuthUiState.SignedOut
        saveCoordinator.syncAuthState(false, null)
        syncIslandProspectSnapshot()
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
            val newTop = nowMs - (spanMs * 0.30).roundToLong()
            _viewportState.value = current.copy(
                topTimeMs = newTop,
                dpPerSecond = defaultScale,
                viewportHeightDp = viewportHeightDp,
                hasInitializedViewport = true,
                viewportCommandVersion = ++viewportCommandSeq
            )
            syncActiveDateFromTop(newTop)
            if (_authState.value is AuthUiState.SignedIn) {
                scheduleWindowLoad(debounceMs = 0L, direction = 0)
            }
        } else if (kotlin.math.abs(current.viewportHeightDp - viewportHeightDp) > 1f) {
            val clampedScale = current.dpPerSecond.coerceIn(minDp, maxDp)
            val scaleChanged = kotlin.math.abs(clampedScale - current.dpPerSecond) > 1e-9
            _viewportState.value = current.copy(
                dpPerSecond = clampedScale,
                viewportHeightDp = viewportHeightDp,
                viewportCommandVersion = if (scaleChanged) ++viewportCommandSeq else current.viewportCommandVersion
            )
            if (_authState.value is AuthUiState.SignedIn) {
                scheduleWindowLoadIfNeeded(debounceMs = 0L, direction = 0)
            }
        }
    }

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
            hasInitializedViewport = true,
            pendingJump = if (prev.pendingJump != null && !isGestureActive) null else prev.pendingJump
        )
        syncActiveDateFromTop(topTimeMs)

        scheduleWindowLoadIfNeeded(
            debounceMs = if (isGestureActive) 120L else 20L,
            direction = direction
        )
    }

    fun onActiveDateChanged(topDate: LocalDate) {
        val zoneId = zoneProvider()
        val current = _timelineState.value
        if (current.activeDate == topDate && current.zoneId == zoneId) return
        val dir = when {
            topDate.isBefore(current.activeDate) -> -1
            topDate.isAfter(current.activeDate) -> 1
            else -> lastTravelDirection
        }
        lastTravelDirection = dir
        val dayLoaded = isDayFullyLoaded(topDate, zoneId)
        val (prevSum, curSum, nextSum) = computeAdjacentSummariesMemoized(
            activeDate = topDate,
            zoneId = zoneId,
            records = current.records,
            spaceModes = current.spaceModes,
            spaceColorsById = current.spaceColorsById,
            activeIsLoading = current.isLoading || !dayLoaded,
            hasError = current.errorMessage != null
        )
        _timelineState.update {
            it.copy(
                zoneId = zoneId,
                activeDate = topDate,
                dailySummary = curSum,
                prevDaySummary = prevSum,
                nextDaySummary = nextSum
            )
        }
        trackerController.updateSelectedTimelineDate(topDate)
        if (_authState.value is AuthUiState.SignedIn && !dayLoaded) {
            scheduleWindowLoad(debounceMs = 40L, direction = dir)
        }
    }

    fun jumpToDate(date: LocalDate) {
        val current = _viewportState.value
        val zoneId = zoneProvider()
        val currentTopZdt = Instant.ofEpochMilli(current.topTimeMs).atZone(zoneId)
        val targetTopMs = ZonedDateTime.of(date, currentTopZdt.toLocalTime(), zoneId).toInstant().toEpochMilli()
        val dir = if (targetTopMs < current.topTimeMs) -1 else 1
        lastTravelDirection = dir
        _viewportState.value = current.copy(
            topTimeMs = targetTopMs,
            hasInitializedViewport = true,
            viewportCommandVersion = ++viewportCommandSeq,
            pendingJump = null
        )
        val dayLoaded = isDayFullyLoaded(date, zoneId)
        _timelineState.update { st ->
            val (prevSum, curSum, nextSum) = computeAdjacentSummariesMemoized(
                activeDate = date,
                zoneId = zoneId,
                records = st.records,
                spaceModes = st.spaceModes,
                spaceColorsById = st.spaceColorsById,
                activeIsLoading = !dayLoaded,
                hasError = st.errorMessage != null
            )
            st.copy(
                zoneId = zoneId,
                activeDate = date,
                dailySummary = curSum,
                prevDaySummary = prevSum,
                nextDaySummary = nextSum
            )
        }
        trackerController.updateSelectedTimelineDate(date)
        scheduleWindowLoadIfNeeded(debounceMs = 0L, direction = dir)
    }

    fun jumpToTimeMs(targetTopMs: Long) {
        val current = _viewportState.value
        val dir = if (targetTopMs < current.topTimeMs) -1 else 1
        lastTravelDirection = dir
        _viewportState.value = current.copy(
            topTimeMs = targetTopMs,
            hasInitializedViewport = true,
            viewportCommandVersion = ++viewportCommandSeq,
            pendingJump = null
        )
        syncActiveDateFromTop(targetTopMs)
        scheduleWindowLoadIfNeeded(debounceMs = 0L, direction = dir)
    }

    fun jumpToNow() {
        val current = _viewportState.value
        val nowMs = clockNowMillis()
        val spanMs = current.visibleDurationMs()
        val targetTop = nowMs - (spanMs * 0.30).roundToLong()
        val dir = if (targetTop < current.topTimeMs) -1 else 1
        _viewportState.value = current.copy(
            topTimeMs = targetTop,
            hasInitializedViewport = true,
            viewportCommandVersion = ++viewportCommandSeq,
            pendingJump = null
        )
        syncActiveDateFromTop(targetTop)
        scheduleWindowLoadIfNeeded(debounceMs = 0L, direction = dir)
    }

    fun requestSmoothReturnToNow() {
        val current = _viewportState.value
        val nowMs = clockNowMillis()
        val spanMs = current.visibleDurationMs()
        val targetTop = nowMs - (spanMs * 0.30).roundToLong()
        val targetEnd = targetTop + spanMs
        val dir = if (targetTop < current.topTimeMs) -1 else 1
        val zoneId = zoneProvider()
        val targetDate = Instant.ofEpochMilli(targetTop).atZone(zoneId).toLocalDate()
        val (dayStart, dayEnd) = dayBoundsMs(targetDate, zoneId)

        _viewportState.value = current.copy(
            pendingJump = TimelineJumpRequest(
                requestId = ++jumpRequestSeq,
                targetTopMs = targetTop
            ),
            hasInitializedViewport = true
        )
        val dayLoaded = isDayFullyLoaded(targetDate, zoneId)
        _timelineState.update { st ->
            val (prevSum, curSum, nextSum) = computeAdjacentSummariesMemoized(
                activeDate = targetDate,
                zoneId = zoneId,
                records = st.records,
                spaceModes = st.spaceModes,
                spaceColorsById = st.spaceColorsById,
                activeIsLoading = !dayLoaded,
                hasError = st.errorMessage != null
            )
            st.copy(
                zoneId = zoneId,
                activeDate = targetDate,
                dailySummary = curSum,
                prevDaySummary = prevSum,
                nextDaySummary = nextSum
            )
        }
        trackerController.updateSelectedTimelineDate(targetDate)
        val reqStart = min(targetTop - DuospectRepository.DEFAULT_BUFFER_MS, dayStart)
        val reqEnd = max(targetEnd + DuospectRepository.DEFAULT_BUFFER_MS, (dayEnd - 1L).coerceAtLeast(dayStart))
        if (!repository.isRangeLoadedSync(reqStart, reqEnd)) {
            windowLoadJob?.cancel()
            debounceLoadJob?.cancel()
            loadWindowForBounds(
                visStart = targetTop,
                visEnd = targetEnd,
                activeDate = targetDate,
                refreshSpaces = false,
                forceReloadVisible = false,
                direction = dir
            )
        }
    }

    fun setSpaceDisplayMode(spaceId: String, mode: SpaceDisplayMode) {
        val accountKey = currentAccountKey()
        spacePresentationStore.saveMode(accountKey, spaceId, mode)
        _timelineState.update { st ->
            val updatedModes = st.spaceModes.toMutableMap().apply {
                put(spaceId, mode)
            }
            val displayItems = buildDisplayItemsMemoized(st.records, updatedModes)
            val allHidden = st.spaces.isNotEmpty() && st.spaces.all { sp ->
                (updatedModes[sp.id] ?: SpaceDisplayMode.ON) == SpaceDisplayMode.OFF
            }
            val dayLoaded = isDayFullyLoaded(st.activeDate, st.zoneId)
            val (prevSum, curSum, nextSum) = computeAdjacentSummariesMemoized(
                activeDate = st.activeDate,
                zoneId = st.zoneId,
                records = st.records,
                spaceModes = updatedModes,
                spaceColorsById = st.spaceColorsById,
                activeIsLoading = st.isLoading || !dayLoaded,
                hasError = st.errorMessage != null
            )
            val updatedHighlight = if (mode == SpaceDisplayMode.OFF && st.highlightedItemId != null) {
                val hl = displayItems.any { it.id == st.highlightedItemId }
                if (hl) st.highlightedItemId else null
            } else {
                st.highlightedItemId
            }
            val resolvedProspect = resolveActiveProspectForState(
                records = st.records,
                spaceModes = updatedModes,
                zoneId = st.zoneId
            )
            st.copy(
                spaceModes = updatedModes,
                displayItems = displayItems,
                allSpacesHidden = allHidden,
                dailySummary = curSum,
                prevDaySummary = prevSum,
                nextDaySummary = nextSum,
                highlightedItemId = updatedHighlight,
                activeProspect = resolvedProspect
            )
        }
        syncIslandProspectSnapshot()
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
            hasInitializedViewport = true,
            viewportCommandVersion = ++viewportCommandSeq,
            pendingJump = null
        )
        syncActiveDateFromTop(newTop)
        scheduleWindowLoadIfNeeded(debounceMs = 40L, direction = 0)
    }

    fun scrollByViewportFraction(fraction: Double) {
        val current = _viewportState.value
        val deltaMs = (current.visibleDurationMs().toDouble() * fraction).roundToLong()
        val newTop = current.topTimeMs + deltaMs
        val dir = if (deltaMs < 0L) -1 else 1
        _viewportState.value = current.copy(
            topTimeMs = newTop,
            hasInitializedViewport = true,
            viewportCommandVersion = ++viewportCommandSeq,
            pendingJump = null
        )
        syncActiveDateFromTop(newTop)
        scheduleWindowLoadIfNeeded(debounceMs = 40L, direction = dir)
    }

    private fun scheduleWindowLoadIfNeeded(debounceMs: Long, direction: Int) {
        val vp = _viewportState.value
        val zoneId = zoneProvider()
        val activeDate = _timelineState.value.activeDate
        val (dayStart, dayEnd) = dayBoundsMs(activeDate, zoneId)
        val effectiveStart = min(vp.topTimeMs - DuospectRepository.DEFAULT_BUFFER_MS, dayStart)
        val effectiveEnd = max(vp.visibleEndTimeMs() + DuospectRepository.DEFAULT_BUFFER_MS, (dayEnd - 1L).coerceAtLeast(dayStart))
        val needStart = DuospectRepository.chunkIndexFor(effectiveStart)
        val needEnd = DuospectRepository.chunkIndexFor(effectiveEnd)
        val rangeReady = repository.isRangeLoadedSync(effectiveStart, effectiveEnd)
        val crosses = !rangeReady ||
            lastLoadedStartChunk == null ||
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
                    saveCoordinator.syncAuthState(true, profile.id)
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
        val vp = _viewportState.value
        val zoneId = zoneProvider()
        val activeDate = _timelineState.value.activeDate
        loadWindowForBounds(
            visStart = vp.topTimeMs,
            visEnd = vp.visibleEndTimeMs(),
            activeDate = activeDate,
            refreshSpaces = refreshSpaces,
            forceReloadVisible = forceReloadVisible,
            direction = direction
        )
    }

    private fun loadWindowForBounds(
        visStart: Long,
        visEnd: Long,
        activeDate: LocalDate,
        refreshSpaces: Boolean,
        forceReloadVisible: Boolean,
        direction: Int
    ) {
        val zoneId = zoneProvider()
        val (dayStart, dayEnd) = dayBoundsMs(activeDate, zoneId)
        val reqEnd = (dayEnd - 1L).coerceAtLeast(dayStart)
        val effectiveStart = min(visStart - DuospectRepository.DEFAULT_BUFFER_MS, dayStart)
        val effectiveEnd = max(visEnd + DuospectRepository.DEFAULT_BUFFER_MS, reqEnd)
        val needFirst = DuospectRepository.chunkIndexFor(effectiveStart)
        val needLast = DuospectRepository.chunkIndexFor(effectiveEnd)

        if (!forceReloadVisible &&
            !refreshSpaces &&
            windowLoadJob?.isActive == true &&
            activeLoadChunkRange != null &&
            needFirst >= activeLoadChunkRange!!.first &&
            needLast <= activeLoadChunkRange!!.last
        ) {
            return
        }

        windowLoadJob?.cancel()
        if (forceReloadVisible || refreshSpaces) {
            prefetchJob?.cancel()
        }
        activeLoadChunkRange = needFirst..needLast
        val generation = ++windowGeneration

        _timelineState.update { st ->
            val dayAlreadyLoaded = !forceReloadVisible && isDayFullyLoaded(activeDate, zoneId)
            val (prevSum, curSum, nextSum) = computeAdjacentSummariesMemoized(
                activeDate = activeDate,
                zoneId = zoneId,
                records = st.records,
                spaceModes = st.spaceModes,
                spaceColorsById = st.spaceColorsById,
                activeIsLoading = !dayAlreadyLoaded,
                hasError = false
            )
            st.copy(
                zoneId = zoneId,
                activeDate = activeDate,
                isLoading = true,
                errorMessage = null,
                dailySummary = curSum,
                prevDaySummary = prevSum,
                nextDaySummary = nextSum
            )
        }

        windowLoadJob = viewModelScope.launch {
            try {
                val snapshot = repository.loadWindow(
                    visibleStartMs = visStart,
                    visibleEndMs = visEnd,
                    bufferMs = DuospectRepository.DEFAULT_BUFFER_MS,
                    refreshSpaces = refreshSpaces,
                    forceReloadVisible = forceReloadVisible,
                    requiredStartMs = dayStart,
                    requiredEndMs = reqEnd
                )
                if (generation != windowGeneration) return@launch

                activeLoadChunkRange = null
                applySnapshot(snapshot, forceRefreshActions = refreshSpaces)
                lastLoadedStartChunk = needFirst
                lastLoadedEndChunk = needLast

                if (snapshot is WindowTimelineSnapshot.Ready) {
                    launchPrefetch(generation, direction, visStart, visEnd, dayStart, reqEnd)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthExpiredException) {
                if (generation == windowGeneration) {
                    activeLoadChunkRange = null
                    handleSessionExpired(e.message)
                }
            }
        }
    }

    private fun launchPrefetch(
        generation: Long,
        direction: Int,
        visStart: Long,
        visEnd: Long,
        requiredStartMs: Long,
        requiredEndMs: Long
    ) {
        prefetchJob?.cancel()
        prefetchJob = viewModelScope.launch {
            try {
                val snapshot = repository.prefetchAdjacent(
                    visibleStartMs = visStart,
                    visibleEndMs = visEnd,
                    bufferMs = DuospectRepository.DEFAULT_BUFFER_MS,
                    direction = direction,
                    requiredStartMs = requiredStartMs,
                    requiredEndMs = requiredEndMs
                ) ?: return@launch

                if (generation != windowGeneration) return@launch
                applySnapshot(snapshot, forceRefreshActions = false)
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

    private fun applySnapshot(
        snapshot: WindowTimelineSnapshot,
        forceRefreshActions: Boolean
    ) {
        when (snapshot) {
            is WindowTimelineSnapshot.Ready -> {
                val validIds = snapshot.spaces.mapTo(HashSet()) { it.id }
                actionsCache.keys.retainAll(validIds)

                val savedModes = spacePresentationStore.loadModes(currentAccountKey())
                val resolvedModes = LinkedHashMap<String, SpaceDisplayMode>(snapshot.spaces.size)
                for (space in snapshot.spaces) {
                    resolvedModes[space.id] = savedModes[space.id] ?: SpaceDisplayMode.ON
                }
                val displayItems = buildDisplayItemsMemoized(snapshot.records, resolvedModes)
                val allHidden = snapshot.spaces.isNotEmpty() && snapshot.spaces.all { sp ->
                    resolvedModes[sp.id] == SpaceDisplayMode.OFF
                }

                val (bySpace, colorsById) = buildActionsStateMaps()
                val spaceColors = SpaceColorHelper.buildColorMap(snapshot.spaces)
                _timelineState.update { st ->
                    val dayLoaded = isDayFullyLoaded(st.activeDate, st.zoneId)
                    val (prevSum, curSum, nextSum) = computeAdjacentSummariesMemoized(
                        activeDate = st.activeDate,
                        zoneId = st.zoneId,
                        records = snapshot.records,
                        spaceModes = resolvedModes,
                        spaceColorsById = spaceColors,
                        activeIsLoading = !dayLoaded,
                        hasError = snapshot.visibleAllFailedError != null
                    )
                    val resolvedHighlight = resolveHighlightItemId(
                        displayItems = displayItems,
                        existingHighlightId = st.highlightedItemId
                    )
                    val resolvedProspect = resolveActiveProspectForState(
                        records = snapshot.records,
                        spaceModes = resolvedModes,
                        zoneId = st.zoneId
                    )
                    st.copy(
                        isLoading = false,
                        spaces = snapshot.spaces,
                        records = snapshot.records,
                        spaceModes = resolvedModes,
                        displayItems = displayItems,
                        allSpacesHidden = allHidden,
                        spaceColorsById = spaceColors,
                        dailySummary = curSum,
                        prevDaySummary = prevSum,
                        nextDaySummary = nextSum,
                        highlightedItemId = resolvedHighlight,
                        actionsBySpace = bySpace,
                        actionColorsById = colorsById,
                        partialFailures = snapshot.visibleFailures,
                        hasNoSpaces = false,
                        errorMessage = snapshot.visibleAllFailedError,
                        retainedChunkCount = snapshot.retainedChunkCount,
                        evictedChunkCount = snapshot.evictedChunkCount,
                        activeProspect = resolvedProspect
                    )
                }

                val centerTargetId = pendingCenterOnEntryId
                if (centerTargetId != null) {
                    val matchedRecord = snapshot.records.firstOrNull { it.spaceEntry.entry.id == centerTargetId }
                    if (matchedRecord != null) {
                        pendingCenterOnEntryId = null
                        val entrySpaceMode = resolvedModes[matchedRecord.spaceEntry.entry.space_id] ?: SpaceDisplayMode.ON
                        if (entrySpaceMode == SpaceDisplayMode.OFF) {
                            showEntryOnTimeline(matchedRecord.spaceEntry, enableOffSpaceIfNeeded = true)
                        } else {
                            val blockStartMs = if (entrySpaceMode == SpaceDisplayMode.BLOCK) {
                                displayItems.filterIsInstance<TimelineDisplayItem.Block>()
                                    .firstOrNull { b -> b.block.records.any { it.spaceEntry.entry.id == centerTargetId } }
                                    ?.block?.startMs ?: matchedRecord.startMs
                            } else {
                                matchedRecord.startMs
                            }
                            val vp = _viewportState.value
                            val desiredTopMs = blockStartMs - (vp.visibleDurationMs() * 0.35).roundToLong()
                            if (kotlin.math.abs(desiredTopMs - vp.topTimeMs) > 60_000L) {
                                jumpToTimeMs(desiredTopMs)
                            }
                        }
                    }
                }

                val nowMs = clockNowMillis()
                if (repository.isRangeLoadedSync(nowMs, nowMs)) {
                    recordsAtNow = snapshot.records
                    hasLoadedNowWindow = true
                    hasNowWindowError = snapshot.visibleAllFailedError != null || snapshot.visibleFailures.isNotEmpty()
                    nowWindowCoveredUntilMs = max(nowWindowCoveredUntilMs, nowMs + DuospectRepository.DEFAULT_BUFFER_MS)
                }
                syncIslandProspectSnapshot()

                val targetSpaceIds = if (forceRefreshActions) {
                    snapshot.spaces.map { it.id }
                } else {
                    snapshot.spaces.map { it.id }.filter { !actionsCache.containsKey(it) }
                }
                if (targetSpaceIds.isNotEmpty()) {
                    batchLoadActionsForSpaces(targetSpaceIds)
                }
            }

            is WindowTimelineSnapshot.NoSpaces -> {
                actionsCache.clear()
                lastDisplayBuildRecordsRef = null
                lastDisplayBuildModes = null
                lastBuiltDisplayItems = emptyList()
                pendingHighlightEntryId = null
                recordsAtNow = emptyList()
                hasLoadedNowWindow = true
                hasNowWindowError = false
                nowWindowCoveredUntilMs = Long.MIN_VALUE
                _timelineState.update { st ->
                    val (prevSum, curSum, nextSum) = computeAdjacentSummariesMemoized(
                        activeDate = st.activeDate,
                        zoneId = st.zoneId,
                        records = emptyList(),
                        spaceModes = emptyMap(),
                        spaceColorsById = emptyMap(),
                        activeIsLoading = false,
                        hasError = false
                    )
                    st.copy(
                        isLoading = false,
                        spaces = emptyList(),
                        records = emptyList(),
                        spaceModes = emptyMap(),
                        displayItems = emptyList(),
                        allSpacesHidden = false,
                        spaceColorsById = emptyMap(),
                        dailySummary = curSum,
                        prevDaySummary = prevSum,
                        nextDaySummary = nextSum,
                        highlightedItemId = null,
                        actionsBySpace = emptyMap(),
                        actionColorsById = emptyMap(),
                        partialFailures = emptyList(),
                        hasNoSpaces = true,
                        errorMessage = null,
                        activeProspect = null
                    )
                }
                syncIslandProspectSnapshot()
            }

            is WindowTimelineSnapshot.SpacesFailure -> {
                hasNowWindowError = true
                _timelineState.update { st ->
                    val (prevSum, curSum, nextSum) = computeAdjacentSummariesMemoized(
                        activeDate = st.activeDate,
                        zoneId = st.zoneId,
                        records = st.records,
                        spaceModes = st.spaceModes,
                        spaceColorsById = st.spaceColorsById,
                        activeIsLoading = false,
                        hasError = true
                    )
                    st.copy(
                        isLoading = false,
                        errorMessage = snapshot.message,
                        dailySummary = curSum,
                        prevDaySummary = prevSum,
                        nextDaySummary = nextSum
                    )
                }
                syncIslandProspectSnapshot()
            }
        }
    }

    private fun buildDisplayItemsMemoized(
        records: List<TimelineRecord>,
        modes: Map<String, SpaceDisplayMode>
    ): List<TimelineDisplayItem> {
        if (lastDisplayBuildRecordsRef === records && lastDisplayBuildModes == modes) {
            return lastBuiltDisplayItems
        }
        val built = SpaceBlockEngine.buildDisplayItems(records, modes)
        lastDisplayBuildRecordsRef = records
        lastDisplayBuildModes = modes.toMap()
        lastBuiltDisplayItems = built
        return built
    }

    private fun computeAdjacentSummariesMemoized(
        activeDate: LocalDate,
        zoneId: ZoneId,
        records: List<TimelineRecord>,
        spaceModes: Map<String, SpaceDisplayMode>,
        spaceColorsById: Map<String, SpaceColorPalette>,
        activeIsLoading: Boolean,
        hasError: Boolean
    ): Triple<DailySummaryState, DailySummaryState, DailySummaryState> {
        // Normalize space inclusion (ON and BLOCK are equivalent for gradient and totals; OFF is excluded).
        val includedSpaces = buildSet {
            for (rec in records) {
                val sid = rec.spaceEntry.entry.space_id
                if ((spaceModes[sid] ?: SpaceDisplayMode.ON) != SpaceDisplayMode.OFF) {
                    add(sid)
                }
            }
            for ((sid, m) in spaceModes) {
                if (m != SpaceDisplayMode.OFF) add(sid)
            }
        }

        if (lastSummaryZoneId != zoneId ||
            lastSummaryRecordsRef !== records ||
            lastSummaryIncludedSpaces != includedSpaces ||
            lastSummaryColors != spaceColorsById
        ) {
            cachedSummariesByDate.clear()
            lastSummaryZoneId = zoneId
            lastSummaryRecordsRef = records
            lastSummaryIncludedSpaces = includedSpaces
            lastSummaryColors = spaceColorsById
        }

        fun getForDate(date: LocalDate, isLoadingFlag: Boolean, hasErrFlag: Boolean): DailySummaryState {
            val cached = cachedSummariesByDate[date]
            if (cached != null) {
                return if (cached.isLoading == isLoadingFlag && cached.hasError == hasErrFlag) {
                    cached
                } else {
                    cached.copy(isLoading = isLoadingFlag, hasError = hasErrFlag)
                }
            }
            val computed = DailySummaryEngine.compute(
                date = date,
                zoneId = zoneId,
                records = records,
                spaceModes = spaceModes,
                isLoading = isLoadingFlag,
                hasError = hasErrFlag,
                spaceColorsById = spaceColorsById
            )
            cachedSummariesByDate[date] = computed
            return computed
        }

        val prevDate = activeDate.minusDays(1)
        val nextDate = activeDate.plusDays(1)
        val prevLoaded = isDayFullyLoaded(prevDate, zoneId)
        val nextLoaded = isDayFullyLoaded(nextDate, zoneId)
        return Triple(
            getForDate(prevDate, !prevLoaded, false),
            getForDate(activeDate, activeIsLoading, hasError),
            getForDate(nextDate, !nextLoaded, false)
        )
    }

    private fun resolveHighlightItemId(
        displayItems: List<TimelineDisplayItem>,
        existingHighlightId: String?
    ): String? {
        val pendingId = pendingHighlightEntryId ?: return existingHighlightId
        for (item in displayItems) {
            when (item) {
                is TimelineDisplayItem.Entry -> {
                    if (item.record.spaceEntry.entry.id == pendingId) {
                        pendingHighlightEntryId = null
                        return item.id
                    }
                }
                is TimelineDisplayItem.Block -> {
                    if (item.block.records.any { it.spaceEntry.entry.id == pendingId }) {
                        pendingHighlightEntryId = null
                        return item.id
                    }
                }
            }
        }
        return existingHighlightId
    }

    private fun currentAccountKey(): String {
        val auth = _authState.value as? AuthUiState.SignedIn ?: return "default"
        return auth.profile?.id ?: auth.userId ?: "default"
    }

    private fun syncActiveDateFromTop(topTimeMs: Long) {
        val zoneId = zoneProvider()
        val nextDate = Instant.ofEpochMilli(topTimeMs).atZone(zoneId).toLocalDate()
        val current = _timelineState.value
        if (current.activeDate != nextDate || current.zoneId != zoneId) {
            val dayLoaded = isDayFullyLoaded(nextDate, zoneId)
            _timelineState.update { st ->
                val (prevSum, curSum, nextSum) = computeAdjacentSummariesMemoized(
                    activeDate = nextDate,
                    zoneId = zoneId,
                    records = st.records,
                    spaceModes = st.spaceModes,
                    spaceColorsById = st.spaceColorsById,
                    activeIsLoading = st.isLoading || !dayLoaded,
                    hasError = st.errorMessage != null
                )
                st.copy(
                    zoneId = zoneId,
                    activeDate = nextDate,
                    dailySummary = curSum,
                    prevDaySummary = prevSum,
                    nextDaySummary = nextSum
                )
            }
            trackerController.updateSelectedTimelineDate(nextDate)
        }
    }

    private fun dayBoundsMs(date: LocalDate, zoneId: ZoneId): Pair<Long, Long> {
        val dayStart = date.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val dayEnd = date.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        return dayStart to dayEnd
    }

    private fun isDayFullyLoaded(date: LocalDate, zoneId: ZoneId): Boolean {
        val (dayStart, dayEnd) = dayBoundsMs(date, zoneId)
        return repository.isRangeLoadedSync(dayStart, (dayEnd - 1L).coerceAtLeast(dayStart))
    }

    private fun batchLoadActionsForSpaces(spaceIds: List<String>) {
        batchActionsJob?.cancel()
        batchActionsJob = viewModelScope.launch {
            try {
                val loadedMap = repository.loadActionsForSpaces(spaceIds)
                if (loadedMap.isNotEmpty()) {
                    for ((spaceId, list) in loadedMap) {
                        actionsCache[spaceId] = list.sortedBy { it.name.lowercase(Locale.getDefault()) }
                    }
                    publishActionsToTimelineState()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthExpiredException) {
                handleSessionExpired(e.message)
            } catch (_: Exception) {
                // Non-fatal: timeline falls back to monochrome if actions failed to load
            }
        }
    }

    private fun buildActionsStateMaps(): Pair<Map<String, List<ActionItem>>, Map<String, Color>> {
        val bySpace = LinkedHashMap<String, List<ActionItem>>(actionsCache.size)
        val colors = HashMap<String, Color>()
        for ((spaceId, list) in actionsCache) {
            bySpace[spaceId] = list
            for (action in list) {
                val parsed = ActionColorHelper.resolveActionColor(action)
                if (parsed != null) {
                    colors[action.id] = parsed
                }
            }
        }
        return bySpace to colors
    }

    private fun publishActionsToTimelineState() {
        val (bySpace, colors) = buildActionsStateMaps()
        _timelineState.update {
            it.copy(
                actionsBySpace = bySpace,
                actionColorsById = colors
            )
        }
    }

    fun recentUsageByActionForSpace(spaceId: String?): Map<String, Long> {
        if (spaceId == null) return emptyMap()
        val records = _timelineState.value.records
        if (records.isEmpty()) return emptyMap()
        val result = HashMap<String, Long>()
        for (rec in records) {
            val entry = rec.spaceEntry.entry
            if (entry.space_id == spaceId) {
                val prev = result[entry.action_id]
                if (prev == null || rec.startMs > prev) {
                    result[entry.action_id] = rec.startMs
                }
            }
        }
        return result
    }

    // ---- Entry Sheet & Autocomplete Flows ----

    fun openNewEntrySheet() {
        val nowMs = clockNowMillis()
        val zoneId = zoneProvider()
        openNewEntryInternal(
            startInstant = roundDownToLocalMinute(Instant.ofEpochMilli(nowMs), zoneId),
            initialMode = EntryMode.RETROSPECT
        )
    }

    fun openNewEntryAtTime(tappedEpochMs: Long) {
        if (_timelineState.value.spaces.isEmpty()) return
        val nowMs = clockNowMillis()
        val zoneId = zoneProvider()
        val nearNow = kotlin.math.abs(tappedEpochMs - nowMs) <= 1000L
        val effectiveMs = if (nearNow) nowMs else tappedEpochMs
        val initialMode = if (!nearNow && effectiveMs > nowMs) {
            EntryMode.PROSPECT
        } else {
            EntryMode.RETROSPECT
        }
        openNewEntryInternal(
            startInstant = roundDownToLocalMinute(Instant.ofEpochMilli(effectiveMs), zoneId),
            initialMode = initialMode
        )
    }

    private fun roundDownToLocalMinute(instant: Instant, zoneId: ZoneId): Instant {
        return ZonedDateTime.ofInstant(instant, zoneId)
            .truncatedTo(ChronoUnit.MINUTES)
            .toInstant()
    }

    private fun openNewEntryInternal(
        startInstant: Instant,
        initialMode: EntryMode
    ) {
        val spaces = _timelineState.value.spaces
        val lastUsedId = spacePresentationStore.loadLastUsedSpaceId(currentAccountKey())
        val preselectedSpaceId = when {
            spaces.size == 1 -> spaces.first().id
            lastUsedId != null && spaces.any { it.id == lastUsedId } -> lastUsedId
            else -> null
        }
        val defaultEnd = startInstant.plusSeconds(30 * 60L)
        val baseline = EntryDraftBaseline(
            selectedSpaceId = preselectedSpaceId,
            selectedActionId = null,
            mode = initialMode,
            labelText = "",
            valueText = "",
            startInstant = startInstant,
            endInstant = defaultEnd,
            entryMdText = "",
            metadataText = ""
        )

        val initialForm = EntryFormState(
            editingEntry = null,
            selectedSpaceId = preselectedSpaceId,
            selectedActionId = null,
            actionQueryText = "",
            actionSuggestionsExpanded = false,
            mode = initialMode,
            labelText = "",
            valueText = "",
            startInstant = startInstant,
            endInstant = defaultEnd,
            entryMdText = "",
            metadataText = "",
            actionsState = ActionsLoadState.Idle,
            currentStep = EntryFormStep.SPACE_ACTION,
            modeManuallySelected = false,
            valueManuallyEdited = false,
            baseline = baseline
        )
        _sheetState.value = EntrySheetState.Form(initialForm)

        if (preselectedSpaceId != null) {
            loadActionsForForm(preselectedSpaceId)
        }
    }

    fun openCandidatePicker(candidates: List<TimelineRecord>) {
        _sheetState.value = EntrySheetState.CandidatePicker(candidates = candidates)
    }

    fun openSpaceBlockDetail(block: SpaceBlock) {
        _sheetState.value = EntrySheetState.SpaceBlockDetail(block = block)
    }

    fun openEntryDetail(spaceEntry: SpaceEntry) {
        _sheetState.value = EntrySheetState.Detail(spaceEntry = spaceEntry)
    }

    fun openEditFromDetail(spaceEntry: SpaceEntry) {
        val entry = spaceEntry.entry
        val start = TimelineEngine.parseInstantOrNull(entry.start_time) ?: Instant.now()
        val end = TimelineEngine.parseInstantOrNull(entry.end_time) ?: start
        val metaText = if (entry.metadata.isEmpty()) "" else entry.metadata.toString()
        val formattedVal = formatNumericValue(entry.value)
        val baseline = EntryDraftBaseline(
            selectedSpaceId = entry.space_id,
            selectedActionId = entry.action_id,
            mode = entry.mode,
            labelText = entry.label.orEmpty(),
            valueText = formattedVal,
            startInstant = start,
            endInstant = end,
            entryMdText = entry.entry_md.orEmpty(),
            metadataText = metaText
        )

        val form = EntryFormState(
            editingEntry = spaceEntry,
            selectedSpaceId = entry.space_id,
            selectedActionId = entry.action_id,
            actionQueryText = entry.action_name ?: "Action",
            actionSuggestionsExpanded = false,
            mode = entry.mode,
            labelText = entry.label.orEmpty(),
            valueText = formattedVal,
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
            ),
            currentStep = EntryFormStep.SPACE_ACTION,
            modeManuallySelected = true,
            valueManuallyEdited = false,
            baseline = baseline
        )
        _sheetState.value = EntrySheetState.Form(form)
    }

    fun closeSheet() {
        val current = _sheetState.value
        if (current is EntrySheetState.Form && current.form.isSubmitting) return
        if (current is EntrySheetState.Detail && current.isDeleting) return
        actionsLoadJob?.cancel()
        val returnToSearch = (current as? EntrySheetState.Detail)?.returnToSearchOnDismiss == true
        _sheetState.value = EntrySheetState.Closed
        if (returnToSearch) {
            reopenSearchPreservingState()
        }
    }

    // ---- Entry Search & Show On Timeline ----

    fun openEntrySearch() {
        val zoneId = zoneProvider()
        val anchorDate = _timelineState.value.activeDate
        val (defStart, defEnd) = EntrySearchEngine.defaultCenteredRange(anchorDate)
        val newToken = ++searchSessionSeq
        _searchState.update {
            EntrySearchUiState(
                isOpen = true,
                query = "",
                anchorDate = anchorDate,
                startDate = defStart,
                endDate = defEnd,
                rangeError = null,
                isLoading = true,
                completedSpaces = 0,
                totalSpaces = _timelineState.value.spaces.size,
                recordsInRange = emptyList(),
                results = emptyList(),
                failedSpaces = emptyList(),
                hasCompletedFetchForCurrentRange = false,
                savedScrollIndex = 0,
                savedScrollOffset = 0,
                sessionToken = newToken
            )
        }
        startSearchRangeLoad(defStart, defEnd, zoneId, forceReload = false)
    }

    fun closeEntrySearch() {
        searchLoadJob?.cancel()
        _searchState.update { it.copy(isOpen = false, isLoading = false) }
    }

    fun onSearchQueryChanged(query: String) {
        val zoneId = zoneProvider()
        _searchState.update { st ->
            val (startMs, endMs) = EntrySearchEngine.rangeBoundsMs(st.startDate, st.endDate, zoneId)
            val filtered = EntrySearchEngine.search(
                records = st.recordsInRange,
                rawQuery = query,
                rangeStartMs = startMs,
                rangeEndMs = endMs
            )
            st.copy(
                query = query,
                results = filtered,
                savedScrollIndex = 0,
                savedScrollOffset = 0
            )
        }
    }

    fun onSearchRangeChanged(startDate: LocalDate, endDate: LocalDate) {
        if (endDate.isBefore(startDate)) {
            _searchState.update { it.copy(rangeError = "End date must be on or after start date.") }
            return
        }
        val zoneId = zoneProvider()
        _searchState.update { st ->
            val (startMs, endMs) = EntrySearchEngine.rangeBoundsMs(startDate, endDate, zoneId)
            val filtered = EntrySearchEngine.search(
                records = st.recordsInRange,
                rawQuery = st.query,
                rangeStartMs = startMs,
                rangeEndMs = endMs
            )
            st.copy(
                startDate = startDate,
                endDate = endDate,
                rangeError = null,
                savedScrollIndex = 0,
                savedScrollOffset = 0,
                results = filtered
            )
        }
        startSearchRangeLoad(startDate, endDate, zoneId, forceReload = false)
    }

    fun retrySearchRange() {
        val st = _searchState.value
        val zoneId = zoneProvider()
        startSearchRangeLoad(st.startDate, st.endDate, zoneId, forceReload = true)
    }

    private fun reopenSearchPreservingState() {
        val st = _searchState.value
        val zoneId = zoneProvider()
        val spaces = _timelineState.value.spaces
        val key = LoadedSearchRangeKey(
            startDate = st.startDate,
            endDate = st.endDate,
            zoneId = zoneId,
            spaceIds = spaces.mapTo(HashSet()) { it.id }
        )
        _searchState.update { it.copy(isOpen = true) }
        if (completedSearchRangeKey != key && !st.hasCompletedFetchForCurrentRange) {
            startSearchRangeLoad(st.startDate, st.endDate, zoneId, forceReload = false)
        }
    }

    private fun startSearchRangeLoad(
        startDate: LocalDate,
        endDate: LocalDate,
        zoneId: ZoneId,
        forceReload: Boolean
    ) {
        val spaces = _timelineState.value.spaces
        val targetKey = LoadedSearchRangeKey(
            startDate = startDate,
            endDate = endDate,
            zoneId = zoneId,
            spaceIds = spaces.mapTo(HashSet()) { it.id }
        )
        if (!forceReload &&
            completedSearchRangeKey == targetKey &&
            _searchState.value.failedSpaces.isEmpty() &&
            _searchState.value.hasCompletedFetchForCurrentRange
        ) {
            val (startMs, endMs) = EntrySearchEngine.rangeBoundsMs(startDate, endDate, zoneId)
            _searchState.update { st ->
                st.copy(
                    isLoading = false,
                    results = EntrySearchEngine.search(st.recordsInRange, st.query, startMs, endMs)
                )
            }
            return
        }

        searchLoadJob?.cancel()
        val (rangeStartMs, rangeEndMs) = EntrySearchEngine.rangeBoundsMs(startDate, endDate, zoneId)
        _searchState.update {
            it.copy(
                isLoading = true,
                completedSpaces = 0,
                totalSpaces = spaces.size,
                failedSpaces = emptyList(),
                hasCompletedFetchForCurrentRange = false
            )
        }

        searchLoadJob = viewModelScope.launch {
            try {
                repository.searchEntriesInRange(
                    rangeStartMs = rangeStartMs,
                    rangeEndMs = rangeEndMs,
                    spacesOverride = spaces.takeIf { it.isNotEmpty() }
                ).collectLatest { progress ->
                    val current = _searchState.value
                    if (current.startDate != startDate || current.endDate != endDate) return@collectLatest
                    val matches = EntrySearchEngine.search(
                        records = progress.records,
                        rawQuery = current.query,
                        rangeStartMs = rangeStartMs,
                        rangeEndMs = rangeEndMs
                    )
                    val completed = !progress.isLoading
                    if (completed && progress.failedSpaces.isEmpty()) {
                        completedSearchRangeKey = targetKey
                    }
                    _searchState.update {
                        it.copy(
                            isLoading = progress.isLoading,
                            completedSpaces = progress.completedSpaces,
                            totalSpaces = progress.totalSpaces,
                            recordsInRange = progress.records,
                            results = matches,
                            failedSpaces = progress.failedSpaces,
                            hasCompletedFetchForCurrentRange = completed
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

    fun openEntryDetailFromSearch(
        spaceEntry: SpaceEntry,
        scrollIndex: Int,
        scrollOffset: Int
    ) {
        _searchState.update {
            it.copy(
                isOpen = false,
                savedScrollIndex = scrollIndex.coerceAtLeast(0),
                savedScrollOffset = scrollOffset.coerceAtLeast(0)
            )
        }
        _sheetState.value = EntrySheetState.Detail(
            spaceEntry = spaceEntry,
            returnToSearchOnDismiss = true
        )
    }

    fun showEntryOnTimeline(
        spaceEntry: SpaceEntry,
        enableOffSpaceIfNeeded: Boolean = false
    ) {
        val entry = spaceEntry.entry
        val currentMode = _timelineState.value.spaceModes[entry.space_id] ?: SpaceDisplayMode.ON
        if (currentMode == SpaceDisplayMode.OFF && !enableOffSpaceIfNeeded) {
            return
        }
        if (currentMode == SpaceDisplayMode.OFF && enableOffSpaceIfNeeded) {
            setSpaceDisplayMode(entry.space_id, SpaceDisplayMode.ON)
        }

        val effectiveMode = _timelineState.value.spaceModes[entry.space_id] ?: SpaceDisplayMode.ON
        val startInstant = TimelineEngine.parseInstantOrNull(entry.start_time) ?: Instant.now()
        val entryStartMs = startInstant.toEpochMilli()

        val displayItems = _timelineState.value.displayItems
        var focusMs = entryStartMs
        var immediateHighlightId: String? = null
        if (effectiveMode == SpaceDisplayMode.BLOCK) {
            val blockItem = displayItems.filterIsInstance<TimelineDisplayItem.Block>()
                .firstOrNull { item ->
                    item.block.spaceId == entry.space_id &&
                        item.block.records.any { it.spaceEntry.entry.id == entry.id }
                }
            if (blockItem != null) {
                focusMs = blockItem.block.startMs
                immediateHighlightId = blockItem.id
                pendingHighlightEntryId = null
            } else {
                pendingHighlightEntryId = entry.id
            }
        } else {
            val entryItem = displayItems.filterIsInstance<TimelineDisplayItem.Entry>()
                .firstOrNull { it.record.spaceEntry.entry.id == entry.id }
            if (entryItem != null) {
                immediateHighlightId = entryItem.id
                pendingHighlightEntryId = null
            } else {
                pendingHighlightEntryId = entry.id
            }
        }

        searchLoadJob?.cancel()
        _searchState.update { it.copy(isOpen = false) }
        _sheetState.value = EntrySheetState.Closed
        _timelineState.update { it.copy(highlightedItemId = immediateHighlightId) }

        val vp = _viewportState.value
        val targetTopMs = focusMs - (vp.visibleDurationMs() * 0.35).roundToLong()
        jumpToTimeMs(targetTopMs)
    }

    fun clearTimelineHighlight() {
        pendingHighlightEntryId = null
        if (_timelineState.value.highlightedItemId != null) {
            _timelineState.update { it.copy(highlightedItemId = null) }
        }
    }

    fun onFormStepSelected(step: EntryFormStep) {
        updateForm { it.copy(currentStep = step) }
    }

    fun onNextFormStep() {
        updateForm { form ->
            val nextOrdinal = (form.currentStep.ordinal + 1).coerceAtMost(EntryFormStep.entries.lastIndex)
            form.copy(currentStep = EntryFormStep.entries[nextOrdinal])
        }
    }

    fun onPreviousFormStep() {
        updateForm { form ->
            val prevOrdinal = (form.currentStep.ordinal - 1).coerceAtLeast(0)
            form.copy(currentStep = EntryFormStep.entries[prevOrdinal])
        }
    }

    fun onFormModeSelected(mode: EntryMode) {
        updateForm { form ->
            if (form.editingEntry != null) return@updateForm form
            form.copy(mode = mode, modeManuallySelected = true)
        }
    }

    fun onFormStartInstantChanged(newStart: Instant) {
        updateForm { form ->
            val errs = form.fieldErrors.toMutableMap().apply { remove("time") }
            val updatedMode = if (form.editingEntry == null && !form.modeManuallySelected) {
                if (newStart.toEpochMilli() > clockNowMillis()) EntryMode.PROSPECT else EntryMode.RETROSPECT
            } else {
                form.mode
            }
            form.copy(
                startInstant = newStart,
                mode = updatedMode,
                fieldErrors = errs
            )
        }
    }

    fun onFormEndInstantChanged(newEnd: Instant) {
        updateForm { form ->
            val errs = form.fieldErrors.toMutableMap().apply { remove("time") }
            form.copy(endInstant = newEnd, fieldErrors = errs)
        }
    }

    fun onFormValueChanged(valueText: String) {
        updateForm { form ->
            val errs = form.fieldErrors.toMutableMap().apply { remove("value") }
            form.copy(
                valueText = valueText,
                valueManuallyEdited = true,
                fieldErrors = errs
            )
        }
    }

    fun onFormSpaceSelected(spaceId: String) {
        val current = (_sheetState.value as? EntrySheetState.Form)?.form ?: return
        if (current.editingEntry != null || current.isSubmitting) return
        if (current.selectedSpaceId == spaceId) return

        val updatedErrors = current.fieldErrors.toMutableMap().apply {
            remove("space")
            remove("action")
        }
        val resetValueText = if (!current.valueManuallyEdited) "" else current.valueText
        _sheetState.value = EntrySheetState.Form(
            current.copy(
                selectedSpaceId = spaceId,
                selectedActionId = null,
                actionQueryText = "",
                actionSuggestionsExpanded = false,
                valueText = resetValueText,
                fieldErrors = updatedErrors,
                submitError = null,
                actionsState = ActionsLoadState.Loading
            )
        )
        loadActionsForForm(spaceId)
    }

    fun onActionQueryChanged(query: String) {
        updateForm { form ->
            if (form.editingEntry != null) return@updateForm form
            val errs = form.fieldErrors.toMutableMap().apply { remove("action") }
            form.copy(
                selectedActionId = null,
                actionQueryText = query,
                actionSuggestionsExpanded = true,
                fieldErrors = errs,
                submitError = null
            )
        }
    }

    fun onActionFieldFocusChanged(focused: Boolean) {
        updateForm { form ->
            if (form.editingEntry != null) return@updateForm form
            if (focused) {
                form.copy(actionSuggestionsExpanded = true)
            } else {
                form
            }
        }
    }

    fun onActionSuggestionsDismissed() {
        updateForm { form ->
            form.copy(actionSuggestionsExpanded = false)
        }
    }

    fun onActionSuggestionSelected(action: ActionItem) {
        updateForm { form ->
            if (form.editingEntry != null) return@updateForm form
            val errs = form.fieldErrors.toMutableMap().apply {
                remove("action")
                if (!form.valueManuallyEdited) remove("value")
            }
            val nextValueText = if (!form.valueManuallyEdited) {
                ActionValueDefaults.defaultValueTextForAction(action)
            } else {
                form.valueText
            }
            form.copy(
                selectedActionId = action.id,
                actionQueryText = action.name,
                actionSuggestionsExpanded = false,
                valueText = nextValueText,
                fieldErrors = errs,
                submitError = null
            )
        }
    }

    fun onClearSelectedAction() {
        updateForm { form ->
            if (form.editingEntry != null) return@updateForm form
            val errs = form.fieldErrors.toMutableMap().apply { remove("action") }
            form.copy(
                selectedActionId = null,
                actionQueryText = "",
                actionSuggestionsExpanded = true,
                valueText = if (!form.valueManuallyEdited) "" else form.valueText,
                fieldErrors = errs
            )
        }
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
                val validSelectedId = form.selectedActionId?.takeIf { id -> cached.any { it.id == id } }
                val selectedAction = cached.firstOrNull { it.id == validSelectedId }
                form.copy(
                    selectedActionId = validSelectedId,
                    actionQueryText = selectedAction?.name ?: if (validSelectedId == null && form.selectedActionId != null) "" else form.actionQueryText,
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
                        val sorted = actions.sortedBy { it.name.lowercase(Locale.getDefault()) }
                        actionsCache[spaceId] = sorted
                        publishActionsToTimelineState()
                        updateFormIfSpaceMatches(spaceId) { form ->
                            val validSelectedId = form.selectedActionId?.takeIf { id -> sorted.any { it.id == id } }
                            form.copy(
                                selectedActionId = validSelectedId,
                                actionsState = ActionsLoadState.Loaded(sorted)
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

        // Enforce that free text alone cannot be submitted as an Action ID
        val effectiveActionId = if (current.editingEntry != null) {
            current.selectedActionId
        } else {
            val loaded = (current.actionsState as? ActionsLoadState.Loaded)?.actions.orEmpty()
            current.selectedActionId?.takeIf { id -> loaded.any { it.id == id } }
        }

        val validation = EntryValidator.validateCreateOrEdit(
            spaceId = current.selectedSpaceId,
            actionId = effectiveActionId,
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
                val targetStep = earliestInvalidStep(validation.errors)
                _sheetState.value = EntrySheetState.Form(
                    current.copy(
                        currentStep = targetStep,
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
                                if (existing == null) {
                                    spacePresentationStore.saveLastUsedSpaceId(
                                        currentAccountKey(),
                                        input.spaceId
                                    )
                                }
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
                                val nowMs = clockNowMillis()
                                if (minInv <= nowMs && maxInv >= nowMs) {
                                    recordsAtNow = emptyList()
                                }
                                completedSearchRangeKey = null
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
                        if (recordsAtNow.any { it.spaceEntry.entry.id == entryId }) {
                            recordsAtNow = recordsAtNow.filterNot { it.spaceEntry.entry.id == entryId }
                        }
                        completedSearchRangeKey = null
                        val zoneId = zoneProvider()
                        _searchState.update { st ->
                            val remaining = st.recordsInRange.filterNot { it.spaceEntry.entry.id == entryId }
                            val (sMs, eMs) = EntrySearchEngine.rangeBoundsMs(st.startDate, st.endDate, zoneId)
                            st.copy(
                                recordsInRange = remaining,
                                results = EntrySearchEngine.search(remaining, st.query, sMs, eMs)
                            )
                        }
                        _sheetState.value = EntrySheetState.Closed
                        if (current.returnToSearchOnDismiss) {
                            reopenSearchPreservingState()
                        }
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

    // ---- Create-and-return & Action Manager Flows ----

    fun openCreateActionFromEntryForm(prefilledName: String) {
        val draft = (_sheetState.value as? EntrySheetState.Form)?.form ?: return
        if (draft.isSubmitting) return
        val trimmed = prefilledName.trim()
        val initialSpaceId = draft.selectedSpaceId ?: _timelineState.value.spaces.firstOrNull()?.id
        val loadedForSpace = initialSpaceId?.let { actionsCache[it] }
        _sheetState.value = EntrySheetState.Closed
        _actionManagerState.value = ActionManagerState.Open(
            selectedSpaceId = initialSpaceId,
            actionsState = if (loadedForSpace != null) {
                ActionsLoadState.Loaded(loadedForSpace)
            } else {
                ActionsLoadState.Idle
            },
            subScreen = ActionManagerSubScreen.Form(
                ActionFormState(
                    editingAction = null,
                    selectedSpaceId = initialSpaceId,
                    nameText = trimmed,
                    returnToEntryDraft = draft
                )
            )
        )
    }

    fun openActionManager(initialSpaceId: String? = null) {
        val spaces = _timelineState.value.spaces
        val chosenSpaceId = initialSpaceId
            ?.takeIf { id -> spaces.any { it.id == id } }
            ?: spaces.firstOrNull()?.id

        _actionManagerState.value = ActionManagerState.Open(
            selectedSpaceId = chosenSpaceId,
            searchQuery = "",
            actionsState = if (chosenSpaceId == null) ActionsLoadState.Idle else ActionsLoadState.Loading,
            subScreen = ActionManagerSubScreen.List
        )
        if (chosenSpaceId != null) {
            loadActionsForManager(chosenSpaceId, forceReload = false)
        }
    }

    fun closeActionManager() {
        val current = _actionManagerState.value as? ActionManagerState.Open ?: return
        val sub = current.subScreen
        if (sub is ActionManagerSubScreen.Form && sub.form.isSubmitting) return
        if (sub is ActionManagerSubScreen.Detail && sub.isDeleting) return

        managerActionsLoadJob?.cancel()
        val returnDraft = (sub as? ActionManagerSubScreen.Form)?.form?.returnToEntryDraft
        _actionManagerState.value = ActionManagerState.Closed
        if (returnDraft != null) {
            _sheetState.value = EntrySheetState.Form(returnDraft)
        }
    }

    fun selectActionManagerSpace(spaceId: String) {
        val current = _actionManagerState.value as? ActionManagerState.Open ?: return
        if (current.selectedSpaceId == spaceId) return
        _actionManagerState.value = current.copy(
            selectedSpaceId = spaceId,
            searchQuery = "",
            subScreen = ActionManagerSubScreen.List
        )
        loadActionsForManager(spaceId, forceReload = false)
    }

    fun retryActionManagerLoad() {
        val current = _actionManagerState.value as? ActionManagerState.Open ?: return
        val spaceId = current.selectedSpaceId ?: return
        actionsCache.remove(spaceId)
        loadActionsForManager(spaceId, forceReload = true)
    }

    fun updateActionManagerSearch(query: String) {
        val current = _actionManagerState.value as? ActionManagerState.Open ?: return
        _actionManagerState.value = current.copy(searchQuery = query)
    }

    fun openActionDetail(action: ActionItem) {
        val current = _actionManagerState.value as? ActionManagerState.Open ?: return
        _actionManagerState.value = current.copy(
            subScreen = ActionManagerSubScreen.Detail(action = action)
        )
    }

    fun backToActionManagerList() {
        val current = _actionManagerState.value as? ActionManagerState.Open ?: return
        val sub = current.subScreen
        if (sub is ActionManagerSubScreen.Form && sub.form.isSubmitting) return
        if (sub is ActionManagerSubScreen.Detail && sub.isDeleting) return

        val returnDraft = (sub as? ActionManagerSubScreen.Form)?.form?.returnToEntryDraft
        if (returnDraft != null) {
            _actionManagerState.value = ActionManagerState.Closed
            _sheetState.value = EntrySheetState.Form(returnDraft)
            return
        }

        _actionManagerState.value = current.copy(subScreen = ActionManagerSubScreen.List)
    }

    fun openActionCreateForm(spaceId: String? = null) {
        val current = _actionManagerState.value as? ActionManagerState.Open ?: return
        val targetSpaceId = spaceId
            ?: current.selectedSpaceId
            ?: _timelineState.value.spaces.firstOrNull()?.id
        _actionManagerState.value = current.copy(
            subScreen = ActionManagerSubScreen.Form(
                ActionFormState(
                    editingAction = null,
                    selectedSpaceId = targetSpaceId
                )
            )
        )
    }

    fun openActionEditForm(action: ActionItem) {
        val current = _actionManagerState.value as? ActionManagerState.Open ?: return
        val extractedHex = ActionColorHelper.extractColorHex(action.metadata).orEmpty()
        val additionalMeta = ActionColorHelper.stripColorKey(action.metadata)
        val additionalMetaText = if (additionalMeta.isEmpty()) "" else additionalMeta.toString()
        val hasAdvancedContent = action.action_md.isNotBlank() || additionalMeta.isNotEmpty()

        _actionManagerState.value = current.copy(
            subScreen = ActionManagerSubScreen.Form(
                ActionFormState(
                    editingAction = action,
                    selectedSpaceId = action.space_id,
                    nameText = action.name,
                    unitText = action.unit.orEmpty(),
                    colorHexInput = extractedHex,
                    colorTouched = false,
                    actionMdText = action.action_md,
                    additionalMetadataText = additionalMetaText,
                    advancedExpanded = hasAdvancedContent
                )
            )
        )
    }

    fun updateActionForm(transform: (ActionFormState) -> ActionFormState) {
        val current = _actionManagerState.value as? ActionManagerState.Open ?: return
        val sub = current.subScreen as? ActionManagerSubScreen.Form ?: return
        if (sub.form.isSubmitting) return
        _actionManagerState.value = current.copy(
            subScreen = ActionManagerSubScreen.Form(transform(sub.form))
        )
    }

    fun submitActionForm() {
        val current = _actionManagerState.value as? ActionManagerState.Open ?: return
        val sub = current.subScreen as? ActionManagerSubScreen.Form ?: return
        val form = sub.form
        if (form.isSubmitting) return

        val existing = form.editingAction
        val validation = ActionValidator.validateActionForm(
            spaceId = existing?.space_id ?: form.selectedSpaceId,
            nameText = form.nameText,
            unitText = form.unitText,
            colorHexInput = form.colorHexInput,
            colorTouched = form.colorTouched,
            existingRawColorElement = existing?.metadata?.get("color"),
            actionMdText = form.actionMdText,
            additionalMetadataText = form.additionalMetadataText
        )

        when (validation) {
            is ValidationResult.Invalid -> {
                val expandAdv = form.advancedExpanded ||
                    validation.errors.containsKey("action_md") ||
                    validation.errors.containsKey("metadata")
                _actionManagerState.value = current.copy(
                    subScreen = ActionManagerSubScreen.Form(
                        form.copy(
                            fieldErrors = validation.errors,
                            advancedExpanded = expandAdv,
                            submitError = null
                        )
                    )
                )
                return
            }

            is ValidationResult.Valid -> {
                val input = validation.value
                _actionManagerState.value = current.copy(
                    subScreen = ActionManagerSubScreen.Form(
                        form.copy(
                            fieldErrors = emptyMap(),
                            submitError = null,
                            isSubmitting = true
                        )
                    )
                )

                viewModelScope.launch {
                    try {
                        val outcome = if (existing == null) {
                            repository.createAction(ActionValidator.buildCreatePayload(input))
                        } else {
                            repository.updateAction(ActionValidator.buildUpdatePayload(existing, input))
                        }

                        when (outcome) {
                            is WriteOutcome.Success -> {
                                val saved = outcome.value
                                val oldList = actionsCache[saved.space_id].orEmpty()
                                val updatedList = if (existing == null) {
                                    (oldList.filterNot { it.id == saved.id } + saved)
                                        .sortedBy { it.name.lowercase(Locale.getDefault()) }
                                } else {
                                    oldList.map { if (it.id == saved.id) saved else it }
                                        .sortedBy { it.name.lowercase(Locale.getDefault()) }
                                }
                                actionsCache[saved.space_id] = updatedList
                                publishActionsToTimelineState()
                                saveCoordinator.notifySpacesOrActionsMutated()

                                val returnDraft = form.returnToEntryDraft
                                if (existing == null && returnDraft != null) {
                                    _actionManagerState.value = ActionManagerState.Closed
                                    val errs = returnDraft.fieldErrors.toMutableMap().apply {
                                        remove("space")
                                        remove("action")
                                        if (!returnDraft.valueManuallyEdited) remove("value")
                                    }
                                    val nextValueText = if (!returnDraft.valueManuallyEdited) {
                                        ActionValueDefaults.defaultValueTextForAction(saved)
                                    } else {
                                        returnDraft.valueText
                                    }
                                    _sheetState.value = EntrySheetState.Form(
                                        returnDraft.copy(
                                            selectedSpaceId = saved.space_id,
                                            selectedActionId = saved.id,
                                            actionQueryText = saved.name,
                                            actionSuggestionsExpanded = false,
                                            valueText = nextValueText,
                                            actionsState = ActionsLoadState.Loaded(updatedList),
                                            fieldErrors = errs,
                                            submitError = null
                                        )
                                    )
                                } else {
                                    val latestMgr = (_actionManagerState.value as? ActionManagerState.Open) ?: current
                                    _actionManagerState.value = latestMgr.copy(
                                        selectedSpaceId = saved.space_id,
                                        actionsState = ActionsLoadState.Loaded(updatedList),
                                        subScreen = ActionManagerSubScreen.Detail(action = saved)
                                    )
                                }
                            }

                            is WriteOutcome.UncertainTimeout -> {
                                val latestMgr = (_actionManagerState.value as? ActionManagerState.Open) ?: current
                                _actionManagerState.value = latestMgr.copy(
                                    subScreen = ActionManagerSubScreen.Form(
                                        form.copy(
                                            isSubmitting = false,
                                            submitError = outcome.message
                                        )
                                    )
                                )
                            }

                            is WriteOutcome.Error -> {
                                val latestMgr = (_actionManagerState.value as? ActionManagerState.Open) ?: current
                                val inlineErrors = classifyActionServerErrors(outcome.message, existing != null)
                                _actionManagerState.value = latestMgr.copy(
                                    subScreen = ActionManagerSubScreen.Form(
                                        form.copy(
                                            isSubmitting = false,
                                            fieldErrors = inlineErrors,
                                            submitError = outcome.message
                                        )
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

    private fun classifyActionServerErrors(message: String, isEdit: Boolean): Map<String, String> {
        val lower = message.lowercase(Locale.US)
        val map = linkedMapOf<String, String>()
        if (isEdit && lower.contains("unit") && (lower.contains("entries") || lower.contains("modify") || lower.contains("already"))) {
            map["unit"] = "Unit cannot be changed because entries already exist for this action. Revert the unit to save your other edits."
        }
        if (lower.contains("duplicate") || lower.contains("unique") || lower.contains("already exists")) {
            map["name"] = "An action with this name already exists in this space."
        }
        return map
    }

    fun deleteActionConfirmed(actionId: String) {
        val current = _actionManagerState.value as? ActionManagerState.Open ?: return
        val detail = current.subScreen as? ActionManagerSubScreen.Detail ?: return
        if (detail.action.id != actionId || detail.isDeleting) return

        _actionManagerState.value = current.copy(
            subScreen = detail.copy(isDeleting = true, deleteError = null)
        )

        viewModelScope.launch {
            try {
                when (val outcome = repository.deleteAction(actionId)) {
                    is WriteOutcome.Success -> {
                        val spaceId = detail.action.space_id
                        val remaining = actionsCache[spaceId].orEmpty().filterNot { it.id == actionId }
                        actionsCache[spaceId] = remaining
                        publishActionsToTimelineState()
                        saveCoordinator.notifySpacesOrActionsMutated()

                        val latestMgr = (_actionManagerState.value as? ActionManagerState.Open) ?: current
                        _actionManagerState.value = latestMgr.copy(
                            actionsState = if (latestMgr.selectedSpaceId == spaceId) {
                                ActionsLoadState.Loaded(remaining)
                            } else {
                                latestMgr.actionsState
                            },
                            subScreen = ActionManagerSubScreen.List
                        )
                        _timelineState.update {
                            it.copy(noticeMessage = "Deleted action \"${detail.action.name}\".")
                        }
                    }

                    is WriteOutcome.UncertainTimeout -> {
                        val latestMgr = (_actionManagerState.value as? ActionManagerState.Open) ?: current
                        _actionManagerState.value = latestMgr.copy(
                            subScreen = detail.copy(
                                isDeleting = false,
                                deleteError = outcome.message
                            )
                        )
                    }

                    is WriteOutcome.Error -> {
                        val latestMgr = (_actionManagerState.value as? ActionManagerState.Open) ?: current
                        _actionManagerState.value = latestMgr.copy(
                            subScreen = detail.copy(
                                isDeleting = false,
                                deleteError = outcome.message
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

    private fun loadActionsForManager(spaceId: String, forceReload: Boolean) {
        managerActionsLoadJob?.cancel()
        val cached = if (!forceReload) actionsCache[spaceId] else null
        if (cached != null) {
            val current = _actionManagerState.value as? ActionManagerState.Open ?: return
            if (current.selectedSpaceId == spaceId) {
                _actionManagerState.value = current.copy(actionsState = ActionsLoadState.Loaded(cached))
            }
            return
        }

        val current = _actionManagerState.value as? ActionManagerState.Open ?: return
        if (current.selectedSpaceId == spaceId) {
            _actionManagerState.value = current.copy(actionsState = ActionsLoadState.Loading)
        }

        managerActionsLoadJob = viewModelScope.launch {
            try {
                val result = repository.loadActions(spaceId)
                val latest = _actionManagerState.value as? ActionManagerState.Open ?: return@launch
                if (latest.selectedSpaceId != spaceId) return@launch

                result.fold(
                    onSuccess = { list ->
                        val sorted = list.sortedBy { it.name.lowercase(Locale.getDefault()) }
                        actionsCache[spaceId] = sorted
                        publishActionsToTimelineState()
                        _actionManagerState.value = latest.copy(
                            actionsState = ActionsLoadState.Loaded(sorted)
                        )
                    },
                    onFailure = { err ->
                        _actionManagerState.value = latest.copy(
                            actionsState = ActionsLoadState.Error(
                                err.message ?: "Failed to load actions for this space."
                            )
                        )
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthExpiredException) {
                handleSessionExpired(e.message)
            }
        }
    }

    // ---- Space Manager Flows ----

    fun openSpaceManager(initialDialog: SpaceDialogState = SpaceDialogState.None) {
        _spaceManagerState.value = SpaceManagerState.Open(
            isLoadingSpaces = true,
            loadError = null,
            subScreen = SpaceManagerSubScreen.List,
            dialog = initialDialog
        )
        refreshSpacesInManager()
    }

    fun closeSpaceManager() {
        val current = _spaceManagerState.value as? SpaceManagerState.Open ?: return
        val sub = current.subScreen
        if (sub is SpaceManagerSubScreen.Edit && sub.isSubmitting) return
        if (sub is SpaceManagerSubScreen.Detail && sub.isLeaving) return
        val dlg = current.dialog
        if (dlg is SpaceDialogState.Create && dlg.isSubmitting) return
        if (dlg is SpaceDialogState.Join && dlg.isSubmitting) return

        spaceDetailLoadJob?.cancel()
        _spaceManagerState.value = SpaceManagerState.Closed
    }

    fun refreshSpacesInManager() {
        val current = _spaceManagerState.value as? SpaceManagerState.Open ?: return
        _spaceManagerState.value = current.copy(isLoadingSpaces = true, loadError = null)
        viewModelScope.launch {
            try {
                val result = repository.listSpaces()
                result.fold(
                    onSuccess = { spaces ->
                        val spaceColors = SpaceColorHelper.buildColorMap(spaces)
                        _timelineState.update { st ->
                            val dayLoaded = isDayFullyLoaded(st.activeDate, st.zoneId)
                            val (prevSum, curSum, nextSum) = computeAdjacentSummariesMemoized(
                                activeDate = st.activeDate,
                                zoneId = st.zoneId,
                                records = st.records,
                                spaceModes = st.spaceModes,
                                spaceColorsById = spaceColors,
                                activeIsLoading = st.isLoading || !dayLoaded,
                                hasError = st.errorMessage != null
                            )
                            st.copy(
                                spaces = spaces,
                                spaceColorsById = spaceColors,
                                dailySummary = curSum,
                                prevDaySummary = prevSum,
                                nextDaySummary = nextSum,
                                hasNoSpaces = spaces.isEmpty()
                            )
                        }
                        val latest = _spaceManagerState.value as? SpaceManagerState.Open ?: return@launch
                        _spaceManagerState.value = latest.copy(
                            isLoadingSpaces = false,
                            loadError = null
                        )
                    },
                    onFailure = { err ->
                        val latest = _spaceManagerState.value as? SpaceManagerState.Open ?: return@launch
                        _spaceManagerState.value = latest.copy(
                            isLoadingSpaces = false,
                            loadError = err.message ?: "Unable to load spaces."
                        )
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthExpiredException) {
                handleSessionExpired(e.message)
            }
        }
    }

    fun openSpaceDetail(space: Space) {
        val current = _spaceManagerState.value as? SpaceManagerState.Open ?: return
        _spaceManagerState.value = current.copy(
            subScreen = SpaceManagerSubScreen.Detail(
                space = space,
                isLoadingDetail = true,
                membersState = SpaceMembersLoadState.Loading
            )
        )
        loadSpaceDetailAndMembers(space.id)
    }

    fun retrySpaceDetailLoad() {
        val current = _spaceManagerState.value as? SpaceManagerState.Open ?: return
        val detail = current.subScreen as? SpaceManagerSubScreen.Detail ?: return
        _spaceManagerState.value = current.copy(
            subScreen = detail.copy(
                isLoadingDetail = true,
                detailError = null,
                membersState = SpaceMembersLoadState.Loading
            )
        )
        loadSpaceDetailAndMembers(detail.space.id)
    }

    private fun loadSpaceDetailAndMembers(spaceId: String) {
        spaceDetailLoadJob?.cancel()
        spaceDetailLoadJob = viewModelScope.launch {
            try {
                coroutineScope {
                    val spaceDeferred = async { repository.getSpace(spaceId) }
                    val membersDeferred = async { repository.listMembers(spaceId) }
                    val spaceRes = spaceDeferred.await()
                    val membersRes = membersDeferred.await()

                    val latest = _spaceManagerState.value as? SpaceManagerState.Open ?: return@coroutineScope
                    val detail = latest.subScreen as? SpaceManagerSubScreen.Detail ?: return@coroutineScope
                    if (detail.space.id != spaceId) return@coroutineScope

                    val updatedSpace = spaceRes.getOrNull() ?: detail.space
                    val detailErr = spaceRes.exceptionOrNull()?.message
                    val membersState = membersRes.fold(
                        onSuccess = { SpaceMembersLoadState.Loaded(it) },
                        onFailure = { SpaceMembersLoadState.Error(it.message ?: "Failed to load members.") }
                    )

                    if (spaceRes.isSuccess) {
                        _timelineState.update { st ->
                            val updatedSpaces = st.spaces.map { if (it.id == updatedSpace.id) updatedSpace else it }
                            val updatedSpaceColors = SpaceColorHelper.buildColorMap(updatedSpaces)
                            val dayLoaded = isDayFullyLoaded(st.activeDate, st.zoneId)
                            val (prevSum, curSum, nextSum) = computeAdjacentSummariesMemoized(
                                activeDate = st.activeDate,
                                zoneId = st.zoneId,
                                records = st.records,
                                spaceModes = st.spaceModes,
                                spaceColorsById = updatedSpaceColors,
                                activeIsLoading = st.isLoading || !dayLoaded,
                                hasError = st.errorMessage != null
                            )
                            st.copy(
                                spaces = updatedSpaces,
                                spaceColorsById = updatedSpaceColors,
                                dailySummary = curSum,
                                prevDaySummary = prevSum,
                                nextDaySummary = nextSum
                            )
                        }
                    }

                    _spaceManagerState.value = latest.copy(
                        subScreen = detail.copy(
                            space = updatedSpace,
                            isLoadingDetail = false,
                            detailError = detailErr,
                            membersState = membersState
                        )
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthExpiredException) {
                handleSessionExpired(e.message)
            }
        }
    }

    fun backToSpaceList() {
        val current = _spaceManagerState.value as? SpaceManagerState.Open ?: return
        val sub = current.subScreen
        if (sub is SpaceManagerSubScreen.Edit && sub.isSubmitting) return
        if (sub is SpaceManagerSubScreen.Detail && sub.isLeaving) return
        spaceDetailLoadJob?.cancel()
        _spaceManagerState.value = current.copy(subScreen = SpaceManagerSubScreen.List)
    }

    fun openCreateSpaceDialog() {
        val current = _spaceManagerState.value as? SpaceManagerState.Open ?: return
        _spaceManagerState.value = current.copy(dialog = SpaceDialogState.Create())
    }

    fun openJoinSpaceDialog() {
        val current = _spaceManagerState.value as? SpaceManagerState.Open ?: return
        _spaceManagerState.value = current.copy(dialog = SpaceDialogState.Join())
    }

    fun dismissSpaceDialog() {
        val current = _spaceManagerState.value as? SpaceManagerState.Open ?: return
        val dlg = current.dialog
        if (dlg is SpaceDialogState.Create && dlg.isSubmitting) return
        if (dlg is SpaceDialogState.Join && dlg.isSubmitting) return
        _spaceManagerState.value = current.copy(dialog = SpaceDialogState.None)
    }

    fun updateCreateSpaceName(name: String) {
        val current = _spaceManagerState.value as? SpaceManagerState.Open ?: return
        val dlg = current.dialog as? SpaceDialogState.Create ?: return
        if (dlg.isSubmitting) return
        _spaceManagerState.value = current.copy(dialog = dlg.copy(nameText = name, error = null))
    }

    fun submitCreateSpace() {
        val current = _spaceManagerState.value as? SpaceManagerState.Open ?: return
        val dlg = current.dialog as? SpaceDialogState.Create ?: return
        if (dlg.isSubmitting) return

        val nameErr = SpaceValidator.validateName(dlg.nameText)
        if (nameErr != null) {
            _spaceManagerState.value = current.copy(dialog = dlg.copy(error = nameErr))
            return
        }

        _spaceManagerState.value = current.copy(dialog = dlg.copy(isSubmitting = true, error = null))
        viewModelScope.launch {
            try {
                when (val outcome = repository.createSpace(dlg.nameText)) {
                    is WriteOutcome.Success -> {
                        val created = outcome.value
                        val refreshedSpaces = repository.listSpaces().getOrElse {
                            (_timelineState.value.spaces + created).distinctBy { it.id }
                        }
                        _timelineState.update {
                            it.copy(
                                spaces = refreshedSpaces,
                                hasNoSpaces = refreshedSpaces.isEmpty(),
                                noticeMessage = "Created space \"${created.name}\"."
                            )
                        }
                        refreshTimeline(refreshSpaces = true)
                        saveCoordinator.notifySpacesOrActionsMutated()
                        val latest = _spaceManagerState.value as? SpaceManagerState.Open ?: return@launch
                        _spaceManagerState.value = latest.copy(
                            dialog = SpaceDialogState.None,
                            subScreen = SpaceManagerSubScreen.Detail(
                                space = created,
                                isLoadingDetail = true,
                                membersState = SpaceMembersLoadState.Loading
                            )
                        )
                        loadSpaceDetailAndMembers(created.id)
                    }

                    is WriteOutcome.UncertainTimeout -> {
                        val latest = _spaceManagerState.value as? SpaceManagerState.Open ?: return@launch
                        _spaceManagerState.value = latest.copy(
                            dialog = dlg.copy(isSubmitting = false, error = outcome.message)
                        )
                    }

                    is WriteOutcome.Error -> {
                        val latest = _spaceManagerState.value as? SpaceManagerState.Open ?: return@launch
                        _spaceManagerState.value = latest.copy(
                            dialog = dlg.copy(isSubmitting = false, error = outcome.message)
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

    fun updateJoinInviteCode(code: String) {
        val current = _spaceManagerState.value as? SpaceManagerState.Open ?: return
        val dlg = current.dialog as? SpaceDialogState.Join ?: return
        if (dlg.isSubmitting) return
        _spaceManagerState.value = current.copy(dialog = dlg.copy(inviteCodeText = code, error = null))
    }

    fun submitJoinSpace() {
        val current = _spaceManagerState.value as? SpaceManagerState.Open ?: return
        val dlg = current.dialog as? SpaceDialogState.Join ?: return
        if (dlg.isSubmitting) return

        val codeErr = SpaceValidator.validateInviteCode(dlg.inviteCodeText)
        if (codeErr != null) {
            _spaceManagerState.value = current.copy(dialog = dlg.copy(error = codeErr))
            return
        }

        _spaceManagerState.value = current.copy(dialog = dlg.copy(isSubmitting = true, error = null))
        viewModelScope.launch {
            try {
                when (val outcome = repository.joinSpace(dlg.inviteCodeText)) {
                    is WriteOutcome.Success -> {
                        val joined = outcome.value
                        val refreshedSpaces = repository.listSpaces().getOrElse {
                            (_timelineState.value.spaces + joined).distinctBy { it.id }
                        }
                        _timelineState.update {
                            it.copy(
                                spaces = refreshedSpaces,
                                hasNoSpaces = refreshedSpaces.isEmpty(),
                                noticeMessage = "Joined space \"${joined.name}\"."
                            )
                        }
                        refreshTimeline(refreshSpaces = true)
                        saveCoordinator.notifySpacesOrActionsMutated()
                        val latest = _spaceManagerState.value as? SpaceManagerState.Open ?: return@launch
                        _spaceManagerState.value = latest.copy(
                            dialog = SpaceDialogState.None,
                            subScreen = SpaceManagerSubScreen.Detail(
                                space = joined,
                                isLoadingDetail = true,
                                membersState = SpaceMembersLoadState.Loading
                            )
                        )
                        loadSpaceDetailAndMembers(joined.id)
                    }

                    is WriteOutcome.UncertainTimeout -> {
                        val latest = _spaceManagerState.value as? SpaceManagerState.Open ?: return@launch
                        _spaceManagerState.value = latest.copy(
                            dialog = dlg.copy(isSubmitting = false, error = outcome.message)
                        )
                    }

                    is WriteOutcome.Error -> {
                        val latest = _spaceManagerState.value as? SpaceManagerState.Open ?: return@launch
                        _spaceManagerState.value = latest.copy(
                            dialog = dlg.copy(isSubmitting = false, error = outcome.message)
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

    fun openEditSpaceForm(space: Space) {
        val current = _spaceManagerState.value as? SpaceManagerState.Open ?: return
        val palette = SpaceColorHelper.extractPalette(space.metadata)
        _spaceManagerState.value = current.copy(
            subScreen = SpaceManagerSubScreen.Edit(
                space = space,
                nameText = space.name,
                spaceMdText = space.space_md,
                primaryColorHex = palette.primaryHex.orEmpty(),
                prospectColorHex = palette.prospectHex.orEmpty(),
                retrospectColorHex = palette.retrospectHex.orEmpty(),
                initialPrimaryHex = palette.primaryHex,
                initialProspectHex = palette.prospectHex,
                initialRetrospectHex = palette.retrospectHex
            )
        )
    }

    fun updateEditSpaceForm(transform: (SpaceManagerSubScreen.Edit) -> SpaceManagerSubScreen.Edit) {
        val current = _spaceManagerState.value as? SpaceManagerState.Open ?: return
        val edit = current.subScreen as? SpaceManagerSubScreen.Edit ?: return
        if (edit.isSubmitting) return
        _spaceManagerState.value = current.copy(subScreen = transform(edit))
    }

    fun cancelEditSpace() {
        val current = _spaceManagerState.value as? SpaceManagerState.Open ?: return
        val edit = current.subScreen as? SpaceManagerSubScreen.Edit ?: return
        if (edit.isSubmitting) return
        openSpaceDetail(edit.space)
    }

    fun submitEditSpace() {
        val current = _spaceManagerState.value as? SpaceManagerState.Open ?: return
        val edit = current.subScreen as? SpaceManagerSubScreen.Edit ?: return
        if (edit.isSubmitting) return

        val errors = linkedMapOf<String, String>()
        SpaceValidator.validateName(edit.nameText)?.let { errors["name"] = it }
        SpaceValidator.validateSpaceMd(edit.spaceMdText)?.let { errors["space_md"] = it }

        fun validateSlot(raw: String, key: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val normalized = ActionColorHelper.normalizeHexInput(trimmed)
            if (normalized == null) {
                errors[key] = "Enter a 6-digit hex color like #64A8FF."
            }
            return normalized
        }

        val primaryNorm = validateSlot(edit.primaryColorHex, "primary_color")
        val prospectNorm = validateSlot(edit.prospectColorHex, "prospect_color")
        val retrospectNorm = validateSlot(edit.retrospectColorHex, "retrospect_color")

        if (errors.isNotEmpty()) {
            _spaceManagerState.value = current.copy(
                subScreen = edit.copy(fieldErrors = errors, submitError = null)
            )
            return
        }

        val colorChanges = linkedMapOf<SpaceColorSlot, String?>()
        if (primaryNorm != edit.initialPrimaryHex) colorChanges[SpaceColorSlot.PRIMARY] = primaryNorm
        if (prospectNorm != edit.initialProspectHex) colorChanges[SpaceColorSlot.PROSPECT] = prospectNorm
        if (retrospectNorm != edit.initialRetrospectHex) colorChanges[SpaceColorSlot.RETROSPECT] = retrospectNorm

        _spaceManagerState.value = current.copy(
            subScreen = edit.copy(fieldErrors = emptyMap(), submitError = null, isSubmitting = true)
        )

        viewModelScope.launch {
            try {
                when (
                    val outcome = repository.updateSpace(
                        spaceId = edit.space.id,
                        name = edit.nameText.trim(),
                        spaceMd = edit.spaceMdText,
                        colorChanges = colorChanges
                    )
                ) {
                    is WriteOutcome.Success -> {
                        val updated = outcome.value
                        saveCoordinator.notifySpacesOrActionsMutated()
                        val vp = _viewportState.value
                        val updatedSnap = repository.currentSnapshot(vp.topTimeMs, vp.visibleEndTimeMs())
                        if (updatedSnap != null) {
                            applySnapshot(updatedSnap, forceRefreshActions = false)
                        } else {
                            _timelineState.update { st ->
                                val updatedSpaces = st.spaces.map { if (it.id == updated.id) updated else it }
                                val updatedColors = SpaceColorHelper.buildColorMap(updatedSpaces)
                                val dayLoaded = isDayFullyLoaded(st.activeDate, st.zoneId)
                                val (prevSum, curSum, nextSum) = computeAdjacentSummariesMemoized(
                                    activeDate = st.activeDate,
                                    zoneId = st.zoneId,
                                    records = st.records,
                                    spaceModes = st.spaceModes,
                                    spaceColorsById = updatedColors,
                                    activeIsLoading = st.isLoading || !dayLoaded,
                                    hasError = st.errorMessage != null
                                )
                                st.copy(
                                    spaces = updatedSpaces,
                                    spaceColorsById = updatedColors,
                                    dailySummary = curSum,
                                    prevDaySummary = prevSum,
                                    nextDaySummary = nextSum
                                )
                            }
                        }

                        val latest = _spaceManagerState.value as? SpaceManagerState.Open ?: return@launch
                        _spaceManagerState.value = latest.copy(
                            subScreen = SpaceManagerSubScreen.Detail(
                                space = updated,
                                isLoadingDetail = true,
                                membersState = SpaceMembersLoadState.Loading
                            )
                        )
                        loadSpaceDetailAndMembers(updated.id)
                    }

                    is WriteOutcome.UncertainTimeout -> {
                        val latest = _spaceManagerState.value as? SpaceManagerState.Open ?: return@launch
                        _spaceManagerState.value = latest.copy(
                            subScreen = edit.copy(isSubmitting = false, submitError = outcome.message)
                        )
                    }

                    is WriteOutcome.Error -> {
                        val latest = _spaceManagerState.value as? SpaceManagerState.Open ?: return@launch
                        _spaceManagerState.value = latest.copy(
                            subScreen = edit.copy(isSubmitting = false, submitError = outcome.message)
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

    fun leaveSpaceConfirmed(spaceId: String) {
        val current = _spaceManagerState.value as? SpaceManagerState.Open ?: return
        val detail = current.subScreen as? SpaceManagerSubScreen.Detail ?: return
        if (detail.space.id != spaceId || detail.isLeaving) return

        _spaceManagerState.value = current.copy(
            subScreen = detail.copy(isLeaving = true, leaveError = null)
        )

        viewModelScope.launch {
            try {
                when (val outcome = repository.leaveSpace(spaceId)) {
                    is WriteOutcome.Success -> {
                        actionsCache.remove(spaceId)
                        publishActionsToTimelineState()
                        val remainingSpaces = repository.listSpaces().getOrElse {
                            _timelineState.value.spaces.filterNot { it.id == spaceId }
                        }
                        _timelineState.update {
                            it.copy(
                                spaces = remainingSpaces,
                                hasNoSpaces = remainingSpaces.isEmpty(),
                                noticeMessage = "Left \"${detail.space.name}\"."
                            )
                        }
                        refreshTimeline(refreshSpaces = true)
                        saveCoordinator.notifySpacesOrActionsMutated()
                        val latest = _spaceManagerState.value as? SpaceManagerState.Open ?: return@launch
                        _spaceManagerState.value = latest.copy(subScreen = SpaceManagerSubScreen.List)
                    }

                    is WriteOutcome.UncertainTimeout -> {
                        val latest = _spaceManagerState.value as? SpaceManagerState.Open ?: return@launch
                        _spaceManagerState.value = latest.copy(
                            subScreen = detail.copy(isLeaving = false, leaveError = outcome.message)
                        )
                    }

                    is WriteOutcome.Error -> {
                        val latest = _spaceManagerState.value as? SpaceManagerState.Open ?: return@launch
                        _spaceManagerState.value = latest.copy(
                            subScreen = detail.copy(isLeaving = false, leaveError = outcome.message)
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
        batchActionsJob?.cancel()
        managerActionsLoadJob?.cancel()
        spaceDetailLoadJob?.cancel()
        searchLoadJob?.cancel()
        oauthManager.signOut()
        viewModelScope.launch { clearTimelineMemory() }
        _authState.value = AuthUiState.SignedOut
        saveCoordinator.syncAuthState(false, null)
        _authError.value = message ?: "Your session expired. Please sign in again."
    }

    private suspend fun clearTimelineMemory() {
        actionsCache.clear()
        repository.clearTimelineCache()
        lastLoadedStartChunk = null
        lastLoadedEndChunk = null
        activeLoadChunkRange = null
        lastDisplayBuildRecordsRef = null
        lastDisplayBuildModes = null
        lastBuiltDisplayItems = emptyList()
        lastSummaryZoneId = null
        lastSummaryRecordsRef = null
        lastSummaryIncludedSpaces = null
        lastSummaryColors = null
        cachedSummariesByDate.clear()
        completedSearchRangeKey = null
        pendingHighlightEntryId = null
        recordsAtNow = emptyList()
        hasLoadedNowWindow = false
        hasNowWindowError = false
        nowWindowCoveredUntilMs = Long.MIN_VALUE
        _isTrackerSheetOpen.value = false
        _carouselPageRequest.value = null
        _sheetState.value = EntrySheetState.Closed
        _actionManagerState.value = ActionManagerState.Closed
        _spaceManagerState.value = SpaceManagerState.Closed
        _searchState.value = EntrySearchUiState()
        _timelineState.value = TimelineUiState(zoneId = zoneProvider())
        syncIslandProspectSnapshot()
    }

    private fun earliestInvalidStep(errors: Map<String, String>): EntryFormStep {
        return when {
            errors.containsKey("space") || errors.containsKey("action") -> EntryFormStep.SPACE_ACTION
            errors.containsKey("time") -> EntryFormStep.TIME_MODE
            errors.containsKey("value") || errors.containsKey("label") -> EntryFormStep.VALUE_LABEL
            else -> EntryFormStep.NOTES_METADATA
        }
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
