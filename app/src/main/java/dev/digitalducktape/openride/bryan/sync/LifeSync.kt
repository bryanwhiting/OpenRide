package dev.digitalducktape.openride.bryan.sync

import android.content.Context
import android.util.Log
import dev.digitalducktape.openride.AppContainer
import dev.digitalducktape.openride.bryan.trial.TimeTrialStore
import dev.digitalducktape.openride.bryan.trial.TrialResult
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

@Serializable
data class SyncBody(val rides: List<SyncRide>, val trials: List<TrialResult>)

/** What goes in a sync, apart from the sending of it, so it can be unit-tested. */
object LifeSyncPayload {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Everything is sent every time; Life keeps only what it has not seen. Rides imported from a
     * Peloton account carry no power readings ([Ride.maxPower] is 0) and are left out: they were
     * never ridden here, and Life may already have them.
     */
    fun body(rides: List<Ride>, trials: List<TrialResult>): SyncBody = SyncBody(
        rides = rides
            .filter { it.maxPower > 0 && it.durationSec > 0 }
            .sortedBy { it.startEpochMs }
            .map { SyncRide(it.profileId, it.startEpochMs, it.durationSec, it.outputKj, it.avgPower, it.maxPower) },
        trials = trials,
    )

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
        scope.launch {
            store.load()
            appContainer.activeProfile.filterNotNull()
                .flatMapLatest { appContainer.rideRepository.observeHistory(it.id) }
                .combine(store.results) { rides, trials -> LifeSyncPayload.body(rides, trials) }
                .collectLatest { body ->
                    delay(SETTLE_MS)
                    send(config, body)
                }
        }
    }

    /** Tries until it gets through or runs out of retries; a newer change cancels and replaces it. */
    private suspend fun send(config: LifeSyncConfig, body: SyncBody) {
        if (body.rides.isEmpty() && body.trials.isEmpty()) return
        val payload = LifeSyncPayload.encode(body).toByteArray(Charsets.UTF_8)
        for (wait in listOf(0L) + RETRY_AFTER_MS) {
            delay(wait)
            if (config.hosts.any { post(it, config, payload) }) {
                Log.i(TAG, "Sent ${body.rides.size} ride(s), ${body.trials.size} trial(s)")
                return
            }
        }
        Log.w(TAG, "Could not reach Life; will try again after the next ride")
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
