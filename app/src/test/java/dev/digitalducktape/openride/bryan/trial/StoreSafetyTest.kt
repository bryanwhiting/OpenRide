package dev.digitalducktape.openride.bryan.trial

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StoreSafetyTest {
    @get:Rule val folder = TemporaryFolder()

    private fun attempt(watts: Int, at: Long = 0) =
        TrialResult(profileId = 1, durationMin = 5, warmupMin = 2, finishedEpochMs = at, power = List(300) { watts })

    @Test
    fun `a write cut off before its rename is recovered from the temporary file`() = runBlocking {
        val file = File(folder.root, "time_trials.json")
        TimeTrialStore(file, Dispatchers.Unconfined).add(attempt(200, at = 1))
        // The power cut lands between writing the new record and renaming it into place.
        file.renameTo(File(folder.root, "time_trials.json.tmp"))

        assertEquals(listOf(attempt(200, at = 1)), TimeTrialStore(file, Dispatchers.Unconfined).load())
    }

    @Test
    fun `a second unreadable record does not overwrite the first one set aside`() = runBlocking {
        val file = File(folder.root, "time_trials.json")
        file.writeText("{first")
        TimeTrialStore(file, Dispatchers.Unconfined).load()
        Thread.sleep(5)
        file.writeText("{second")
        TimeTrialStore(file, Dispatchers.Unconfined).load()

        val aside = folder.root.listFiles().orEmpty().filter { it.name.startsWith("time_trials.json.unreadable") }
        assertEquals(setOf("{first", "{second"), aside.map { it.readText() }.toSet())
    }

    @Test
    fun `cached totals never reach the file and do not change equality`() {
        val result = attempt(210)
        assertEquals(63_000L, result.joules)
        assertSame(result.toGhost(), result.toGhost())
        val text = Json.encodeToString(TrialResult.serializer(), result)
        assertFalse(text.contains("joules") || text.contains("smoothed") || text.contains("ghost"))
        assertEquals(result, Json.decodeFromString(TrialResult.serializer(), text))
    }
}
