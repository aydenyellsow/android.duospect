package com.example.data.api

import com.example.data.auth.AuthExpiredException
import com.example.data.model.ActionItem
import com.example.data.model.ApiErrorBody
import com.example.data.model.DeleteEntryResponse
import com.example.data.model.EntryItem
import com.example.data.model.OperationSuccessResponse
import com.example.data.model.Profile
import com.example.data.model.Space
import com.example.data.model.SpaceMember
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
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
    suspend fun getSpace(spaceId: String): Space
    suspend fun createSpace(name: String): Space
    suspend fun updateSpace(payload: JsonObject): Space
    suspend fun joinSpace(inviteCode: String): Space
    suspend fun leaveSpace(spaceId: String): OperationSuccessResponse
    suspend fun listMembers(spaceId: String): List<SpaceMember>

    suspend fun listActions(spaceId: String): List<ActionItem>
    suspend fun createAction(payload: JsonObject): ActionItem
    suspend fun updateAction(payload: JsonObject): ActionItem
    suspend fun deleteAction(actionId: String): OperationSuccessResponse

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
        return decodeSpacesList(raw)
    }

    override suspend fun getSpace(spaceId: String): Space {
        val url = "$baseUrl/api/spaces".toHttpUrl().newBuilder()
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
        return decodeSpace(raw)
    }

    override suspend fun createSpace(name: String): Space {
        val body = buildJsonObject { put("name", name) }
        val raw = executeWithAuthRetry(isWrite = true) { token ->
            Request.Builder()
                .url("$baseUrl/api/spaces")
                .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .build()
        }
        return decodeSpace(raw)
    }

    override suspend fun updateSpace(payload: JsonObject): Space {
        val raw = executeWithAuthRetry(isWrite = true) { token ->
            Request.Builder()
                .url("$baseUrl/api/spaces")
                .patch(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .build()
        }
        return decodeSpace(raw)
    }

    override suspend fun joinSpace(inviteCode: String): Space {
        val body = buildJsonObject { put("invite_code", inviteCode) }
        val raw = executeWithAuthRetry(isWrite = true) { token ->
            Request.Builder()
                .url("$baseUrl/api/spaces/join")
                .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .build()
        }
        return decodeSpace(raw)
    }

    override suspend fun leaveSpace(spaceId: String): OperationSuccessResponse {
        val body = buildJsonObject { put("space_id", spaceId) }
        val raw = executeWithAuthRetry(isWrite = true) { token ->
            Request.Builder()
                .url("$baseUrl/api/spaces/leave")
                .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .build()
        }
        return json.decodeFromString(raw)
    }

    override suspend fun listMembers(spaceId: String): List<SpaceMember> {
        val url = "$baseUrl/api/members".toHttpUrl().newBuilder()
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

    override suspend fun createAction(payload: JsonObject): ActionItem {
        val raw = executeWithAuthRetry(isWrite = true) { token ->
            Request.Builder()
                .url("$baseUrl/api/actions")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .build()
        }
        return json.decodeFromString(raw)
    }

    override suspend fun updateAction(payload: JsonObject): ActionItem {
        val raw = executeWithAuthRetry(isWrite = true) { token ->
            Request.Builder()
                .url("$baseUrl/api/actions")
                .patch(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .build()
        }
        return json.decodeFromString(raw)
    }

    override suspend fun deleteAction(actionId: String): OperationSuccessResponse {
        val body = buildJsonObject { put("action_id", actionId) }
        val raw = executeWithAuthRetry(isWrite = true) { token ->
            Request.Builder()
                .url("$baseUrl/api/actions")
                .delete(body.toString().toRequestBody(JSON_MEDIA_TYPE))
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

    private fun decodeSpace(raw: String): Space {
        val element = json.parseToJsonElement(raw)
        return decodeSpaceElement(element)
    }

    private fun decodeSpacesList(raw: String): List<Space> {
        val array = json.parseToJsonElement(raw).jsonArray
        return array.map { decodeSpaceElement(it) }
    }

    private fun decodeSpaceElement(element: JsonElement): Space {
        val obj = element.jsonObject
        val decoded = json.decodeFromJsonElement<Space>(obj)
        // If server explicitly returned "metadata": null, preserve contract support as empty {}
        // while keeping omitted "metadata" key as null (unsupported).
        return if (obj.containsKey("metadata") && decoded.metadata == null) {
            decoded.copy(metadata = JsonObject(emptyMap()))
        } else {
            decoded
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
