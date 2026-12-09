package com.example.data.tracker

import com.example.domain.tracker.PersistedTrackerState
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

sealed interface TrackerLoadResult {
    data class Success(val state: PersistedTrackerState) : TrackerLoadResult
    data class UnreadablePreserved(
        val fallbackState: PersistedTrackerState,
        val message: String
    ) : TrackerLoadResult
}

sealed interface TrackerSaveResult {
    data object Success : TrackerSaveResult
    data class Failure(val message: String) : TrackerSaveResult
}

interface ActivityTrackerStore {
    fun load(): TrackerLoadResult
    fun save(state: PersistedTrackerState): TrackerSaveResult
}

class InMemoryActivityTrackerStore(
    initialState: PersistedTrackerState = PersistedTrackerState()
) : ActivityTrackerStore {
    private var state: PersistedTrackerState = initialState
    var failLoads: Boolean = false
    var failSavesCount: Int = 0

    @Synchronized
    override fun load(): TrackerLoadResult {
        if (failLoads) {
            return TrackerLoadResult.UnreadablePreserved(
                fallbackState = PersistedTrackerState(),
                message = "Existing activity history could not be read and was preserved."
            )
        }
        return TrackerLoadResult.Success(state)
    }

    @Synchronized
    override fun save(state: PersistedTrackerState): TrackerSaveResult {
        if (failSavesCount > 0) {
            failSavesCount--
            return TrackerSaveResult.Failure("Simulated write failure")
        }
        this.state = state
        return TrackerSaveResult.Success
    }
}

/**
 * Atomic, retry-safe app-private storage for activity tracker segments and run state.
 * Writes go to a temporary file, fsync, rotate existing valid state to `.bak`, and atomically
 * replace the primary file. If existing history on disk cannot be read or parsed, the primary
 * file is preserved untouched rather than overwritten with empty state.
 */
class FileActivityTrackerStore(
    private val directory: File
) : ActivityTrackerStore {

    private val primaryFile = File(directory, PRIMARY_FILE_NAME)
    private val backupFile = File(directory, BACKUP_FILE_NAME)
    private val tempFile = File(directory, TEMP_FILE_NAME)
    private val sidecarPendingFile = File(directory, PENDING_SIDECAR_FILE_NAME)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Volatile
    private var preserveUnreadablePrimary: Boolean = false

    @Synchronized
    override fun load(): TrackerLoadResult {
        if (!primaryFile.exists() && !backupFile.exists()) {
            preserveUnreadablePrimary = false
            val sidecar = readValidStateOrNull(sidecarPendingFile)
            return TrackerLoadResult.Success(sidecar ?: PersistedTrackerState())
        }

        val primaryRead = tryReadState(primaryFile)
        if (primaryRead is SingleFileRead.Ok) {
            preserveUnreadablePrimary = false
            return TrackerLoadResult.Success(primaryRead.state)
        }

        val backupRead = tryReadState(backupFile)
        if (backupRead is SingleFileRead.Ok) {
            preserveUnreadablePrimary = false
            return TrackerLoadResult.Success(backupRead.state)
        }

        // Existing primary or backup exists on disk but could not be read/parsed.
        // Preserve the existing file untouched and return any sidecar or clean state.
        preserveUnreadablePrimary = true
        val sidecar = readValidStateOrNull(sidecarPendingFile) ?: PersistedTrackerState()
        return TrackerLoadResult.UnreadablePreserved(
            fallbackState = sidecar,
            message = "Existing activity history could not be read and was preserved on disk."
        )
    }

    @Synchronized
    override fun save(state: PersistedTrackerState): TrackerSaveResult {
        return try {
            if (!directory.exists() && !directory.mkdirs()) {
                return TrackerSaveResult.Failure("Unable to create activity tracker storage directory.")
            }

            // Re-check if a previously unreadable primary file has now become readable;
            // if it is STILL unreadable, write to sidecar so we never destroy the preserved file.
            if (preserveUnreadablePrimary) {
                val retryPrimary = tryReadState(primaryFile)
                if (retryPrimary is SingleFileRead.Ok) {
                    preserveUnreadablePrimary = false
                } else {
                    writeAtomically(target = sidecarPendingFile, payload = json.encodeToString(state))
                    return TrackerSaveResult.Success
                }
            }

            val payload = json.encodeToString(state)
            if (primaryFile.exists() && tryReadState(primaryFile) is SingleFileRead.Ok) {
                copySafely(primaryFile, backupFile)
            }
            writeAtomically(target = primaryFile, payload = payload)
            if (sidecarPendingFile.exists()) {
                sidecarPendingFile.delete()
            }
            TrackerSaveResult.Success
        } catch (e: Exception) {
            if (tempFile.exists()) {
                tempFile.delete()
            }
            TrackerSaveResult.Failure(e.message ?: "Failed to save activity tracker state.")
        }
    }

    private fun writeAtomically(target: File, payload: String) {
        FileOutputStream(tempFile).use { fos ->
            fos.write(payload.toByteArray(Charsets.UTF_8))
            fos.flush()
            try {
                fos.fd.sync()
            } catch (_: IOException) {
                // Best effort sync; some virtual filesystems do not support fsync
            }
        }
        try {
            Files.move(
                tempFile.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: Exception) {
            Files.move(
                tempFile.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
        }
    }

    private fun copySafely(source: File, dest: File) {
        val bytes = source.readBytes()
        val bakTmp = File(directory, "$BACKUP_FILE_NAME.tmp")
        FileOutputStream(bakTmp).use { fos ->
            fos.write(bytes)
            fos.flush()
            try {
                fos.fd.sync()
            } catch (_: IOException) {
            }
        }
        try {
            Files.move(
                bakTmp.toPath(),
                dest.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: Exception) {
            Files.move(
                bakTmp.toPath(),
                dest.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
        }
    }

    private fun readValidStateOrNull(file: File): PersistedTrackerState? {
        return (tryReadState(file) as? SingleFileRead.Ok)?.state
    }

    private fun tryReadState(file: File): SingleFileRead {
        if (!file.exists()) return SingleFileRead.Missing
        return try {
            if (!file.canRead()) {
                return SingleFileRead.Error("File not readable")
            }
            val raw = file.readText(Charsets.UTF_8)
            if (raw.isBlank()) {
                return SingleFileRead.Error("File is empty")
            }
            val decoded = json.decodeFromString<PersistedTrackerState>(raw)
            SingleFileRead.Ok(decoded)
        } catch (e: Exception) {
            SingleFileRead.Error(e.message ?: "Corrupt or unreadable file")
        }
    }

    private sealed interface SingleFileRead {
        data class Ok(val state: PersistedTrackerState) : SingleFileRead
        data object Missing : SingleFileRead
        data class Error(val reason: String) : SingleFileRead
    }

    companion object {
        private const val PRIMARY_FILE_NAME = "activity_tracker_state.json"
        private const val BACKUP_FILE_NAME = "activity_tracker_state.json.bak"
        private const val TEMP_FILE_NAME = "activity_tracker_state.json.tmp"
        private const val PENDING_SIDECAR_FILE_NAME = "activity_tracker_pending.json"
    }
}
