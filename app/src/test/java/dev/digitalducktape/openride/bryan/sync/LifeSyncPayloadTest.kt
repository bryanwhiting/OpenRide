package dev.digitalducktape.openride.bryan.sync

import dev.digitalducktape.openride.bryan.trial.TrialResult
import dev.digitalducktape.openride.core.backup.BackupSnapshot
import dev.digitalducktape.openride.core.backup.ProfileBackup
import dev.digitalducktape.openride.core.backup.RideBackup
import dev.digitalducktape.openride.core.backup.RideSampleBackup
import dev.digitalducktape.openride.core.data.Ride
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LifeSyncPayloadTest {
    private fun ride(start: Long, durationSec: Int = 1200, maxPower: Int = 300) = Ride(
        profileId = 1, startEpochMs = start, durationSec = durationSec, avgCadence = 80, maxCadence = 100,
        avgPower = 150, maxPower = maxPower, avgResistance = 40, outputKj = 180.5, calories = null,
    )

    private val config = LifeSyncConfig(hosts = listOf("10.0.0.2"), port = 4748, token = "secret")

    @Test
    fun `rides ridden here are sent oldest first and imported summaries are left out`() {
        val body = LifeSyncPayload.body(listOf(ride(3000), ride(2000, maxPower = 0), ride(1000)), emptyList())
        assertEquals(listOf(1000L, 3000L), body.rides.map { it.startEpochMs })
        assertEquals(180.5, body.rides.first().outputKj, 0.0)
    }

    @Test
    fun `trials travel with their power`() {
        val trial = TrialResult(profileId = 1, durationMin = 5, warmupMin = 2, finishedEpochMs = 9, power = listOf(100, 200))
        val text = LifeSyncPayload.encode(LifeSyncPayload.body(emptyList(), listOf(trial)))
        assertTrue(text, text.contains("\"trials\":[{\"profileId\":1,\"durationMin\":5,\"warmupMin\":2,\"finishedEpochMs\":9,\"power\":[100,200]}]"))
    }

    @Test
    fun `the backup carries samples only for rides Life does not have yet, and no photos`() {
        fun r(id: Long, start: Long) = RideBackup(id, 1, start, 60, 80, 90, 150, 200, 40, 9.0, null)
        val snapshot = BackupSnapshot(
            exportedAtEpochMs = 0,
            profiles = listOf(ProfileBackup(1, "Bryan", "x", 0, null, null, avatarPhotoBase64 = "AAAA")),
            rides = listOf(r(1, 1000), r(2, 2000)),
            samples = listOf(RideSampleBackup(1, 0, 80, 40, 150), RideSampleBackup(2, 0, 85, 42, 160)),
        )
        val backup = LifeSyncPayload.backup(snapshot, setOf("1:1000"))
        assertEquals(2, backup.rides.size)
        assertEquals(listOf(2L), backup.samples.map { it.rideId })
        assertNull(backup.profiles.single().avatarPhotoBase64)
        assertEquals(setOf("1:1000", "1:2000"), LifeSyncPayload.keys(backup))
        assertTrue(LifeSyncPayload.encode(LifeSyncPayload.body(emptyList(), emptyList(), backup)).contains("\"backup\":{"))
    }

    @Test
    fun `config needs a host, a port and a token`() {
        assertEquals(config, LifeSyncPayload.parseConfig("""{"hosts":["10.0.0.2"],"port":4748,"token":"secret"}"""))
        assertNull(LifeSyncPayload.parseConfig("""{"hosts":[],"port":4748,"token":"secret"}"""))
        assertNull(LifeSyncPayload.parseConfig("""{"hosts":["10.0.0.2"],"port":4748,"token":" "}"""))
        assertNull(LifeSyncPayload.parseConfig("not json"))
    }

    @Test
    fun `the request carries the token and the exact length of its body`() {
        val payload = "{\"é\":1}".toByteArray(Charsets.UTF_8)
        val request = String(LifeSyncPayload.request("10.0.0.2", config, payload), Charsets.UTF_8)
        assertTrue(request.startsWith("POST /sync HTTP/1.1\r\nHost: 10.0.0.2:4748\r\n"))
        assertTrue(request.contains("Authorization: Bearer secret\r\n"))
        assertTrue(request.contains("Content-Length: ${payload.size}\r\n"))
        assertTrue(request.endsWith("\r\n\r\n{\"é\":1}"))
    }

    @Test
    fun `only a 2xx answer counts as sent`() {
        assertTrue(LifeSyncPayload.accepted("HTTP/1.1 200 OK"))
        assertFalse(LifeSyncPayload.accepted("HTTP/1.1 401 Unauthorized"))
        assertFalse(LifeSyncPayload.accepted("HTTP/1.1 502 Bad Gateway"))
        assertFalse(LifeSyncPayload.accepted(null))
    }
}
