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
import kotlinx.serialization.SerializationException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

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
            _results.value = withContext(io) {
                try {
                    read()
                } catch (e: IOException) {
                    // Could not read it at all: show nothing, and never write over what is there.
                    blocked = true
                    emptyList()
                }
            }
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

    /**
     * Swaps [old] for [new] in place and writes the file: used to add the detail an older attempt
     * was saved without. Does nothing if [old] is no longer in the record.
     */
    suspend fun replace(old: TrialResult, new: TrialResult) {
        load()
        mutex.withLock {
            val index = _results.value.indexOf(old)
            if (index < 0) return
            val after = _results.value.toMutableList().also { it[index] = new }
            withContext(io) { write(after) }
            _results.value = after
        }
    }

    /**
     * Reads the record. A file that does not parse is set aside under a name of its own (never
     * over an earlier one) so it can be recovered by hand; if it cannot be moved, nothing loads
     * and [write] refuses to replace it. A plain I/O error is thrown, not taken for corruption.
     * A finished temporary file with no record beside it (a write cut off between the two
     * steps) is taken as the record.
     */
    private fun read(): List<TrialResult> {
        val temp = tempFile()
        if (!file.exists() && temp.exists()) {
            decode(temp.readText())?.let { return it }
        }
        if (!file.exists()) return emptyList()
        return decode(file.readText()) ?: run {
            val aside = File(file.parentFile, "${file.name}.unreadable-${System.currentTimeMillis()}")
            if (!file.renameTo(aside)) blocked = true
            emptyList()
        }
    }

    private fun decode(text: String): List<TrialResult>? = try {
        json.decodeFromString(TrackRecord.serializer(), text).results
    } catch (e: SerializationException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }

    /** Set when an unreadable record could not be moved aside: writing would destroy it. */
    private var blocked = false

    private fun tempFile() = File(file.parentFile, file.name + ".tmp")

    /**
     * Writes to a temporary file, flushes it to the disk, then renames it over the record, so
     * neither a crash nor a power cut can leave half a track record. If the rename fails, the old
     * record stays as it was and this throws.
     */
    private fun write(results: List<TrialResult>) {
        if (blocked) throw IOException("The time-trial record is unreadable and could not be moved aside; not overwriting it")
        file.parentFile?.mkdirs()
        val temp = tempFile()
        FileOutputStream(temp).use { out ->
            out.write(json.encodeToString(TrackRecord.serializer(), TrackRecord(results = results)).toByteArray())
            out.fd.sync()
        }
        if (!temp.renameTo(file)) throw IOException("Could not save the time-trial track record")
    }

    companion object {
        @Volatile private var instance: TimeTrialStore? = null

        /** The app's one store, so the setup screen and a ride in progress see the same record. */
        fun get(context: Context): TimeTrialStore = instance ?: synchronized(this) {
            instance ?: TimeTrialStore(File(context.applicationContext.filesDir, "bryan/time_trials.json")).also { instance = it }
        }
    }
}
