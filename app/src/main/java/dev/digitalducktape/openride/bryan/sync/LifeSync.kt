package dev.digitalducktape.openride.bryan.sync

import android.content.Context
import android.util.Log
import dev.digitalducktape.openride.AppContainer
import dev.digitalducktape.openride.bryan.trial.TimeTrialStore
import dev.digitalducktape.openride.bryan.trial.TrialResult
import dev.digitalducktape.openride.core.backup.BackupSnapshot
import dev.digitalducktape.openride.core.data.Ride
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/** Where rides are sent: the receiver beside Bryan's Life app on the home network. */
@Serializable
data class LifeSyncConfig(val hosts: List<String>, val port: Int, val token: String)

/** A saved ride as Life wants it: enough to log the day's Peloton time and output. */
@Serializable
data class SyncRide(
    val profileId: Long,
    val startEpochMs: Long,
    val durationSec: Int,
    val outputKj: Double,
    val avgPower: Int,
    val maxPower: Int,
)

/**
 * [backup] is OpenRide's own backup format, so Life can hand the whole history back as a file the
 * Profile tab's Restore takes. Every profile and ride row travels each time (they are small); the
 * per-second samples and game results only for rides Life has not yet taken ([LifeSyncPayload.backup]).
 */
@Serializable
data class SyncBody(val rides: List<SyncRide>, val trials: List<TrialResult>, val backup: BackupSnapshot? = null)

/** What goes in a sync, apart from the sending of it, so it can be unit-tested. */
object LifeSyncPayload {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Everything is sent every time; Life keeps only what it has not seen. Rides imported from a
     * Peloton account carry no power readings ([Ride.maxPower] is 0) and are left out: they were
     * never ridden here, and Life may already have them.
     */
    fun body(rides: List<Ride>, trials: List<TrialResult>, backup: BackupSnapshot? = null): SyncBody = SyncBody(
        rides = rides
            .filter { it.maxPower > 0 && it.durationSec > 0 }
            .sortedBy { it.startEpochMs }
            .map { SyncRide(it.profileId, it.startEpochMs, it.durationSec, it.outputKj, it.avgPower, it.maxPower) },
        trials = trials,
        backup = backup,
    )

    /** A ride's lasting name, the same on the bike and in Life: ids can change across a restore, this can't. */
    fun rideKey(profileId: Long, startEpochMs: Long) = "$profileId:$startEpochMs"

    /**
     * The whole [snapshot] minus profile photos, with samples and game results kept only for rides
     * whose key is not in [delivered] (those Life already has in full).
     */
    fun backup(snapshot: BackupSnapshot, delivered: Set<String>): BackupSnapshot {
        val owed = snapshot.rides.filter { rideKey(it.profileId, it.startEpochMs) !in delivered }.map { it.id }.toSet()
        return snapshot.copy(
            profiles = snapshot.profiles.map { it.copy(avatarPhotoBase64 = null) },
            samples = snapshot.samples.filter { it.rideId in owed },
            gameResults = snapshot.gameResults.filter { it.rideId in owed },
        )
    }

    /** The keys of every ride in [backup]: after Life takes it, all of them are delivered. */
    fun keys(backup: BackupSnapshot): Set<String> = backup.rides.map { rideKey(it.profileId, it.startEpochMs) }.toSet()

    fun encode(body: SyncBody): String = json.encodeToString(body)

    fun parseConfig(text: String): LifeSyncConfig? =
        runCatching { json.decodeFromString<LifeSyncConfig>(text) }.getOrNull()
            ?.takeIf { it.hosts.isNotEmpty() && it.port in 1..65535 && it.token.isNotBlank() }

    /** The whole HTTP request, written by hand (see [LifeSync.post]). */
    fun request(host: String, config: LifeSyncConfig, payload: ByteArray): ByteArray {
        val head = "POST /sync HTTP/1.1\r\n" +
            "Host: $host:${config.port}\r\n" +
            "Authorization: Bearer ${config.token}\r\n" +
            "Content-Type: application/json\r\n" +
            "Content-Length: ${payload.size}\r\n" +
            "Connection: close\r\n\r\n"
        return head.toByteArray(Charsets.US_ASCII) + payload
    }

    /** True for a `2xx` status line. */
    fun accepted(statusLine: String?): Boolean = statusLine?.split(' ')?.getOrNull(1)?.startsWith("2") == true
}

/**
 * Sends the rider's rides and time trials to Life whenever either changes, which is at the end
 * of every ride (and once at launch, to catch up on anything that did not get through). The
 * address and token come from the `bryan_sync.json` asset, which is not in the repository; a
 * build without it never sends anything.
 */
object LifeSync {
    private const val TAG = "BryanLifeSync"
    private const val ASSET = "bryan_sync.json"
    private const val PREFS = "bryan_life_sync"

    /** Keys of the rides whose samples Life has taken ([LifeSyncPayload.rideKey]). */
    private const val DELIVERED = "delivered_rides"
    private const val CONNECT_TIMEOUT_MS = 4_000
    private const val READ_TIMEOUT_MS = 20_000

    /** Let a finished ride's rows and its trial result land before sending them together. */
    private const val SETTLE_MS = 3_000L

    /** Waits between tries when the Mac cannot be reached; after the last, the next ride tries again. */
    private val RETRY_AFTER_MS = listOf(30_000L, 120_000L, 600_000L, 1_800_000L)

    private val started = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start(context: Context, appContainer: AppContainer) {
        if (!started.compareAndSet(false, true)) return
        val app = context.applicationContext
        val config = runCatching { app.assets.open(ASSET).bufferedReader().use { it.readText() } }
            .getOrNull()?.let(LifeSyncPayload::parseConfig)
        if (config == null) {
            Log.i(TAG, "No $ASSET in this build: rides stay on the bike")
            return
        }
        val store = TimeTrialStore.get(app)
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        scope.launch {
            store.load()
            appContainer.activeProfile.filterNotNull()
                .flatMapLatest { appContainer.rideRepository.observeHistory(it.id) }
                .combine(store.results) { rides, trials -> rides to trials }
                .collectLatest { (rides, trials) ->
                    delay(SETTLE_MS)
                    val delivered = prefs.getStringSet(DELIVERED, emptySet()).orEmpty()
                    val backup = runCatching { LifeSyncPayload.backup(appContainer.backupRepository.createSnapshot(), delivered) }
                        .onFailure { Log.w(TAG, "Couldn't read the rides for Life's backup: ${it.message}") }
                        .getOrNull()
                    if (send(config, LifeSyncPayload.body(rides, trials, backup)) && backup != null) {
                        prefs.edit().putStringSet(DELIVERED, delivered + LifeSyncPayload.keys(backup)).apply()
                    }
                }
        }
    }

    /** Tries until it gets through or runs out of retries; a newer change cancels and replaces it. True once Life took it. */
    private suspend fun send(config: LifeSyncConfig, body: SyncBody): Boolean {
        if (body.rides.isEmpty() && body.trials.isEmpty() && body.backup?.rides.isNullOrEmpty()) return false
        val payload = LifeSyncPayload.encode(body).toByteArray(Charsets.UTF_8)
        for (wait in listOf(0L) + RETRY_AFTER_MS) {
            delay(wait)
            if (config.hosts.any { post(it, config, payload) }) {
                Log.i(TAG, "Sent ${body.rides.size} ride(s), ${body.trials.size} trial(s), ${body.backup?.samples?.size ?: 0} sample(s)")
                return true
            }
        }
        Log.w(TAG, "Could not reach Life; will try again after the next ride")
        return false
    }

    /**
     * A plain socket rather than an HTTP client: the receiver is on the home network without
     * TLS, and Android's HTTP stack refuses cleartext unless the manifest (an upstream file)
     * allows it.
     */
    private fun post(host: String, config: LifeSyncConfig, payload: ByteArray): Boolean = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, config.port), CONNECT_TIMEOUT_MS)
            socket.soTimeout = READ_TIMEOUT_MS
            socket.getOutputStream().apply {
                write(LifeSyncPayload.request(host, config, payload))
                flush()
            }
            LifeSyncPayload.accepted(socket.getInputStream().bufferedReader(Charsets.US_ASCII).readLine())
        }
    }.getOrElse {
        Log.d(TAG, "$host: ${it.message}")
        false
    }
}
