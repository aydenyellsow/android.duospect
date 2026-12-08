package com.example.data.api

import com.example.data.auth.AuthExpiredException
import com.example.data.model.ActionItem
import com.example.data.model.ApiErrorBody
import com.example.data.model.DeleteEntryResponse
import com.example.data.model.EntryItem
import com.example.data.model.Profile
import com.example.data.model.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.SocketTimeoutException

class ApiHttpException(
    val statusCode: Int,
    override val message: String
) : Exception(message)

class UncertainNetworkTimeoutException(
    override val message: String,
    cause: Throwable? = null
) : IOException(message, cause)

interface DuospectApi {
    suspend fun getProfile(): Profile
    suspend fun listSpaces(): List<Space>
    suspend fun listActions(spaceId: String): List<ActionItem>
    suspend fun listEntriesPage(
        spaceId: String,
        startIso: String,
        endIso: String,
        limit: Int,
        offset: Int
    ): List<EntryItem>

    suspend fun createEntry(payload: JsonObject): EntryItem
    suspend fun updateEntry(payload: JsonObject): EntryItem
    suspend fun deleteEntry(entryId: String): DeleteEntryResponse
}

class OkHttpDuospectApi(
    private val httpClient: OkHttpClient,
    private val baseUrl: String,
    private val tokenProvider: suspend (forceRefresh: Boolean) -> String
) : DuospectApi {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun getProfile(): Profile {
        val raw = executeWithAuthRetry { token ->
            Request.Builder()
                .url("$baseUrl/api/profile")
                .get()
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .build()
        }
        return json.decodeFromString(raw)
    }

    override suspend fun listSpaces(): List<Space> {
        val raw = executeWithAuthRetry { token ->
            Request.Builder()
                .url("$baseUrl/api/spaces")
                .get()
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .build()
        }
        return json.decodeFromString(raw)
    }

    override suspend fun listActions(spaceId: String): List<ActionItem> {
        val url = "$baseUrl/api/actions".toHttpUrl().newBuilder()
            .addQueryParameter("space_id", spaceId)
            .build()
        val raw = executeWithAuthRetry { token ->
            Request.Builder()
                .url(url)
                .get()
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .build()
        }
        return json.decodeFromString(raw)
    }

    override suspend fun listEntriesPage(
        spaceId: String,
        startIso: String,
        endIso: String,
        limit: Int,
        offset: Int
    ): List<EntryItem> {
        val url = "$baseUrl/api/entries".toHttpUrl().newBuilder()
            .addQueryParameter("space_id", spaceId)
            .addQueryParameter("start", startIso)
            .addQueryParameter("end", endIso)
            .addQueryParameter("sort_by", "start_time")
            .addQueryParameter("order", "asc")
            .addQueryParameter("limit", limit.toString())
            .addQueryParameter("offset", offset.toString())
            .addQueryParameter("include_notes", "true")
            .build()
        val raw = executeWithAuthRetry { token ->
            Request.Builder()
                .url(url)
                .get()
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .build()
        }
        return json.decodeFromString(raw)
    }

    override suspend fun createEntry(payload: JsonObject): EntryItem {
        val raw = executeWithAuthRetry(isWrite = true) { token ->
            Request.Builder()
                .url("$baseUrl/api/entries")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .build()
        }
        return json.decodeFromString(raw)
    }

    override suspend fun updateEntry(payload: JsonObject): EntryItem {
        val raw = executeWithAuthRetry(isWrite = true) { token ->
            Request.Builder()
                .url("$baseUrl/api/entries")
                .patch(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .build()
        }
        return json.decodeFromString(raw)
    }

    override suspend fun deleteEntry(entryId: String): DeleteEntryResponse {
        val body = buildJsonObject { put("entry_id", entryId) }
        val raw = executeWithAuthRetry(isWrite = true) { token ->
            Request.Builder()
                .url("$baseUrl/api/entries")
                .delete(body.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .build()
        }
        return json.decodeFromString(raw)
    }

    private suspend fun executeWithAuthRetry(
        isWrite: Boolean = false,
        requestBuilder: (token: String) -> Request
    ): String = withContext(Dispatchers.IO) {
        var token = tokenProvider(false)
        for (attempt in 0..1) {
            val request = requestBuilder(token)
            try {
                httpClient.newCall(request).execute().use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (response.code == 401 && attempt == 0) {
                        token = tokenProvider(true)
                        return@use
                    }
                    if (response.code == 401) {
                        throw AuthExpiredException(parseErrorMessage(raw) ?: "Session expired. Please sign in again.")
                    }
                    if (!response.isSuccessful) {
                        throw ApiHttpException(
                            statusCode = response.code,
                            message = parseErrorMessage(raw) ?: "Request failed (${response.code})"
                        )
                    }
                    return@withContext raw
                }
            } catch (e: SocketTimeoutException) {
                if (isWrite) {
                    throw UncertainNetworkTimeoutException(
                        "Connection timed out while waiting for server confirmation.",
                        e
                    )
                }
                throw e
            }
        }
        throw AuthExpiredException("Authentication required.")
    }

    private fun parseErrorMessage(raw: String): String? {
        if (raw.isBlank()) return null
        return try {
            val body = json.decodeFromString<ApiErrorBody>(raw)
            body.message?.takeIf { it.isNotBlank() } ?: body.error.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
