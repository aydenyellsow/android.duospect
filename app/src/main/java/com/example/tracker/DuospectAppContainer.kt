package com.example.tracker

import android.content.Context
import com.example.BuildConfig
import com.example.data.api.OkHttpDuospectApi
import com.example.data.auth.KeystoreEncryptedSessionStore
import com.example.data.auth.OAuthManager
import com.example.data.prefs.SharedPreferencesSpacePresentationStore
import com.example.data.prefs.SharedPreferencesTrackerDestinationPrefsStore
import com.example.data.prefs.SpacePresentationStore
import com.example.data.prefs.TrackerDestinationPrefsStore
import com.example.data.repo.DuospectRepository
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class DuospectAppContainer private constructor(appContext: Context) {

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    val sessionStore = KeystoreEncryptedSessionStore(appContext)

    val oauthManager = OAuthManager(
        httpClient = httpClient,
        sessionStore = sessionStore,
        apiBaseUrl = BuildConfig.DUOSPECT_API_BASE_URL,
        fallbackAuthBaseUrl = BuildConfig.DUOSPECT_AUTH_BASE_URL,
        redirectUri = BuildConfig.DUOSPECT_OAUTH_REDIRECT_URI
    )

    val api = OkHttpDuospectApi(
        httpClient = httpClient,
        baseUrl = BuildConfig.DUOSPECT_API_BASE_URL,
        tokenProvider = { force -> oauthManager.getValidAccessToken(forceRefresh = force) }
    )

    val repository = DuospectRepository(api)
    val spacePresentationStore: SpacePresentationStore = SharedPreferencesSpacePresentationStore(appContext)
    val destinationPrefsStore: TrackerDestinationPrefsStore = SharedPreferencesTrackerDestinationPrefsStore(appContext)
    val trackerController: ActivityTrackerController = DuospectTrackerHolder.get(appContext)

    private val _authExpiredEvents = MutableSharedFlow<String?>(extraBufferCapacity = 4)
    val authExpiredEvents: SharedFlow<String?> = _authExpiredEvents.asSharedFlow()

    val saveCoordinator = ActivityRetrospectSaveCoordinator(
        repository = repository,
        trackerController = trackerController,
        destinationPrefsStore = destinationPrefsStore,
        isSignedInProvider = { oauthManager.hasActiveSession() },
        accountKeyProvider = { oauthManager.currentSession()?.userId },
        onAuthExpired = { msg -> _authExpiredEvents.tryEmit(msg) }
    )

    companion object {
        @Volatile
        private var instance: DuospectAppContainer? = null

        fun get(context: Context): DuospectAppContainer {
            instance?.let { return it }
            return synchronized(this) {
                instance ?: DuospectAppContainer(context.applicationContext).also { instance = it }
            }
        }
    }
}
