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
import com.example.data.model.SpaceMember
import com.example.domain.EntryValidator
import com.example.domain.SpaceColorHelper
import com.example.domain.SpaceColorSlot
import com.example.domain.SearchRangeProgress
import com.example.domain.TimelineEngine
import com.example.domain.TimelineRecord
import com.example.domain.ValidatedEntryInput
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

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

    private val cachedSortedRecordsLock = Any()
    private val readyChunkIndices = ConcurrentHashMap.newKeySet<Long>()
    @Volatile
    private var hasResolvedSpacesOnce = false

    @Volatile
    private var latestViewportCenterChunk: Long = 0L

    @Volatile
    private var totalEvictedChunks: Int = 0

    suspend fun getProfile(): Profile = api.getProfile()

    fun isRangeLoadedSync(rangeStartMs: Long, rangeEndMs: Long): Boolean {
        if (!hasResolvedSpacesOnce) return false
        val safeEnd = max(rangeStartMs, rangeEndMs)
        val minChunk = chunkIndexFor(rangeStartMs)
        val maxChunk = chunkIndexFor(safeEnd)
        for (c in minChunk..maxChunk) {
            if (!readyChunkIndices.contains(c)) return false
        }
        return true
    }

    suspend fun clearTimelineCache() {
        cacheMutex.withLock {
            cachedSpaces = null
            hasResolvedSpacesOnce = false
            loadedChunks.clear()
            readyChunkIndices.clear()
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
     * Ensures chunks intersecting [visibleStartMs - bufferMs, visibleEndMs + bufferMs] AND any
     * [requiredStartMs, requiredEndMs] range (such as the active local day) are loaded,
     * coalescing duplicate requests and protecting required chunks from eviction.
     */
    suspend fun loadWindow(
        visibleStartMs: Long,
        visibleEndMs: Long,
        bufferMs: Long = DEFAULT_BUFFER_MS,
        refreshSpaces: Boolean = false,
        forceReloadVisible: Boolean = false,
        requiredStartMs: Long? = null,
        requiredEndMs: Long? = null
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
        val effectiveStart = if (requiredStartMs != null) min(bufferedStart, requiredStartMs) else bufferedStart
        val effectiveEnd = if (requiredEndMs != null) max(bufferedEnd, requiredEndMs) else bufferedEnd
        val firstChunk = chunkIndexFor(effectiveStart)
        val lastChunk = chunkIndexFor(effectiveEnd)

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
        direction: Int,
        requiredStartMs: Long? = null,
        requiredEndMs: Long? = null
    ): WindowTimelineSnapshot? = coroutineScope {
        val spaces = cacheMutex.withLock { cachedSpaces } ?: return@coroutineScope null
        if (spaces.isEmpty()) return@coroutineScope null

        val bufferedStart = visibleStartMs - bufferMs
        val bufferedEnd = visibleEndMs + bufferMs
        val protectedStart = if (requiredStartMs != null) min(bufferedStart, requiredStartMs) else bufferedStart
        val protectedEnd = if (requiredEndMs != null) max(bufferedEnd, requiredEndMs) else bufferedEnd
        val firstBuffered = chunkIndexFor(bufferedStart)
        val lastBuffered = chunkIndexFor(bufferedEnd)
        val protectedMin = chunkIndexFor(protectedStart)
        val protectedMax = chunkIndexFor(protectedEnd)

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
                    protectedMinChunk = protectedMin,
                    protectedMaxChunk = protectedMax
                )
            }
        }.awaitAll()

        cacheMutex.withLock {
            evictDistantChunksLocked(
                centerChunk = latestViewportCenterChunk,
                protectedMinChunk = protectedMin,
                protectedMaxChunk = protectedMax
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
            hasResolvedSpacesOnce = true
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
            if (!allSpacesFailed) {
                readyChunkIndices.add(chunkIdx)
            } else {
                readyChunkIndices.remove(chunkIdx)
            }
        }
    }

    private fun removeChunkLocked(chunkIdx: Long) {
        readyChunkIndices.remove(chunkIdx)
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
        endIso: String,
        maxPages: Int = MAX_PAGES_PER_SPACE
    ): List<EntryItem> {
        val collected = mutableListOf<EntryItem>()
        val seenIds = HashSet<String>()
        var offset = 0
        for (pageIndex in 0 until maxPages) {
            val page = api.listEntriesPage(
                spaceId = spaceId,
                startIso = startIso,
                endIso = endIso,
                limit = PAGE_LIMIT,
                offset = offset
            )
            var newlyAdded = 0
            for (item in page) {
                if (seenIds.add(item.id)) {
                    collected.add(item)
                    newlyAdded++
                }
            }
            if (page.size < PAGE_LIMIT || newlyAdded == 0) {
                break
            }
            offset += PAGE_LIMIT
        }
        return collected
    }

    /**
     * Searches entries in [rangeStartMs, rangeEndMs] across all accessible [spacesOverride] (or resolved
     * spaces), reusing already cached non-failed chunks and fetching only missing chunk intervals.
     * Respects the backend's 90-day query limit by splitting missing intervals into <= 89-day slices,
     * paginates per Space/slice, deduplicates by entry ID, and emits partial results progressively.
     */
    fun searchEntriesInRange(
        rangeStartMs: Long,
        rangeEndMs: Long,
        spacesOverride: List<Space>? = null
    ): Flow<SearchRangeProgress> = channelFlow {
        val safeStart = min(rangeStartMs, rangeEndMs)
        val safeEnd = max(rangeStartMs, rangeEndMs)

        val spaces = try {
            spacesOverride?.takeIf { it.isNotEmpty() } ?: resolveSpaces(refreshSpaces = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthExpiredException) {
            throw e
        } catch (e: Exception) {
            send(
                SearchRangeProgress(
                    records = emptyList(),
                    failedSpaces = listOf(
                        SpaceLoadFailure(
                            spaceId = "__spaces__",
                            spaceName = "Spaces",
                            reason = e.message ?: "Unable to load spaces."
                        )
                    ),
                    isLoading = false,
                    completedSpaces = 0,
                    totalSpaces = 0
                )
            )
            return@channelFlow
        }

        if (spaces.isEmpty()) {
            send(SearchRangeProgress(isLoading = false, completedSpaces = 0, totalSpaces = 0))
            return@channelFlow
        }

        val targetSpaceIds = spaces.mapTo(HashSet(spaces.size)) { it.id }
        val dedupedById = LinkedHashMap<String, TimelineRecord>()
        val missingSlicesBySpace = LinkedHashMap<Space, List<Pair<Long, Long>>>()

        cacheMutex.withLock {
            for (rec in entriesById.values) {
                if (rec.spaceEntry.entry.space_id !in targetSpaceIds) continue
                val overlaps = if (rec.isZeroDuration) {
                    rec.startMs in safeStart..safeEnd
                } else {
                    rec.endMs >= safeStart && rec.startMs <= safeEnd
                }
                if (overlaps) {
                    dedupedById[rec.spaceEntry.entry.id] = rec
                }
            }

            val firstChunk = chunkIndexFor(safeStart)
            val lastChunk = chunkIndexFor(safeEnd)
            for (space in spaces) {
                val slices = mutableListOf<Pair<Long, Long>>()
                var runStartChunk: Long? = null
                var runEndChunk: Long = 0L

                fun flushChunkRun(rStart: Long, rEnd: Long) {
                    val subStart = max(safeStart, chunkStartMs(rStart))
                    val subEnd = min(safeEnd, chunkEndMs(rEnd) - 1L).coerceAtLeast(subStart)
                    var cursor = subStart
                    while (cursor <= subEnd) {
                        val windowEnd = min(subEnd, cursor + MAX_SEARCH_API_SLICE_MS)
                        slices.add(cursor to windowEnd)
                        if (windowEnd >= subEnd) break
                        cursor = windowEnd + 1L
                    }
                }

                for (c in firstChunk..lastChunk) {
                    val chunk = loadedChunks[c]
                    val spaceCoveredByChunk = chunk != null &&
                        !chunk.allSpacesFailed &&
                        chunk.failures.none { it.spaceId == space.id }
                    if (!spaceCoveredByChunk) {
                        if (runStartChunk == null) {
                            runStartChunk = c
                            runEndChunk = c
                        } else {
                            runEndChunk = c
                        }
                    } else if (runStartChunk != null) {
                        flushChunkRun(runStartChunk, runEndChunk)
                        runStartChunk = null
                    }
                }
                if (runStartChunk != null) {
                    flushChunkRun(runStartChunk, runEndChunk)
                }

                if (slices.isNotEmpty()) {
                    missingSlicesBySpace[space] = slices
                }
            }
        }

        val stateMutex = Mutex()
        val failedSpaces = mutableListOf<SpaceLoadFailure>()
        val totalSpacesToFetch = missingSlicesBySpace.size
        var completedSpaces = 0

        fun snapshotRecordsLocked(): List<TimelineRecord> {
            return dedupedById.values.sortedWith(TimelineEngine.RECORD_COMPARATOR)
        }

        if (totalSpacesToFetch == 0) {
            send(
                SearchRangeProgress(
                    records = snapshotRecordsLocked(),
                    failedSpaces = emptyList(),
                    isLoading = false,
                    completedSpaces = 0,
                    totalSpaces = 0
                )
            )
            return@channelFlow
        }

        send(
            SearchRangeProgress(
                records = snapshotRecordsLocked(),
                failedSpaces = emptyList(),
                isLoading = true,
                completedSpaces = 0,
                totalSpaces = totalSpacesToFetch
            )
        )

        val semaphore = Semaphore(MAX_CONCURRENT_SPACE_READS)
        coroutineScope {
            missingSlicesBySpace.entries.map { (space, slices) ->
                async {
                    semaphore.withPermit {
                        val fetchedEntries = mutableListOf<SpaceEntry>()
                        var failure: SpaceLoadFailure? = null
                        try {
                            for ((sliceStartMs, sliceEndMs) in slices) {
                                val startIso = Instant.ofEpochMilli(sliceStartMs).toString()
                                val endIso = Instant.ofEpochMilli(sliceEndMs).toString()
                                val items = fetchAllEntriesForSpace(
                                    spaceId = space.id,
                                    startIso = startIso,
                                    endIso = endIso,
                                    maxPages = MAX_SEARCH_PAGES_PER_SLICE
                                )
                                for (item in items) {
                                    fetchedEntries.add(SpaceEntry(entry = item, spaceName = space.name))
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: AuthExpiredException) {
                            throw e
                        } catch (e: Exception) {
                            failure = SpaceLoadFailure(
                                spaceId = space.id,
                                spaceName = space.name,
                                reason = e.message ?: "Request failed"
                            )
                        }

                        val converted = if (fetchedEntries.isNotEmpty()) {
                            TimelineEngine.toTimelineRecords(fetchedEntries)
                        } else {
                            emptyList()
                        }

                        val progress = stateMutex.withLock {
                            for (rec in converted) {
                                dedupedById[rec.spaceEntry.entry.id] = rec
                            }
                            if (failure != null) {
                                failedSpaces.add(failure)
                            }
                            completedSpaces += 1
                            SearchRangeProgress(
                                records = snapshotRecordsLocked(),
                                failedSpaces = failedSpaces.toList(),
                                isLoading = completedSpaces < totalSpacesToFetch,
                                completedSpaces = completedSpaces,
                                totalSpaces = totalSpacesToFetch
                            )
                        }
                        send(progress)
                    }
                }
            }.awaitAll()
        }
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

    suspend fun loadActionsForSpaces(spaceIds: List<String>): Map<String, List<ActionItem>> = coroutineScope {
        if (spaceIds.isEmpty()) return@coroutineScope emptyMap()
        val semaphore = Semaphore(MAX_CONCURRENT_SPACE_READS)
        val pairs = spaceIds.distinct().map { spaceId ->
            async {
                semaphore.withPermit {
                    try {
                        spaceId to api.listActions(spaceId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: AuthExpiredException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                }
            }
        }.awaitAll()
        buildMap {
            for (pair in pairs) {
                if (pair != null) {
                    put(pair.first, pair.second)
                }
            }
        }
    }

    suspend fun createAction(payload: JsonObject): WriteOutcome<ActionItem> {
        return try {
            WriteOutcome.Success(api.createAction(payload))
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthExpiredException) {
            throw e
        } catch (e: UncertainNetworkTimeoutException) {
            WriteOutcome.UncertainTimeout(e.message)
        } catch (e: Exception) {
            WriteOutcome.Error(e.message ?: "Failed to create action.")
        }
    }

    suspend fun updateAction(payload: JsonObject): WriteOutcome<ActionItem> {
        return try {
            WriteOutcome.Success(api.updateAction(payload))
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthExpiredException) {
            throw e
        } catch (e: UncertainNetworkTimeoutException) {
            WriteOutcome.UncertainTimeout(e.message)
        } catch (e: Exception) {
            WriteOutcome.Error(e.message ?: "Failed to update action.")
        }
    }

    suspend fun deleteAction(actionId: String): WriteOutcome<Unit> {
        return try {
            api.deleteAction(actionId)
            WriteOutcome.Success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthExpiredException) {
            throw e
        } catch (e: UncertainNetworkTimeoutException) {
            WriteOutcome.UncertainTimeout(e.message)
        } catch (e: Exception) {
            WriteOutcome.Error(e.message ?: "Failed to delete action.")
        }
    }

    suspend fun listSpaces(): Result<List<Space>> {
        return try {
            val spaces = api.listSpaces()
            cacheMutex.withLock { cachedSpaces = spaces }
            Result.success(spaces)
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthExpiredException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getSpace(spaceId: String): Result<Space> {
        return try {
            Result.success(api.getSpace(spaceId))
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthExpiredException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun listMembers(spaceId: String): Result<List<SpaceMember>> {
        return try {
            Result.success(api.listMembers(spaceId))
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthExpiredException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun createSpace(name: String): WriteOutcome<Space> {
        return try {
            val created = api.createSpace(name.trim())
            cacheMutex.withLock {
                cachedSpaces = cachedSpaces?.let { (it + created).distinctBy { s -> s.id } }
            }
            WriteOutcome.Success(created)
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthExpiredException) {
            throw e
        } catch (e: UncertainNetworkTimeoutException) {
            WriteOutcome.UncertainTimeout(e.message)
        } catch (e: Exception) {
            WriteOutcome.Error(e.message ?: "Failed to create space.")
        }
    }

    suspend fun updateSpace(
        spaceId: String,
        name: String?,
        spaceMd: String?,
        colorChanges: Map<SpaceColorSlot, String?> = emptyMap()
    ): WriteOutcome<Space> {
        return try {
            val updated: Space = if (colorChanges.isEmpty()) {
                // Name/description-only edit: omit metadata entirely so server preserves it.
                val payload = buildJsonObject {
                    put("space_id", spaceId)
                    if (name != null) put("name", name.trim())
                    if (spaceMd != null) put("space_md", spaceMd)
                }
                api.updateSpace(payload)
            } else {
                // Fetch latest Space metadata before writing whole-object metadata replacement.
                val latest = api.getSpace(spaceId)
                if (!latest.hasMetadataField) {
                    return WriteOutcome.Error(
                        "Space colors are not supported by this server version yet."
                    )
                }
                val mergedMetadata = SpaceColorHelper.mergeSpaceColorChanges(
                    latestMetadata = latest.metadata,
                    changes = colorChanges
                )
                val payload = buildJsonObject {
                    put("space_id", spaceId)
                    if (name != null) put("name", name.trim())
                    if (spaceMd != null) put("space_md", spaceMd)
                    put("metadata", mergedMetadata)
                }
                val patched = api.updateSpace(payload)
                if (!patched.hasMetadataField ||
                    !SpaceColorHelper.verifyColorsApplied(patched.metadata, colorChanges)
                ) {
                    return WriteOutcome.Error(
                        "Server response did not confirm Space color changes."
                    )
                }
                val verified = api.getSpace(spaceId)
                if (!verified.hasMetadataField ||
                    !SpaceColorHelper.verifyColorsApplied(verified.metadata, colorChanges)
                ) {
                    return WriteOutcome.Error(
                        "Space color update could not be verified on the server."
                    )
                }
                verified
            }

            cacheMutex.withLock {
                cachedSpaces = cachedSpaces?.map { if (it.id == updated.id) updated else it }
                if (name != null) {
                    var renamedAny = false
                    for ((id, rec) in entriesById.entries) {
                        if (rec.spaceEntry.entry.space_id == updated.id &&
                            rec.spaceEntry.spaceName != updated.name
                        ) {
                            entriesById[id] = rec.copy(
                                spaceEntry = rec.spaceEntry.copy(spaceName = updated.name)
                            )
                            renamedAny = true
                        }
                    }
                    if (renamedAny) {
                        cachedSortedRecords = null
                    }
                }
            }
            WriteOutcome.Success(updated)
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthExpiredException) {
            throw e
        } catch (e: UncertainNetworkTimeoutException) {
            WriteOutcome.UncertainTimeout(e.message)
        } catch (e: Exception) {
            WriteOutcome.Error(e.message ?: "Failed to update space.")
        }
    }

    suspend fun joinSpace(inviteCode: String): WriteOutcome<Space> {
        return try {
            val joined = api.joinSpace(inviteCode.trim())
            cacheMutex.withLock {
                cachedSpaces = cachedSpaces?.let { (it + joined).distinctBy { s -> s.id } }
                loadedChunks.clear()
                readyChunkIndices.clear()
            }
            WriteOutcome.Success(joined)
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthExpiredException) {
            throw e
        } catch (e: UncertainNetworkTimeoutException) {
            WriteOutcome.UncertainTimeout(e.message)
        } catch (e: Exception) {
            WriteOutcome.Error(e.message ?: "Failed to join space.")
        }
    }

    suspend fun leaveSpace(spaceId: String): WriteOutcome<Unit> {
        return try {
            api.leaveSpace(spaceId)
            cacheMutex.withLock {
                cachedSpaces = cachedSpaces?.filterNot { it.id == spaceId }
                val toRemove = entriesById.values
                    .filter { it.spaceEntry.entry.space_id == spaceId }
                    .map { it.spaceEntry.entry.id }
                for (id in toRemove) {
                    entriesById.remove(id)
                    entryChunkRefs.remove(id)
                }
                for ((chunkIdx, chunk) in loadedChunks) {
                    val remainingIds = chunk.entryIds.filterNot { it in toRemove }.toSet()
                    loadedChunks[chunkIdx] = chunk.copy(
                        entryIds = remainingIds,
                        failures = chunk.failures.filterNot { it.spaceId == spaceId }
                    )
                }
                cachedSortedRecords = null
            }
            WriteOutcome.Success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthExpiredException) {
            throw e
        } catch (e: UncertainNetworkTimeoutException) {
            WriteOutcome.UncertainTimeout(e.message)
        } catch (e: Exception) {
            WriteOutcome.Error(e.message ?: "Failed to leave space.")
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

    /**
     * Checks the server for an already-created Retrospect matching [input] in [input.spaceId],
     * used to reconcile uncertain timeouts or interrupted retries without creating duplicates.
     */
    suspend fun findMatchingRetrospectEntry(input: ValidatedEntryInput): EntryItem? {
        val startIso = input.startTime.minusSeconds(1L).toString()
        val endIso = input.endTime.plusSeconds(1L).toString()
        val entries = fetchAllEntriesForSpace(
            spaceId = input.spaceId,
            startIso = startIso,
            endIso = endIso,
            maxPages = 5
        )
        return entries.firstOrNull { candidate ->
            if (candidate.space_id != input.spaceId) return@firstOrNull false
            if (candidate.action_id != input.actionId) return@firstOrNull false
            if (candidate.mode != input.mode) return@firstOrNull false
            val candidateLabel = candidate.label?.trim()?.ifEmpty { null }
            if (candidateLabel != input.label) return@firstOrNull false
            val cStart = TimelineEngine.parseInstantOrNull(candidate.start_time)
            val cEnd = TimelineEngine.parseInstantOrNull(candidate.end_time)
            cStart == input.startTime && cEnd == input.endTime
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
        const val MAX_SEARCH_PAGES_PER_SLICE = 100
        const val MAX_SEARCH_API_SLICE_MS = 89L * 24L * 60L * 60L * 1000L
        const val MAX_CONCURRENT_SPACE_READS = 4

        fun chunkIndexFor(epochMs: Long): Long = Math.floorDiv(epochMs, CHUNK_DURATION_MS)
        fun chunkStartMs(chunkIndex: Long): Long = chunkIndex * CHUNK_DURATION_MS
        fun chunkEndMs(chunkIndex: Long): Long = (chunkIndex + 1L) * CHUNK_DURATION_MS
    }
}
