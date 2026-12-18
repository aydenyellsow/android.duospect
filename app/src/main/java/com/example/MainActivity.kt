package com.example

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.tracker.AndroidActivitySignalSource
import com.example.tracker.ActivityTrackingService
import com.example.tracker.DuospectAppContainer
import com.example.ui.AuthUiState
import com.example.ui.DuospectViewModel
import com.example.ui.EntrySheetState
import com.example.ui.components.ActionManagerOverlay
import com.example.ui.components.ActivityTrackerSheet
import com.example.ui.components.EntryBottomSheets
import com.example.ui.components.SearchEntriesSheet
import com.example.ui.components.SpaceManagerOverlay
import com.example.ui.components.TimelineHeaderScrollState
import com.example.ui.screens.SignInScreen
import com.example.ui.screens.TimelineScreen
import com.example.ui.theme.DuospectTheme

class MainActivity : ComponentActivity() {

    private val viewModel: DuospectViewModel by viewModels {
        DuospectViewModelFactory(applicationContext)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)

        handleIncomingIntent(intent)

        setContent {
            DuospectTheme {
                val authState by viewModel.authState.collectAsStateWithLifecycle()
                val authError by viewModel.authError.collectAsStateWithLifecycle()
                val timelineState by viewModel.timelineState.collectAsStateWithLifecycle()
                val sheetState by viewModel.sheetState.collectAsStateWithLifecycle()
                val actionManagerState by viewModel.actionManagerState.collectAsStateWithLifecycle()
                val spaceManagerState by viewModel.spaceManagerState.collectAsStateWithLifecycle()
                val searchState by viewModel.searchState.collectAsStateWithLifecycle()

                when (val auth = authState) {
                    is AuthUiState.SignedOut, is AuthUiState.SigningIn -> {
                        SignInScreen(
                            isSigningIn = auth is AuthUiState.SigningIn,
                            errorMessage = authError,
                            onSignInClick = {
                                viewModel.startSignIn { uri -> launchOAuthBrowser(uri) }
                            },
                            onDismissError = viewModel::dismissAuthError
                        )
                    }

                    is AuthUiState.SignedIn -> {
                        val viewportState by viewModel.viewportState.collectAsStateWithLifecycle()
                        val trackerSnapshot by viewModel.trackerSnapshot.collectAsStateWithLifecycle()
                        val trackerSaveState by viewModel.trackerSaveState.collectAsStateWithLifecycle()
                        val islandState by viewModel.islandState.collectAsStateWithLifecycle()
                        val isTrackerSheetOpen by viewModel.isTrackerSheetOpen.collectAsStateWithLifecycle()
                        val currentUserId = auth.profile?.id ?: auth.userId
                        val formSpaceId = (sheetState as? EntrySheetState.Form)?.form?.selectedSpaceId
                        val headerScrollState = remember {
                            TimelineHeaderScrollState(
                                initialTopTimeMs = viewportState.topTimeMs,
                                initialSpanMs = viewportState.visibleDurationMs()
                            )
                        }

                        TimelineScreen(
                            state = timelineState,
                            viewportState = viewportState,
                            profile = auth.profile,
                            onViewportMeasured = viewModel::onViewportMeasured,
                            onViewportGestureUpdate = viewModel::onViewportGestureUpdate,
                            onActiveDateChanged = viewModel::onActiveDateChanged,
                            onJumpToDate = viewModel::jumpToDate,
                            onJumpToNow = viewModel::requestSmoothReturnToNow,
                            onZoomByFactor = viewModel::zoomByFactor,
                            onScrollByViewportFraction = viewModel::scrollByViewportFraction,
                            onRefresh = { viewModel.refreshTimeline(refreshSpaces = true) },
                            onNewEntryClick = viewModel::openNewEntrySheet,
                            onEmptyTimeClick = viewModel::openNewEntryAtTime,
                            onEntryClick = viewModel::openEntryDetail,
                            onSpaceBlockClick = viewModel::openSpaceBlockDetail,
                            onAmbiguousCandidatesClick = viewModel::openCandidatePicker,
                            onSetSpaceDisplayMode = viewModel::setSpaceDisplayMode,
                            onSignOut = viewModel::signOut,
                            onDismissNotice = viewModel::dismissNotice,
                            onOpenActionManager = { viewModel.openActionManager() },
                            onOpenSpaceManager = { viewModel.openSpaceManager() },
                            onSearchClick = viewModel::openEntrySearch,
                            islandState = islandState,
                            onSetIslandEnabled = { desired -> viewModel.setIslandEnabled(desired) },
                            onOpenOverlaySettings = {
                                try {
                                    startActivity(
                                        AndroidActivitySignalSource.createOverlaySettingsIntent(
                                            this@MainActivity
                                        )
                                    )
                                } catch (_: ActivityNotFoundException) {
                                }
                            },
                            onOpenUsageAccessSettings = {
                                try {
                                    startActivity(
                                        AndroidActivitySignalSource.createUsageAccessSettingsIntent(
                                            this@MainActivity
                                        )
                                    )
                                } catch (_: ActivityNotFoundException) {
                                }
                            },
                            onRecheckSpecialAccess = viewModel::recheckSpecialAccessPermissions,
                            headerScrollState = headerScrollState
                        )

                        if (isTrackerSheetOpen) {
                            ActivityTrackerSheet(
                                snapshot = trackerSnapshot,
                                saveState = trackerSaveState,
                                onDismiss = viewModel::closeTrackerSheet,
                                onStartTracking = { viewModel.startActivityTracking() },
                                onFinishSession = viewModel::finishActivitySession,
                                onSelectPendingRun = viewModel::selectTrackerPendingRun,
                                onSelectSaveSpace = viewModel::selectTrackerSaveSpace,
                                onSelectSaveAction = viewModel::selectTrackerSaveAction,
                                onSaveAsRetrospect = viewModel::savePendingRunAsRetrospect,
                                onRetryLoadSaveDestinations = viewModel::retryTrackerSaveDestinations,
                                onRetryLoadSaveActions = viewModel::retryTrackerSaveActions,
                                onOpenUsageAccessSettings = {
                                    try {
                                        startActivity(
                                            AndroidActivitySignalSource.createUsageAccessSettingsIntent(
                                                this@MainActivity
                                            )
                                        )
                                    } catch (_: ActivityNotFoundException) {
                                    }
                                },
                                onRecheckUsageAccess = viewModel::recheckSpecialAccessPermissions
                            )
                        }

                        EntryBottomSheets(
                            sheetState = sheetState,
                            spaces = timelineState.spaces,
                            spaceModes = timelineState.spaceModes,
                            actionColorsById = timelineState.actionColorsById,
                            recentUsageByActionId = viewModel.recentUsageByActionForSpace(formSpaceId),
                            currentUserId = currentUserId,
                            zoneId = timelineState.zoneId,
                            onDismiss = viewModel::closeSheet,
                            onCandidateSelected = viewModel::openEntryDetail,
                            onShowOnTimeline = viewModel::showEntryOnTimeline,
                            onEditRequested = viewModel::openEditFromDetail,
                            onDeleteConfirmed = viewModel::deleteEntry,
                            onSpaceSelected = viewModel::onFormSpaceSelected,
                            onRetryActions = viewModel::retryLoadActions,
                            onActionQueryChanged = viewModel::onActionQueryChanged,
                            onActionFieldFocusChanged = viewModel::onActionFieldFocusChanged,
                            onActionSuggestionsDismissed = viewModel::onActionSuggestionsDismissed,
                            onActionSuggestionSelected = viewModel::onActionSuggestionSelected,
                            onClearSelectedAction = viewModel::onClearSelectedAction,
                            onCreateActionFromQuery = viewModel::openCreateActionFromEntryForm,
                            onFormStepSelected = viewModel::onFormStepSelected,
                            onNextFormStep = viewModel::onNextFormStep,
                            onPreviousFormStep = viewModel::onPreviousFormStep,
                            onFormModeSelected = viewModel::onFormModeSelected,
                            onStartInstantChanged = viewModel::onFormStartInstantChanged,
                            onEndInstantChanged = viewModel::onFormEndInstantChanged,
                            onFormValueChanged = viewModel::onFormValueChanged,
                            onUpdateForm = viewModel::updateForm,
                            onSubmitForm = viewModel::submitForm
                        )

                        SearchEntriesSheet(
                            state = searchState,
                            spaces = timelineState.spaces,
                            spaceModes = timelineState.spaceModes,
                            actionColorsById = timelineState.actionColorsById,
                            zoneId = timelineState.zoneId,
                            onQueryChanged = viewModel::onSearchQueryChanged,
                            onRangeChanged = viewModel::onSearchRangeChanged,
                            onRetry = viewModel::retrySearchRange,
                            onSelectResult = viewModel::openEntryDetailFromSearch,
                            onDismiss = viewModel::closeEntrySearch
                        )

                        SpaceManagerOverlay(
                            state = spaceManagerState,
                            spaces = timelineState.spaces,
                            currentUserId = currentUserId,
                            onClose = viewModel::closeSpaceManager,
                            onRefreshSpaces = viewModel::refreshSpacesInManager,
                            onOpenDetail = viewModel::openSpaceDetail,
                            onRetryDetail = viewModel::retrySpaceDetailLoad,
                            onBackToList = viewModel::backToSpaceList,
                            onOpenCreateDialog = viewModel::openCreateSpaceDialog,
                            onOpenJoinDialog = viewModel::openJoinSpaceDialog,
                            onDismissDialog = viewModel::dismissSpaceDialog,
                            onUpdateCreateName = viewModel::updateCreateSpaceName,
                            onSubmitCreateSpace = viewModel::submitCreateSpace,
                            onUpdateJoinCode = viewModel::updateJoinInviteCode,
                            onSubmitJoinSpace = viewModel::submitJoinSpace,
                            onOpenEdit = viewModel::openEditSpaceForm,
                            onUpdateEditForm = viewModel::updateEditSpaceForm,
                            onCancelEdit = viewModel::cancelEditSpace,
                            onSubmitEdit = viewModel::submitEditSpace,
                            onLeaveSpaceConfirmed = viewModel::leaveSpaceConfirmed,
                            onOpenActionsForSpace = { spaceId ->
                                viewModel.closeSpaceManager()
                                viewModel.openActionManager(spaceId)
                            }
                        )

                        ActionManagerOverlay(
                            state = actionManagerState,
                            spaces = timelineState.spaces,
                            onClose = viewModel::closeActionManager,
                            onSelectSpace = viewModel::selectActionManagerSpace,
                            onRetryLoad = viewModel::retryActionManagerLoad,
                            onSearchChanged = viewModel::updateActionManagerSearch,
                            onOpenDetail = viewModel::openActionDetail,
                            onBackToList = viewModel::backToActionManagerList,
                            onOpenCreate = viewModel::openActionCreateForm,
                            onOpenEdit = viewModel::openActionEditForm,
                            onUpdateForm = viewModel::updateActionForm,
                            onSubmitForm = viewModel::submitActionForm,
                            onDeleteConfirmed = viewModel::deleteActionConfirmed,
                            onOpenSpaceManager = {
                                viewModel.closeActionManager()
                                viewModel.openSpaceManager()
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        viewModel.setTrackerAppInForeground(true)
        viewModel.recheckSpecialAccessPermissions()
        viewModel.refreshActiveProspectNow()
        val data = intent?.data
        if (!isOAuthCallbackUri(data)) {
            viewModel.onResumeWithoutOAuthCallback()
        }
    }

    override fun onPause() {
        viewModel.setTrackerAppInForeground(false)
        super.onPause()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(ActivityTrackingService.EXTRA_OPEN_TRACKER_SHEET, false) == true) {
            intent.removeExtra(ActivityTrackingService.EXTRA_OPEN_TRACKER_SHEET)
            viewModel.openTrackerSheet()
        }
        val openEntryId = intent?.getStringExtra(ActivityTrackingService.EXTRA_OPEN_ENTRY_ID)
        if (!openEntryId.isNullOrBlank()) {
            val startMs = intent.getLongExtra(ActivityTrackingService.EXTRA_OPEN_ENTRY_START_MS, -1L)
                .takeIf { it > 0L }
            intent.removeExtra(ActivityTrackingService.EXTRA_OPEN_ENTRY_ID)
            intent.removeExtra(ActivityTrackingService.EXTRA_OPEN_ENTRY_START_MS)
            viewModel.openTimelineAtEntryFromIsland(openEntryId, startMs)
        } else if (intent?.getBooleanExtra(ActivityTrackingService.EXTRA_OPEN_TODAY, false) == true) {
            intent.removeExtra(ActivityTrackingService.EXTRA_OPEN_TODAY)
            viewModel.openTimelineTodayFromIsland()
        } else {
            val openDateIso = intent?.getStringExtra(ActivityTrackingService.EXTRA_OPEN_DATE)
            if (!openDateIso.isNullOrBlank()) {
                intent.removeExtra(ActivityTrackingService.EXTRA_OPEN_DATE)
                runCatching { java.time.LocalDate.parse(openDateIso) }
                    .getOrNull()
                    ?.let { targetDate ->
                        viewModel.openTimelineAtDateFromIsland(targetDate)
                    }
            }
        }
        val data = intent?.data ?: return
        if (isOAuthCallbackUri(data)) {
            // Clear data so onResume does not re-process or misclassify it
            setIntent(Intent(intent).apply { setData(null) })
            viewModel.onOAuthCallback(data)
        }
    }

    private fun isOAuthCallbackUri(uri: Uri?): Boolean {
        if (uri == null) return false
        return uri.scheme == "duospect" && uri.host == "oauth" && uri.path?.startsWith("/callback") == true
    }

    private fun launchOAuthBrowser(uri: Uri) {
        try {
            val customTabsIntent = CustomTabsIntent.Builder()
                .setShowTitle(true)
                .build()
            customTabsIntent.launchUrl(this, uri)
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
            } catch (_: Exception) {
                viewModel.onResumeWithoutOAuthCallback()
            }
        }
    }
}

private class DuospectViewModelFactory(
    private val context: android.content.Context
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        val container = DuospectAppContainer.get(context.applicationContext)
        return DuospectViewModel(
            oauthManager = container.oauthManager,
            repository = container.repository,
            spacePresentationStore = container.spacePresentationStore,
            trackerController = container.trackerController,
            destinationPrefsStore = container.destinationPrefsStore,
            externalSaveCoordinator = container.saveCoordinator,
            externalAuthExpiredEvents = container.authExpiredEvents
        ) as T
    }
}
