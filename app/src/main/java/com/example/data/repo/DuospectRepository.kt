package com.example.data.repo

import com.example.data.api.DuospectApi
import com.example.data.api.UncertainNetworkTimeoutException
import com.example.data.auth.AuthExpiredException
import com.example.data.model.ActionItem
import com.example.data.model.EntryItem
import com.example.data.model.Profile
import com.example.data.model.Space
import com.example.data.model.SpaceEntry
import com.example.data.model.SpaceLoadFailure
import com.example.domain.EntryValidator
import com.example.domain.TimelineEngine
import com.example.domain.TimelineRecord
import com.example.domain.ValidatedEntryInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.time.Instant
import kotlin.math.abs

sealed interface WriteOutcome<out T> {
    data class Success<T>(val value: T) : WriteOutcome<T>
    data class UncertainTimeout(val message: String) : WriteOutcome<Nothing>
    data class Error(val message: String) : WriteOutcome<Nothing>
}

sealed interface WindowTimelineSnapshot {
    data class Ready(
        val spaces: List<Space>,
        val records: List<TimelineRecord>,
        val visibleFailures: List<SpaceLoadFailure>,
        val visibleAllFailedError: String?,
        val retainedChunkCount: Int,
        val evictedChunkCount: Int
    ) : WindowTimelineSnapshot

    data class NoSpaces(val profile: Profile?) : WindowTimelineSnapshot

    data class SpacesFailure(val message: String) : WindowTimelineSnapshot
}

private data class ChunkCacheEntry(
    val chunkIndex: Long,
    val entryIds: Set<String>,
    val failures: List<SpaceLoadFailure>,
    val allSpacesFailed: Boolean,
    val allFailedReason: String?
)

class DuospectRepository(
    private val api: DuospectApi,
    private val maxRetainedChunks: Int = DEFAULT_MAX_RETAINED_CHUNKS
) {
    private val cacheMutex = Mutex()
    private var cachedSpaces: List<Space>? = null
    private val loadedChunks = LinkedHashMap<Long, ChunkCacheEntry>()
    private val inFlightChunks = HashMap<Long, CompletableDeferred<ChunkCacheEntry?>>()
    private val entriesById = HashMap<String, TimelineRecord>()
    private val entryChunkRefs = HashMap<String, MutableSet<Long>>()
    private var cachedSortedRecords: List<TimelineRecord>? = null

    @Volatile
    private var latestViewportCenterChunk: Long = 0L

    @Volatile
    private var totalEvictedChunks: Int = 0

    suspend fun getProfile(): Profile = api.getProfile()

    suspend fun clearTimelineCache() {
        cacheMutex.withLock {
            cachedSpaces = null
            loadedChunks.clear()
            inFlightChunks.values.forEach { it.cancel() }
            inFlightChunks.clear()
            entriesById.clear()
            entryChunkRefs.clear()
            cachedSortedRecords = null
            totalEvictedChunks = 0
        }
    }

    suspend fun areChunksLoaded(rangeStartMs: Long, rangeEndMs: Long): Boolean {
        val minChunk = chunkIndexFor(rangeStartMs)
        val maxChunk = chunkIndexFor(rangeEndMs)
        return cacheMutex.withLock {
            if (cachedSpaces == null) return@withLock false
            for (c in minChunk..maxChunk) {
                val entry = loadedChunks[c]
                if (entry == null || entry.allSpacesFailed) {
                    return@withLock false
                }
            }
            true
        }
    }

    suspend fun invalidateChunksInRange(startMs: Long, endMs: Long) {
        val minChunk = chunkIndexFor(startMs)
        val maxChunk = chunkIndexFor(endMs)
        cacheMutex.withLock {
            for (chunkIdx in minChunk..maxChunk) {
                removeChunkLocked(chunkIdx)
            }
        }
    }

    suspend fun currentSnapshot(
        visibleStartMs: Long,
        visibleEndMs: Long
    ): WindowTimelineSnapshot? {
        return cacheMutex.withLock {
            val spaces = cachedSpaces ?: return@withLock null
            if (spaces.isEmpty()) return@withLock WindowTimelineSnapshot.NoSpaces(null)
            buildSnapshotLocked(spaces, visibleStartMs, visibleEndMs)
        }
    }

    /**
     * Ensures chunks intersecting [visibleStartMs - bufferMs, visibleEndMs + bufferMs] are loaded,
     * coalescing any duplicate in-flight chunk requests, discarding stale chunks if the viewport
     * has moved beyond retention radius, and evicting distant chunks to keep memory bounded.
     */
    suspend fun loadWindow(
        visibleStartMs: Long,
        visibleEndMs: Long,
        bufferMs: Long = DEFAULT_BUFFER_MS,
        refreshSpaces: Boolean = false,
        forceReloadVisible: Boolean = false
    ): WindowTimelineSnapshot = coroutineScope {
        val centerMs = visibleStartMs + (visibleEndMs - visibleStartMs) / 2L
        val centerChunk = chunkIndexFor(centerMs)
        latestViewportCenterChunk = centerChunk

        val spaces = try {
            resolveSpaces(refreshSpaces)
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthExpiredException) {
            throw e
        } catch (e: Exception) {
            return@coroutineScope WindowTimelineSnapshot.SpacesFailure(
                e.message ?: "Unable to load spaces. Check your connection and retry."
            )
        }

        if (spaces.isEmpty()) {
            return@coroutineScope WindowTimelineSnapshot.NoSpaces(profile = null)
        }

        val bufferedStart = visibleStartMs - bufferMs
        val bufferedEnd = visibleEndMs + bufferMs
        val firstChunk = chunkIndexFor(bufferedStart)
        val lastChunk = chunkIndexFor(bufferedEnd)

        if (forceReloadVisible) {
            cacheMutex.withLock {
                for (c in firstChunk..lastChunk) {
                    removeChunkLocked(c)
                }
            }
        }

        val chunksToEnsure = (firstChunk..lastChunk).toList()
        chunksToEnsure.map { chunkIdx ->
            async {
                ensureChunkLoaded(
                    chunkIdx = chunkIdx,
                    spaces = spaces,
                    protectedMinChunk = firstChunk,
                    protectedMaxChunk = lastChunk
                )
            }
        }.awaitAll()

        cacheMutex.withLock {
            evictDistantChunksLocked(
                centerChunk = latestViewportCenterChunk,
                protectedMinChunk = firstChunk,
                protectedMaxChunk = lastChunk
            )
            buildSnapshotLocked(spaces, visibleStartMs, visibleEndMs)
        }
    }

    /**
     * Prefetches adjacent chunks in the direction of travel (-1 earlier, +1 later, 0 both).
     * Reuses coalesced in-flight requests and respects eviction bounds.
     */
    suspend fun prefetchAdjacent(
        visibleStartMs: Long,
        visibleEndMs: Long,
        bufferMs: Long,
        direction: Int
    ): WindowTimelineSnapshot? = coroutineScope {
        val spaces = cacheMutex.withLock { cachedSpaces } ?: return@coroutineScope null
        if (spaces.isEmpty()) return@coroutineScope null

        val firstBuffered = chunkIndexFor(visibleStartMs - bufferMs)
        val lastBuffered = chunkIndexFor(visibleEndMs + bufferMs)

        val targets = when {
            direction < 0 -> listOf(firstBuffered - 1)
            direction > 0 -> listOf(lastBuffered + 1)
            else -> listOf(firstBuffered - 1, lastBuffered + 1)
        }

        targets.map { chunkIdx ->
            async {
                ensureChunkLoaded(
                    chunkIdx = chunkIdx,
                    spaces = spaces,
                    protectedMinChunk = firstBuffered,
                    protectedMaxChunk = lastBuffered
                )
            }
        }.awaitAll()

        cacheMutex.withLock {
            evictDistantChunksLocked(
                centerChunk = latestViewportCenterChunk,
                protectedMinChunk = firstBuffered,
                protectedMaxChunk = lastBuffered
            )
            buildSnapshotLocked(spaces, visibleStartMs, visibleEndMs)
        }
    }

    private suspend fun resolveSpaces(refreshSpaces: Boolean): List<Space> {
        if (!refreshSpaces) {
            cacheMutex.withLock { cachedSpaces }?.let { return it }
        }
        val fetched = api.listSpaces()
        cacheMutex.withLock {
            cachedSpaces = fetched
        }
        return fetched
    }

    private suspend fun ensureChunkLoaded(
        chunkIdx: Long,
        spaces: List<Space>,
        protectedMinChunk: Long,
        protectedMaxChunk: Long
    ) {
        var createdDeferred: CompletableDeferred<ChunkCacheEntry?>? = null
        val waitTarget: CompletableDeferred<ChunkCacheEntry?>? = cacheMutex.withLock {
            val cached = loadedChunks[chunkIdx]
            if (cached != null && !cached.allSpacesFailed) {
                return@withLock null
            }
            val inFlight = inFlightChunks[chunkIdx]
            if (inFlight != null) {
                return@withLock inFlight
            }
            val fresh = CompletableDeferred<ChunkCacheEntry?>()
            inFlightChunks[chunkIdx] = fresh
            createdDeferred = fresh
            fresh
        }

        if (waitTarget == null) return

        val owner = createdDeferred
        if (owner == null) {
            waitTarget.await()
            return
        }

        try {
            val loaded = fetchChunkFromNetwork(chunkIdx, spaces)
            val maxAllowedDistance = maxRetainedChunks.toLong().coerceAtLeast(3L)
            val isStale = abs(chunkIdx - latestViewportCenterChunk) > maxAllowedDistance &&
                chunkIdx !in protectedMinChunk..protectedMaxChunk

            if (!isStale) {
                commitChunk(
                    chunkIdx = chunkIdx,
                    entryIds = loaded.entryIds,
                    records = loaded.records,
                    failures = loaded.failures,
                    allSpacesFailed = loaded.allSpacesFailed,
                    allFailedReason = loaded.allFailedReason
                )
            }
            owner.complete(null)
        } catch (e: CancellationException) {
            owner.cancel(e)
            throw e
        } catch (e: AuthExpiredException) {
            owner.completeExceptionally(e)
            throw e
        } catch (e: Exception) {
            owner.completeExceptionally(e)
            throw e
        } finally {
            cacheMutex.withLock {
                if (inFlightChunks[chunkIdx] === owner) {
                    inFlightChunks.remove(chunkIdx)
                }
            }
        }
    }

    private data class FetchedChunkData(
        val entryIds: Set<String>,
        val records: List<TimelineRecord>,
        val failures: List<SpaceLoadFailure>,
        val allSpacesFailed: Boolean,
        val allFailedReason: String?
    )

    private suspend fun fetchChunkFromNetwork(
        chunkIdx: Long,
        spaces: List<Space>
    ): FetchedChunkData = coroutineScope {
        val startIso = Instant.ofEpochMilli(chunkStartMs(chunkIdx)).toString()
        val endIso = Instant.ofEpochMilli(chunkEndMs(chunkIdx)).toString()
        val semaphore = Semaphore(MAX_CONCURRENT_SPACE_READS)

        val perSpace = spaces.map { space ->
            async {
                semaphore.withPermit {
                    try {
                        val entries = fetchAllEntriesForSpace(space.id, startIso, endIso)
                        Result.success(entries.map { SpaceEntry(entry = it, spaceName = space.name) })
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: AuthExpiredException) {
                        throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                }
            }
        }.awaitAll()

        val mergedSpaceEntries = mutableListOf<SpaceEntry>()
        val failures = mutableListOf<SpaceLoadFailure>()

        spaces.zip(perSpace).forEach { (space, result) ->
            result.fold(
                onSuccess = { list -> mergedSpaceEntries.addAll(list) },
                onFailure = { err ->
                    failures.add(
                        SpaceLoadFailure(
                            spaceId = space.id,
                            spaceName = space.name,
                            reason = err.message ?: "Request failed"
                        )
                    )
                }
            )
        }

        val records = TimelineEngine.toTimelineRecords(mergedSpaceEntries)
        val entryIds = records.mapTo(HashSet(records.size)) { it.spaceEntry.entry.id }
        val allFailed = failures.size == spaces.size
        FetchedChunkData(
            entryIds = entryIds,
            records = records,
            failures = failures,
            allSpacesFailed = allFailed,
            allFailedReason = if (allFailed) failures.firstOrNull()?.reason else null
        )
    }

    private suspend fun commitChunk(
        chunkIdx: Long,
        entryIds: Set<String>,
        records: List<TimelineRecord>,
        failures: List<SpaceLoadFailure>,
        allSpacesFailed: Boolean,
        allFailedReason: String?
    ) {
        cacheMutex.withLock {
            removeChunkLocked(chunkIdx)
            for (record in records) {
                val id = record.spaceEntry.entry.id
                entriesById[id] = record
                entryChunkRefs.getOrPut(id) { HashSet() }.add(chunkIdx)
            }
            if (records.isNotEmpty()) {
                cachedSortedRecords = null
            }
            loadedChunks[chunkIdx] = ChunkCacheEntry(
                chunkIndex = chunkIdx,
                entryIds = entryIds,
                failures = failures,
                allSpacesFailed = allSpacesFailed,
                allFailedReason = allFailedReason
            )
        }
    }

    private fun removeChunkLocked(chunkIdx: Long) {
        val old = loadedChunks.remove(chunkIdx) ?: return
        var modified = false
        for (id in old.entryIds) {
            val refs = entryChunkRefs[id] ?: continue
            refs.remove(chunkIdx)
            if (refs.isEmpty()) {
                entryChunkRefs.remove(id)
                entriesById.remove(id)
                modified = true
            }
        }
        if (modified) {
            cachedSortedRecords = null
        }
    }

    private fun evictDistantChunksLocked(
        centerChunk: Long,
        protectedMinChunk: Long,
        protectedMaxChunk: Long
    ) {
        if (loadedChunks.size <= maxRetainedChunks) return
        val candidates = loadedChunks.keys
            .filter { it !in protectedMinChunk..protectedMaxChunk }
            .sortedByDescending { abs(it - centerChunk) }

        var toEvict = loadedChunks.size - maxRetainedChunks
        for (chunkIdx in candidates) {
            if (toEvict <= 0) break
            removeChunkLocked(chunkIdx)
            totalEvictedChunks++
            toEvict--
        }
    }

    private fun buildSnapshotLocked(
        spaces: List<Space>,
        visibleStartMs: Long,
        visibleEndMs: Long
    ): WindowTimelineSnapshot.Ready {
        val visFirst = chunkIndexFor(visibleStartMs)
        val visLast = chunkIndexFor(visibleEndMs)

        val visibleFailures = LinkedHashMap<String, SpaceLoadFailure>()
        var allVisibleFailed = true
        var anyVisibleChunkChecked = false
        var firstError: String? = null

        for (c in visFirst..visLast) {
            val chunk = loadedChunks[c] ?: continue
            anyVisibleChunkChecked = true
            if (!chunk.allSpacesFailed) {
                allVisibleFailed = false
            } else if (firstError == null) {
                firstError = chunk.allFailedReason
            }
            for (failure in chunk.failures) {
                visibleFailures[failure.spaceId] = failure
            }
        }

        val visibleAllFailedError = if (anyVisibleChunkChecked && allVisibleFailed && entriesById.isEmpty()) {
            firstError ?: "Failed to load entries from all spaces."
        } else {
            null
        }

        val sortedRecords = cachedSortedRecords ?: entriesById.values
            .sortedWith(TimelineEngine.RECORD_COMPARATOR)
            .also { cachedSortedRecords = it }

        return WindowTimelineSnapshot.Ready(
            spaces = spaces,
            records = sortedRecords,
            visibleFailures = if (visibleAllFailedError != null) emptyList() else visibleFailures.values.toList(),
            visibleAllFailedError = visibleAllFailedError,
            retainedChunkCount = loadedChunks.size,
            evictedChunkCount = totalEvictedChunks
        )
    }

    private suspend fun fetchAllEntriesForSpace(
        spaceId: String,
        startIso: String,
        endIso: String
    ): List<EntryItem> {
        val collected = mutableListOf<EntryItem>()
        var offset = 0
        for (pageIndex in 0 until MAX_PAGES_PER_SPACE) {
            val page = api.listEntriesPage(
                spaceId = spaceId,
                startIso = startIso,
                endIso = endIso,
                limit = PAGE_LIMIT,
                offset = offset
            )
            collected.addAll(page)
            if (page.size < PAGE_LIMIT) {
                break
            }
            offset += PAGE_LIMIT
        }
        return collected
    }

    suspend fun loadActions(spaceId: String): Result<List<ActionItem>> {
        return try {
            Result.success(api.listActions(spaceId))
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthExpiredException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun createEntry(input: ValidatedEntryInput): WriteOutcome<EntryItem> {
        return try {
            val created = api.createEntry(EntryValidator.buildCreatePayload(input))
            WriteOutcome.Success(created)
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthExpiredException) {
            throw e
        } catch (e: UncertainNetworkTimeoutException) {
            WriteOutcome.UncertainTimeout(e.message)
        } catch (e: Exception) {
            WriteOutcome.Error(e.message ?: "Failed to create entry.")
        }
    }

    suspend fun updateEntry(existing: EntryItem, input: ValidatedEntryInput): WriteOutcome<EntryItem> {
        return try {
            val updated = api.updateEntry(EntryValidator.buildUpdatePayload(existing, input))
            WriteOutcome.Success(updated)
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthExpiredException) {
            throw e
        } catch (e: UncertainNetworkTimeoutException) {
            WriteOutcome.UncertainTimeout(e.message)
        } catch (e: Exception) {
            WriteOutcome.Error(e.message ?: "Failed to update entry.")
        }
    }

    suspend fun deleteEntry(entryId: String): WriteOutcome<Unit> {
        return try {
            api.deleteEntry(entryId)
            WriteOutcome.Success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthExpiredException) {
            throw e
        } catch (e: UncertainNetworkTimeoutException) {
            WriteOutcome.UncertainTimeout(e.message)
        } catch (e: Exception) {
            WriteOutcome.Error(e.message ?: "Failed to delete entry.")
        }
    }

    companion object {
        const val CHUNK_DURATION_MS = 24L * 60L * 60L * 1000L
        const val DEFAULT_BUFFER_MS = 6L * 60L * 60L * 1000L
        const val DEFAULT_MAX_RETAINED_CHUNKS = 15
        const val PAGE_LIMIT = 100
        const val MAX_PAGES_PER_SPACE = 20
        const val MAX_CONCURRENT_SPACE_READS = 4

        fun chunkIndexFor(epochMs: Long): Long = Math.floorDiv(epochMs, CHUNK_DURATION_MS)
        fun chunkStartMs(chunkIndex: Long): Long = chunkIndex * CHUNK_DURATION_MS
        fun chunkEndMs(chunkIndex: Long): Long = (chunkIndex + 1L) * CHUNK_DURATION_MS
    }
}
