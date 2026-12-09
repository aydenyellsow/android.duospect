package com.example.data

import com.example.data.api.OkHttpDuospectApi
import com.example.data.auth.AuthExpiredException
import com.example.data.auth.OAuthManager
import com.example.data.auth.OAuthSession
import com.example.data.auth.PendingOAuthRequest
import com.example.data.auth.RegisteredOAuthClient
import com.example.data.auth.SessionStore
import com.example.data.model.EntryMode
import com.example.data.repo.DuospectRepository
import com.example.data.repo.WindowTimelineSnapshot
import com.example.data.repo.WriteOutcome
import com.example.domain.SpaceColorSlot
import com.example.domain.ValidatedEntryInput
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private class FakeSessionStore(initialSession: OAuthSession? = null) : SessionStore {
    private var session: OAuthSession? = initialSession
    private var pending: PendingOAuthRequest? = null
    private var client: RegisteredOAuthClient? = null

    override fun loadSession(): OAuthSession? = session
    override fun saveSession(session: OAuthSession) { this.session = session }
    override fun clearSession() { session = null }
    override fun loadPendingAuth(): PendingOAuthRequest? = pending
    override fun savePendingAuth(pending: PendingOAuthRequest) { this.pending = pending }
    override fun clearPendingAuth() { pending = null }
    override fun loadRegisteredClient(): RegisteredOAuthClient? = client
    override fun saveRegisteredClient(client: RegisteredOAuthClient) { this.client = client }
    override fun clearRegisteredClient() { client = null }
}

class DuospectRepositoryAndApiTest {

    private lateinit var server: MockWebServer
    private lateinit var store: FakeSessionStore
    private lateinit var oauthManager: OAuthManager
    private lateinit var repository: DuospectRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val baseUrl = server.url("").toString().trimEnd('/')
        store = FakeSessionStore(
            OAuthSession(
                accessToken = "valid-access-token",
                refreshToken = "valid-refresh-token",
                expiresAtEpochSec = (System.currentTimeMillis() / 1000L) + 3600L,
                clientId = "client-1",
                tokenEndpoint = "$baseUrl/oauth/token",
                userId = "user-1"
            )
        )
        val client = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(1, TimeUnit.SECONDS)
            .writeTimeout(1, TimeUnit.SECONDS)
            .build()
        oauthManager = OAuthManager(
            httpClient = client,
            sessionStore = store,
            apiBaseUrl = baseUrl,
            fallbackAuthBaseUrl = baseUrl,
            redirectUri = "duospect://oauth/callback"
        )
        val api = OkHttpDuospectApi(
            httpClient = client,
            baseUrl = baseUrl,
            tokenProvider = { force -> oauthManager.getValidAccessToken(forceRefresh = force) }
        )
        repository = DuospectRepository(api, maxRetainedChunks = 4)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `paginates 100+ entries in windowed load and preserves partial space results`() = runTest {
        val page0 = (0 until 100).joinToString(",", "[", "]") { idx ->
            """{"id":"s1-$idx","space_id":"s1","action_id":"a1","created_by":"user-1","mode":"retrospect","label":"Item $idx","value":1,"start_time":"2026-12-07T10:00:00Z","end_time":"2026-12-07T10:15:00Z"}"""
        }
        val page1 = """[
            {"id":"s1-100","space_id":"s1","action_id":"a1","created_by":"user-1","mode":"retrospect","label":"Item 100","value":1,"start_time":"2026-12-07T11:00:00Z","end_time":"2026-12-07T11:15:00Z"}
        ]"""

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/api/spaces") -> MockResponse().setBody(
                        """[{"id":"s1","name":"Personal"},{"id":"s2","name":"Shared"}]"""
                    )
                    path.contains("space_id=s1") && path.contains("offset=0") ->
                        MockResponse().setBody(page0)
                    path.contains("space_id=s1") && path.contains("offset=100") ->
                        MockResponse().setBody(page1)
                    path.contains("space_id=s2") ->
                        MockResponse().setResponseCode(500).setBody("""{"error":"Space 2 unavailable"}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val startMs = Instant.parse("2026-12-07T08:00:00Z").toEpochMilli()
        val endMs = Instant.parse("2026-12-07T14:00:00Z").toEpochMilli()
        val snapshot = repository.loadWindow(
            visibleStartMs = startMs,
            visibleEndMs = endMs,
            bufferMs = 0L,
            refreshSpaces = true
        )

        assertTrue(snapshot is WindowTimelineSnapshot.Ready)
        val ready = snapshot as WindowTimelineSnapshot.Ready
        assertEquals(101, ready.records.size)
        assertEquals(1, ready.visibleFailures.size)
        assertEquals("s2", ready.visibleFailures.first().spaceId)
    }

    @Test
    fun `coalesces concurrent window requests and evicts distant chunks beyond retention limit`() = runTest {
        val entryRequestCount = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/api/spaces") -> MockResponse().setBody(
                        """[{"id":"s1","name":"Personal"}]"""
                    )
                    path.startsWith("/api/entries") -> {
                        entryRequestCount.incrementAndGet()
                        val startParam = request.requestUrl?.queryParameter("start").orEmpty()
                        val id = "e-${startParam.take(10)}"
                        MockResponse().setBody(
                            """[{"id":"$id","space_id":"s1","action_id":"a1","created_by":"user-1","mode":"retrospect","label":"$id","value":1,"start_time":"$startParam","end_time":"$startParam"}]"""
                        )
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val dec7Start = Instant.parse("2026-12-07T09:00:00Z").toEpochMilli()
        val dec7End = Instant.parse("2026-12-07T14:00:00Z").toEpochMilli()

        // First populate spaces
        val s0 = repository.loadWindow(dec7Start, dec7End, bufferMs = 0L, refreshSpaces = true)
        assertTrue(s0 is WindowTimelineSnapshot.Ready)
        val countAfterFirst = entryRequestCount.get()
        assertEquals(1, countAfterFirst)

        // Concurrent calls for the same uncached day (Dec 8) should coalesce to 1 network request
        val dec8Start = Instant.parse("2026-12-08T09:00:00Z").toEpochMilli()
        val dec8End = Instant.parse("2026-12-08T14:00:00Z").toEpochMilli()
        val (r1, r2) = listOf(
            async { repository.loadWindow(dec8Start, dec8End, bufferMs = 0L) },
            async { repository.loadWindow(dec8Start, dec8End, bufferMs = 0L) }
        ).awaitAll()
        assertTrue(r1 is WindowTimelineSnapshot.Ready && r2 is WindowTimelineSnapshot.Ready)
        assertEquals(2, entryRequestCount.get())

        // Scroll across 5 more days -> maxRetainedChunks = 4 should evict distant chunks & entries
        for (day in 9..13) {
            val dStart = Instant.parse("2026-12-${"%02d".format(day)}T09:00:00Z").toEpochMilli()
            repository.loadWindow(dStart, dStart + 3600_000L, bufferMs = 0L)
        }

        val latest = repository.currentSnapshot(
            Instant.parse("2026-12-13T09:00:00Z").toEpochMilli(),
            Instant.parse("2026-12-13T10:00:00Z").toEpochMilli()
        ) as WindowTimelineSnapshot.Ready

        assertTrue(latest.retainedChunkCount <= 4)
        assertTrue(latest.evictedChunkCount >= 3)
        assertTrue(latest.records.none { it.spaceEntry.entry.id == "e-2026-12-07" })
    }

    @Test
    fun `refreshes expired token on 401 and retries request once`() = runTest {
        var entryCalls = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path == "/oauth/token" -> MockResponse().setBody(
                        """{"access_token":"fresh-access-token","refresh_token":"fresh-refresh","expires_in":3600}"""
                    )
                    path == "/api/profile" -> {
                        entryCalls += 1
                        val auth = request.getHeader("Authorization")
                        if (auth == "Bearer valid-access-token") {
                            MockResponse().setResponseCode(401).setBody("""{"error":"expired"}""")
                        } else {
                            MockResponse().setBody("""{"id":"user-1","display_name":"Alex"}""")
                        }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val profile = repository.getProfile()
        assertEquals("Alex", profile.display_name)
        assertEquals(2, entryCalls)
        assertEquals("fresh-access-token", store.loadSession()?.accessToken)
    }

    @Test
    fun `surfaces uncertain timeout on write timeout and server rejection on 400`() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return if (request.path == "/api/entries" && request.method == "POST") {
                    MockResponse().setBodyDelay(2, TimeUnit.SECONDS).setBody("""{}""")
                } else {
                    MockResponse().setResponseCode(400).setBody("""{"error":"Validation error: end_time invalid"}""")
                }
            }
        }

        val input = ValidatedEntryInput(
            spaceId = "s1",
            actionId = "a1",
            mode = EntryMode.PROSPECT,
            label = "Run",
            value = 5.0,
            startTime = Instant.parse("2026-12-07T09:00:00Z"),
            endTime = Instant.parse("2026-12-07T09:30:00Z"),
            entryMd = null,
            metadata = JsonObject(emptyMap())
        )

        val timeoutResult = repository.createEntry(input)
        assertTrue(timeoutResult is WriteOutcome.UncertainTimeout)

        val deleteRejected = repository.deleteEntry("entry-not-owned")
        assertTrue(deleteRejected is WriteOutcome.Error)
        assertTrue((deleteRejected as WriteOutcome.Error).message.contains("Validation error"))
    }

    @Test(expected = AuthExpiredException::class)
    fun `throws AuthExpiredException and clears session when refresh fails with invalid_grant`() = runTest {
        store.saveSession(
            OAuthSession(
                accessToken = "old",
                refreshToken = "bad-refresh",
                expiresAtEpochSec = 0L,
                clientId = "client-1",
                tokenEndpoint = server.url("/oauth/token").toString()
            )
        )
        server.enqueue(
            MockResponse().setResponseCode(400).setBody("""{"error":"invalid_grant","error_description":"Token revoked"}""")
        )

        oauthManager.getValidAccessToken(forceRefresh = false)
    }

    @Test
    fun `action and space endpoints encode requests cleanly and leaveSpace evicts space entries`() = runTest {
        val requests = mutableListOf<Triple<String, String, String>>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val method = request.method.orEmpty()
                val path = request.path.orEmpty()
                val body = request.body.readUtf8()
                requests.add(Triple(method, path, body))
                return when {
                    path == "/api/actions" && method == "POST" -> MockResponse().setBody(
                        """{"id":"a-cyc","space_id":"s1","name":"Cycling","unit":"km","action_md":"Road","metadata":{"color":"#64A8FF"}}"""
                    )
                    path == "/api/actions" && method == "PATCH" -> MockResponse().setBody(
                        """{"id":"a-cyc","space_id":"s1","name":"Cycling","unit":"km","action_md":"Road","metadata":{"color":"#34D399","extra":1}}"""
                    )
                    path == "/api/actions" && method == "DELETE" -> MockResponse().setResponseCode(409)
                        .setBody("""{"error":"Cannot delete action while entries still reference it."}""")
                    path == "/api/spaces" && method == "GET" -> MockResponse().setBody(
                        """[{"id":"s1","name":"Life","invite_code":"ABCD1234"}]"""
                    )
                    path == "/api/spaces?space_id=s1" && method == "GET" -> MockResponse().setBody(
                        """{"id":"s1","name":"Life","space_md":"Daily notes","invite_code":"ABCD1234"}"""
                    )
                    path == "/api/members?space_id=s1" && method == "GET" -> MockResponse().setBody(
                        """[{"user_id":"user-1","display_name":"Alex","joined_at":"2026-12-01T00:00:00Z"}]"""
                    )
                    path.startsWith("/api/entries") && method == "GET" -> MockResponse().setBody(
                        """[{"id":"e1","space_id":"s1","action_id":"a-cyc","created_by":"user-1","mode":"retrospect","label":"Ride","value":12,"start_time":"2026-12-07T10:00:00Z","end_time":"2026-12-07T10:45:00Z"}]"""
                    )
                    path == "/api/spaces/join" && method == "POST" -> MockResponse().setBody(
                        """{"id":"s2","name":"Partner","invite_code":"WXYZ9876"}"""
                    )
                    path == "/api/spaces/leave" && method == "POST" -> MockResponse().setBody(
                        """{"success":true}"""
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val startMs = Instant.parse("2026-12-07T08:00:00Z").toEpochMilli()
        val endMs = Instant.parse("2026-12-07T14:00:00Z").toEpochMilli()
        val snap = repository.loadWindow(startMs, endMs, bufferMs = 0L, refreshSpaces = true) as WindowTimelineSnapshot.Ready
        assertEquals(1, snap.records.size)

        val created = repository.createAction(
            kotlinx.serialization.json.buildJsonObject {
                put("space_id", kotlinx.serialization.json.JsonPrimitive("s1"))
                put("name", kotlinx.serialization.json.JsonPrimitive("Cycling"))
            }
        )
        assertTrue(created is WriteOutcome.Success)
        assertEquals("Cycling", (created as WriteOutcome.Success).value.name)

        val updated = repository.updateAction(
            kotlinx.serialization.json.buildJsonObject {
                put("action_id", kotlinx.serialization.json.JsonPrimitive("a-cyc"))
            }
        )
        assertTrue(updated is WriteOutcome.Success)

        val delBlocked = repository.deleteAction("a-cyc")
        assertTrue(delBlocked is WriteOutcome.Error)
        assertTrue((delBlocked as WriteOutcome.Error).message.contains("Cannot delete action"))
        val deleteReq = requests.first { it.first == "DELETE" && it.second == "/api/actions" }
        assertTrue(deleteReq.third.contains(""""action_id":"a-cyc""""))

        val spaceDetail = repository.getSpace("s1").getOrThrow()
        assertEquals("Daily notes", spaceDetail.space_md)
        val members = repository.listMembers("s1").getOrThrow()
        assertEquals(1, members.size)

        val joined = repository.joinSpace(" WXYZ9876 ")
        assertTrue(joined is WriteOutcome.Success)

        val left = repository.leaveSpace("s1")
        assertTrue(left is WriteOutcome.Success)
        val snapAfterLeave = repository.currentSnapshot(startMs, endMs)
        assertTrue(snapAfterLeave is WindowTimelineSnapshot.Ready)
        assertTrue((snapAfterLeave as WindowTimelineSnapshot.Ready).records.none { it.spaceEntry.entry.space_id == "s1" })
    }

    @Test
    fun `updateSpace uses whole-object metadata replacement for colors, omits metadata on name edits, and verifies via fresh read`() = runTest {
        var serverMetadataJson =
            """{"owner_note":"keep","colors":{"primary":"#64A8FF","extra":"preserve"}}"""
        var serverName = "Personal"
        var serverMd = "Original md"
        val patchBodies = mutableListOf<JsonObject>()
        val getSpaceCount = AtomicInteger(0)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val method = request.method.orEmpty()
                return when {
                    path == "/api/spaces?space_id=s1" && method == "GET" -> {
                        getSpaceCount.incrementAndGet()
                        MockResponse().setBody(
                            """{"id":"s1","name":"$serverName","space_md":"$serverMd","invite_code":"CODE1","metadata":$serverMetadataJson}"""
                        )
                    }
                    path == "/api/spaces" && method == "PATCH" -> {
                        val bodyJson = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                        patchBodies.add(bodyJson)
                        bodyJson["name"]?.jsonPrimitive?.content?.let { serverName = it }
                        bodyJson["space_md"]?.jsonPrimitive?.content?.let { serverMd = it }
                        bodyJson["metadata"]?.jsonObject?.let { serverMetadataJson = it.toString() }
                        MockResponse().setBody(
                            """{"id":"s1","name":"$serverName","space_md":"$serverMd","invite_code":"CODE1","metadata":$serverMetadataJson}"""
                        )
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        // 1) Name-only / description-only edit MUST omit "metadata" completely
        val nameOnly = repository.updateSpace(
            spaceId = "s1",
            name = "Personal Renamed",
            spaceMd = null,
            colorChanges = emptyMap()
        )
        assertTrue(nameOnly is WriteOutcome.Success)
        assertEquals(1, patchBodies.size)
        assertTrue(!patchBodies[0].containsKey("metadata"))
        assertEquals(0, getSpaceCount.get())

        // 2) Single-slot color edit fetches latest Space, preserves sibling + unknown + top-level keys, and does fresh read
        val colorOutcome = repository.updateSpace(
            spaceId = "s1",
            name = null,
            spaceMd = null,
            colorChanges = mapOf(SpaceColorSlot.PROSPECT to "#34D399")
        )
        assertTrue(colorOutcome is WriteOutcome.Success)
        assertEquals(2, getSpaceCount.get()) // initial fetch + fresh read verification
        assertEquals(2, patchBodies.size)
        val sentMeta = patchBodies[1]["metadata"]!!.jsonObject
        assertEquals(JsonPrimitive("keep"), sentMeta["owner_note"])
        val sentColors = sentMeta["colors"]!!.jsonObject
        assertEquals(JsonPrimitive("#64A8FF"), sentColors["primary"])
        assertEquals(JsonPrimitive("#34D399"), sentColors["prospect"])
        assertEquals(JsonPrimitive("preserve"), sentColors["extra"])

        val persisted = (colorOutcome as WriteOutcome.Success).value
        assertEquals("#64A8FF", persisted.metadata?.get("colors")?.jsonObject?.get("primary")?.jsonPrimitive?.content)
        assertEquals("#34D399", persisted.metadata?.get("colors")?.jsonObject?.get("prospect")?.jsonPrimitive?.content)
    }

    @Test
    fun `older server omitting metadata allows timeline load and name edit but refuses Space color save`() = runTest {
        val patchCalls = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val method = request.method.orEmpty()
                return when {
                    path == "/api/spaces" && method == "GET" -> MockResponse().setBody(
                        """[{"id":"s1","name":"Legacy Space","invite_code":"OLD1"}]"""
                    )
                    path == "/api/spaces?space_id=s1" && method == "GET" -> MockResponse().setBody(
                        """{"id":"s1","name":"Legacy Space","space_md":"Desc","invite_code":"OLD1"}"""
                    )
                    path.startsWith("/api/entries") && method == "GET" -> MockResponse().setBody("[]")
                    path == "/api/spaces" && method == "PATCH" -> {
                        patchCalls.incrementAndGet()
                        MockResponse().setBody(
                            """{"id":"s1","name":"Renamed Legacy","space_md":"Desc","invite_code":"OLD1"}"""
                        )
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val startMs = Instant.parse("2026-12-07T08:00:00Z").toEpochMilli()
        val endMs = Instant.parse("2026-12-07T14:00:00Z").toEpochMilli()
        val snap = repository.loadWindow(startMs, endMs, bufferMs = 0L, refreshSpaces = true)
        assertTrue(snap is WindowTimelineSnapshot.Ready)
        assertEquals(false, (snap as WindowTimelineSnapshot.Ready).spaces.single().hasMetadataField)

        // Attempting to save a Space color on an older server MUST fail without PATCHing or reporting success
        val colorSave = repository.updateSpace(
            spaceId = "s1",
            name = null,
            spaceMd = null,
            colorChanges = mapOf(SpaceColorSlot.PRIMARY to "#64A8FF")
        )
        assertTrue(colorSave is WriteOutcome.Error)
        assertEquals(0, patchCalls.get())

        // Name-only edit still succeeds on older server
        val nameSave = repository.updateSpace(
            spaceId = "s1",
            name = "Renamed Legacy",
            spaceMd = null,
            colorChanges = emptyMap()
        )
        assertTrue(nameSave is WriteOutcome.Success)
        assertEquals(1, patchCalls.get())
    }
}
