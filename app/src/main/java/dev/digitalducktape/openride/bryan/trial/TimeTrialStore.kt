package dev.digitalducktape.openride.bryan.trial

import android.content.Context
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * The time-trial track record, in one JSON file of its own in the app's private storage. It is
 * deliberately not in the app's Room database: that schema is upstream's, and staying out of it
 * keeps this mod from ever conflicting with an upstream migration. The cost is that the file is
 * not part of the app's own backup, and is lost if the app is uninstalled.
 */
class TimeTrialStore(
    private val file: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    @Serializable
    private data class TrackRecord(val version: Int = 1, val results: List<TrialResult> = emptyList())

    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private var loaded = false

    private val _results = MutableStateFlow<List<TrialResult>>(emptyList())

    /** Every recorded attempt, oldest first. Empty until [load] has run. */
    val results: StateFlow<List<TrialResult>> = _results.asStateFlow()

    /** Reads the file once; later calls return what is already in memory. */
    suspend fun load(): List<TrialResult> = mutex.withLock {
        if (!loaded) {
            _results.value = withContext(io) { read() }
            loaded = true
        }
        _results.value
    }

    /** Appends [result] and writes the file. Returns the attempts recorded before it. */
    suspend fun add(result: TrialResult): List<TrialResult> {
        load()
        return mutex.withLock {
            val before = _results.value
            val after = before + result
            withContext(io) { write(after) }
            _results.value = after
            before
        }
    }

    /** An unreadable file is set aside rather than overwritten, so a bad write can be recovered by hand. */
    private fun read(): List<TrialResult> {
        if (!file.exists()) return emptyList()
        return runCatching { json.decodeFromString(TrackRecord.serializer(), file.readText()).results }
            .getOrElse {
                file.renameTo(File(file.parentFile, file.name + ".unreadable"))
                emptyList()
            }
    }

    /** Writes to a temporary file first, so a crash mid-write cannot leave half a track record. */
    private fun write(results: List<TrialResult>) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(json.encodeToString(TrackRecord.serializer(), TrackRecord(results = results)))
        if (!temp.renameTo(file)) {
            file.delete()
            check(temp.renameTo(file)) { "Could not save the time-trial track record" }
        }
    }

    companion object {
        @Volatile private var instance: TimeTrialStore? = null

        /** The app's one store, so the setup screen and a ride in progress see the same record. */
        fun get(context: Context): TimeTrialStore = instance ?: synchronized(this) {
            instance ?: TimeTrialStore(File(context.applicationContext.filesDir, "bryan/time_trials.json")).also { instance = it }
        }
    }
}
