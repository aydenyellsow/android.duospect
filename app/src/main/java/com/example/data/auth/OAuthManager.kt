package com.example.data.auth

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

class AuthExpiredException(message: String) : Exception(message)
class OAuthFlowException(message: String) : Exception(message)

@Serializable
data class ProtectedResourceMetadata(
    val resource: String? = null,
    val authorization_servers: List<String> = emptyList(),
    val scopes_supported: List<String> = emptyList()
)

@Serializable
data class AuthorizationServerMetadata(
    val issuer: String? = null,
    val authorization_endpoint: String? = null,
    val token_endpoint: String? = null,
    val registration_endpoint: String? = null
)

@Serializable
private data class DynamicClientRegistrationRequest(
    val client_name: String,
    val redirect_uris: List<String>,
    val grant_types: List<String>,
    val response_types: List<String>,
    val token_endpoint_auth_method: String,
    val scope: String
)

@Serializable
private data class DynamicClientRegistrationResponse(
    val client_id: String
)

@Serializable
private data class OAuthTokenResponse(
    val access_token: String,
    val refresh_token: String? = null,
    val expires_in: Long = 3600L,
    val token_type: String? = null
)

@Serializable
private data class OAuthErrorResponse(
    val error: String? = null,
    val error_description: String? = null,
    val msg: String? = null,
    val message: String? = null
)

@Serializable
private data class JwtPayloadSub(
    val sub: String? = null
)

class OAuthManager(
    private val httpClient: OkHttpClient,
    private val sessionStore: SessionStore,
    private val apiBaseUrl: String,
    private val fallbackAuthBaseUrl: String,
    private val redirectUri: String,
    private val clockEpochSeconds: () -> Long = { System.currentTimeMillis() / 1000L }
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val refreshMutex = Mutex()
    private val secureRandom = SecureRandom()

    fun hasActiveSession(): Boolean = sessionStore.loadSession() != null

    fun hasPendingAuthorization(): Boolean = sessionStore.loadPendingAuth() != null

    fun currentSession(): OAuthSession? = sessionStore.loadSession()

    fun cancelPendingAuthorization() {
        sessionStore.clearPendingAuth()
    }

    fun signOut() {
        sessionStore.clearSession()
        sessionStore.clearPendingAuth()
    }

    suspend fun prepareAuthorizationUri(): Uri = withContext(Dispatchers.IO) {
        val registered = ensureClientRegistered()
        val verifier = generateRandomUrlSafe(64)
        val challenge = sha256Base64Url(verifier)
        val state = generateRandomUrlSafe(32)

        val pending = PendingOAuthRequest(
            state = state,
            codeVerifier = verifier,
            redirectUri = redirectUri,
            clientId = registered.clientId,
            authorizationEndpoint = registered.authorizationEndpoint,
            tokenEndpoint = registered.tokenEndpoint
        )
        sessionStore.savePendingAuth(pending)

        Uri.parse(registered.authorizationEndpoint).buildUpon()
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("client_id", registered.clientId)
            .appendQueryParameter("redirect_uri", redirectUri)
            .appendQueryParameter("scope", "openid email profile")
            .appendQueryParameter("state", state)
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("resource", apiBaseUrl)
            .build()
    }

    suspend fun handleAuthorizationCallback(callbackUri: Uri): OAuthSession = withContext(Dispatchers.IO) {
        val pending = sessionStore.loadPendingAuth()
            ?: throw OAuthFlowException("Sign-in session expired. Please start sign-in again.")

        val oauthError = callbackUri.getQueryParameter("error")
        if (!oauthError.isNullOrBlank()) {
            sessionStore.clearPendingAuth()
            val desc = callbackUri.getQueryParameter("error_description")
            val message = when {
                oauthError == "access_denied" -> "Sign-in was cancelled or denied."
                !desc.isNullOrBlank() -> desc
                else -> "Authentication error: $oauthError"
            }
            throw OAuthFlowException(message)
        }

        val returnedState = callbackUri.getQueryParameter("state")
        if (returnedState.isNullOrBlank() || returnedState != pending.state) {
            sessionStore.clearPendingAuth()
            throw OAuthFlowException("Sign-in verification failed (state mismatch). Please try again.")
        }

        val code = callbackUri.getQueryParameter("code")
        if (code.isNullOrBlank()) {
            sessionStore.clearPendingAuth()
            throw OAuthFlowException("Authorization response did not include an authorization code.")
        }

        sessionStore.clearPendingAuth()

        val form = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", pending.redirectUri)
            .add("client_id", pending.clientId)
            .add("code_verifier", pending.codeVerifier)
            .add("resource", apiBaseUrl)
            .build()

        val tokenResponse = executeTokenRequest(pending.tokenEndpoint, form)
        val session = OAuthSession(
            accessToken = tokenResponse.access_token,
            refreshToken = tokenResponse.refresh_token,
            expiresAtEpochSec = clockEpochSeconds() + tokenResponse.expires_in.coerceAtLeast(60L),
            clientId = pending.clientId,
            tokenEndpoint = pending.tokenEndpoint,
            userId = extractJwtSub(tokenResponse.access_token)
        )
        sessionStore.saveSession(session)
        session
    }

    suspend fun getValidAccessToken(forceRefresh: Boolean = false): String = refreshMutex.withLock {
        val current = sessionStore.loadSession()
            ?: throw AuthExpiredException("Please sign in to Duospect.")

        val now = clockEpochSeconds()
        if (!forceRefresh && current.expiresAtEpochSec - REFRESH_SKEW_SECONDS > now) {
            return@withLock current.accessToken
        }

        val refreshToken = current.refreshToken
        if (refreshToken.isNullOrBlank()) {
            sessionStore.clearSession()
            throw AuthExpiredException("Your session expired. Please sign in again.")
        }

        val refreshed = withContext(Dispatchers.IO) {
            val form = FormBody.Builder()
                .add("grant_type", "refresh_token")
                .add("refresh_token", refreshToken)
                .add("client_id", current.clientId)
                .add("resource", apiBaseUrl)
                .build()

            try {
                executeTokenRequest(current.tokenEndpoint, form)
            } catch (err: AuthExpiredException) {
                sessionStore.clearSession()
                throw err
            }
        }

        val updated = OAuthSession(
            accessToken = refreshed.access_token,
            refreshToken = refreshed.refresh_token ?: current.refreshToken,
            expiresAtEpochSec = clockEpochSeconds() + refreshed.expires_in.coerceAtLeast(60L),
            clientId = current.clientId,
            tokenEndpoint = current.tokenEndpoint,
            userId = extractJwtSub(refreshed.access_token) ?: current.userId
        )
        sessionStore.saveSession(updated)
        updated.accessToken
    }

    private fun ensureClientRegistered(): RegisteredOAuthClient {
        val cached = sessionStore.loadRegisteredClient()
        if (cached != null && cached.redirectUri == redirectUri) {
            return cached
        }

        val authServer = fetchProtectedResourceAuthServer() ?: fallbackAuthBaseUrl
        val serverMeta = fetchAuthServerMetadata(authServer)
        val authEndpoint = serverMeta?.authorization_endpoint ?: "$authServer/oauth/authorize"
        val tokenEndpoint = serverMeta?.token_endpoint ?: "$authServer/oauth/token"
        val registrationEndpoint = serverMeta?.registration_endpoint ?: "$authServer/oauth/clients/register"

        val regPayload = DynamicClientRegistrationRequest(
            client_name = "Duospect Android",
            redirect_uris = listOf(redirectUri),
            grant_types = listOf("authorization_code", "refresh_token"),
            response_types = listOf("code"),
            token_endpoint_auth_method = "none",
            scope = "openid email profile"
        )
        val body = json.encodeToString(regPayload).toRequestBody(JSON_MEDIA_TYPE)
        val request = Request.Builder()
            .url(registrationEndpoint)
            .post(body)
            .header("Accept", "application/json")
            .build()

        httpClient.newCall(request).execute().use { response ->
            val responseText = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val parsedErr = parseErrorDetail(responseText)
                throw OAuthFlowException(
                    "OAuth client registration failed (${response.code}): ${parsedErr ?: "Verify redirect URI $redirectUri is permitted by Supabase OAuth 2.1 Server."}"
                )
            }
            val parsed = json.decodeFromString<DynamicClientRegistrationResponse>(responseText)
            val client = RegisteredOAuthClient(
                clientId = parsed.client_id,
                redirectUri = redirectUri,
                authorizationEndpoint = authEndpoint,
                tokenEndpoint = tokenEndpoint
            )
            sessionStore.saveRegisteredClient(client)
            return client
        }
    }

    private fun fetchProtectedResourceAuthServer(): String? {
        val request = Request.Builder()
            .url("$apiBaseUrl/.well-known/oauth-protected-resource")
            .get()
            .header("Accept", "application/json")
            .build()
        return try {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                json.decodeFromString<ProtectedResourceMetadata>(body)
                    .authorization_servers
                    .firstOrNull()
                    ?.trimEnd('/')
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchAuthServerMetadata(authServer: String): AuthorizationServerMetadata? {
        val normalized = authServer.trimEnd('/')
        val candidates = listOf(
            "$normalized/.well-known/oauth-authorization-server",
            "$normalized/.well-known/openid-configuration"
        )
        for (url in candidates) {
            try {
                val request = Request.Builder()
                    .url(url)
                    .get()
                    .header("Accept", "application/json")
                    .build()
                httpClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val body = response.body?.string() ?: return@use
                        return json.decodeFromString<AuthorizationServerMetadata>(body)
                    }
                }
            } catch (_: Exception) {
                // Try next discovery candidate
            }
        }
        return null
    }

    private fun executeTokenRequest(tokenEndpoint: String, form: FormBody): OAuthTokenResponse {
        val request = Request.Builder()
            .url(tokenEndpoint)
            .post(form)
            .header("Accept", "application/json")
            .build()

        httpClient.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val detail = parseErrorDetail(raw)
                if (response.code == 400 || response.code == 401) {
                    if (raw.contains("invalid_grant", ignoreCase = true) ||
                        raw.contains("expired", ignoreCase = true) ||
                        raw.contains("invalid_token", ignoreCase = true)
                    ) {
                        throw AuthExpiredException(detail ?: "Session expired. Please sign in again.")
                    }
                }
                throw OAuthFlowException(detail ?: "Token request failed (${response.code}).")
            }
            return json.decodeFromString<OAuthTokenResponse>(raw)
        }
    }

    private fun parseErrorDetail(raw: String): String? {
        if (raw.isBlank()) return null
        return try {
            val parsed = json.decodeFromString<OAuthErrorResponse>(raw)
            parsed.error_description ?: parsed.message ?: parsed.msg ?: parsed.error
        } catch (_: Exception) {
            null
        }
    }

    private fun extractJwtSub(jwt: String): String? {
        return try {
            val parts = jwt.split('.')
            if (parts.size < 2) return null
            val decoded = Base64.getUrlDecoder().decode(parts[1]).toString(Charsets.UTF_8)
            json.decodeFromString<JwtPayloadSub>(decoded).sub
        } catch (_: Exception) {
            null
        }
    }

    private fun generateRandomUrlSafe(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        secureRandom.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun sha256Base64Url(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    companion object {
        private const val REFRESH_SKEW_SECONDS = 60L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
