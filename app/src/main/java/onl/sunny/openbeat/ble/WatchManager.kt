package onl.sunny.openbeat.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import onl.sunny.openbeat.BuildConfig
import onl.sunny.openbeat.protocol.GattException
import onl.sunny.openbeat.protocol.WatchInfo
import onl.sunny.openbeat.protocol.WatchProtocol
import onl.sunny.openbeat.protocol.WatchScreen
import onl.sunny.openbeat.protocol.WatchSession
import onl.sunny.openbeat.stats.StatsStore
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit

data class FoundWatch(val address: String, val name: String, val rssi: Int, val protocol: WatchProtocol?)

data class PairedWatch(
    val address: String,
    val name: String,
    val protocol: WatchProtocol,
    /** Remembered from the last connection, so a face can be designed without the watch nearby. */
    val screen: WatchScreen? = null,
)

sealed interface FaceTransfer {
    data class Sending(val percent: Int) : FaceTransfer
    data object Done : FaceTransfer
    data class Failed(val reason: String) : FaceTransfer
}

sealed interface Link {
    data object Idle : Link
    data class Connecting(val name: String, val step: String) : Link
    data class Connected(val info: WatchInfo) : Link
    data class Waiting(val reason: String) : Link
    data class Failed(val reason: String) : Link
}

data class WatchState(
    val paired: PairedWatch? = null,
    val link: Link = Link.Idle,
    val scanning: Boolean = false,
    val found: List<FoundWatch> = emptyList(),
    val scanError: String? = null,
    val log: List<String> = emptyList(),
    val syncing: Boolean = false,
    val lastSync: LocalDateTime? = null,
    val syncError: String? = null,
    val face: FaceTransfer? = null,
)

/** Owns scanning, pairing and the connection. Lives as long as the app process. */
@SuppressLint("MissingPermission") // The UI only calls in once permissions are granted.
class WatchManager(private val context: Context, private val store: StatsStore) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs = context.getSharedPreferences("watch", Context.MODE_PRIVATE)
    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    private val _state = MutableStateFlow(WatchState(paired = loadPaired()))
    val state = _state.asStateFlow()

    private val foreground = MutableStateFlow(false)
    private var scanJob: Job? = null
    private var linkJob: Job? = null
    private val syncRequests = Channel<Unit>(Channel.CONFLATED)
    private var pendingFace: ByteArray? = null

    val bluetoothOn: Boolean get() = adapter?.isEnabled == true

    fun setForeground(value: Boolean) {
        foreground.value = value
        if (!value) return stopScan()
        val last = _state.value.lastSync
        if (last != null && last.plusMinutes(SYNC_AGE_MIN) < LocalDateTime.now()) sync()
    }

    // --- Scanning -------------------------------------------------------------------------

    fun startScan() {
        if (scanJob?.isActive == true) return
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) {
            _state.update { it.copy(scanError = "Bluetooth is off") }
            return
        }
        _state.update { it.copy(scanning = true, found = emptyList(), scanError = null, link = Link.Idle) }
        scanJob = scope.launch {
            val callback = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) = onFound(result)
                override fun onScanFailed(errorCode: Int) {
                    _state.update { it.copy(scanError = "Scan failed (code $errorCode)") }
                    stopScan()
                }
            }
            try {
                val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
                scanner.startScan(null, settings, callback)
                delay(SCAN_MS)
                _state.update {
                    if (it.found.isEmpty()) it.copy(scanError = "Nothing found. Wake the watch and hold it close.") else it
                }
            } finally {
                // Throws if Bluetooth was switched off meanwhile, which ends the scan anyway.
                runCatching { scanner.stopScan(callback) }
                _state.update { it.copy(scanning = false) }
            }
        }
    }

    fun stopScan() {
        scanJob?.cancel()
        scanJob = null
    }

    private fun onFound(result: ScanResult) {
        val record = result.scanRecord
        val protocol = WatchProtocol.fromAdvert(
            record?.bytes ?: ByteArray(0),
            record?.serviceUuids.orEmpty().map { it.uuid },
        )
        val name = record?.deviceName ?: result.device.name
        if (name.isNullOrBlank() && protocol == null) return
        _state.update { state ->
            val old = state.found.find { it.address == result.device.address }
            val watch = FoundWatch(
                address = result.device.address,
                name = name?.takeIf { it.isNotBlank() } ?: old?.name ?: "Unnamed watch",
                rssi = result.rssi,
                // The scan response can arrive separately and lack the identifying bytes.
                protocol = protocol ?: old?.protocol,
            )
            state.copy(found = if (old == null) state.found + watch else state.found.map { if (it === old) watch else it })
        }
    }

    // --- Pairing and connecting -----------------------------------------------------------

    fun pair(watch: FoundWatch) {
        stopScan()
        linkJob?.cancel()
        _state.update { it.copy(log = emptyList()) }
        linkJob = scope.launch { run(watch.address, watch.name, firstTime = true) }
    }

    /** Reconnects to the paired watch unless that is already happening. */
    fun connect() {
        val paired = _state.value.paired ?: return
        if (linkJob?.isActive == true) return
        linkJob = scope.launch { run(paired.address, paired.name, firstTime = false) }
    }

    /** Fetches new data from the watch, if it is connected. */
    fun sync() {
        if (_state.value.link is Link.Connected) syncRequests.trySend(Unit)
    }

    /** Sends a watch face once any running sync is done, replacing the one on the watch. */
    fun sendFace(file: ByteArray) {
        if (_state.value.link !is Link.Connected || _state.value.face is FaceTransfer.Sending) return
        pendingFace = file
        _state.update { it.copy(face = FaceTransfer.Sending(0)) }
        syncRequests.trySend(Unit)
    }

    fun clearFaceResult() = _state.update { if (it.face is FaceTransfer.Sending) it else it.copy(face = null) }

    fun forget() {
        linkJob?.cancel()
        prefs.edit { clear() }
        _state.value = WatchState()
    }

    private suspend fun run(address: String, name: String, firstTime: Boolean) {
        var everConnected = !firstTime
        var failures = 0
        while (true) {
            val reason = try {
                session(address, name) {
                    everConnected = true
                    failures = 0
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: NotAWatchException) {
                log(e.message.orEmpty())
                _state.update { it.copy(link = Link.Failed(e.message.orEmpty())) }
                return
            } catch (e: GattException) {
                e.message ?: "Connection failed"
            } catch (_: SecurityException) {
                _state.update { it.copy(link = Link.Failed("Bluetooth permission was removed")) }
                return
            }
            log(reason)
            failures++
            // Android often fails a first connection for no good reason, so retry before giving up.
            if (!everConnected && failures >= PAIR_ATTEMPTS) {
                _state.update { it.copy(link = Link.Failed(reason)) }
                return
            }
            if (everConnected) _state.update { it.copy(link = Link.Waiting(reason)) }
            delay(RETRY_DELAYS_MS[(failures - 1).coerceIn(RETRY_DELAYS_MS.indices)])
            foreground.first { it }
        }
    }

    /** Runs one connection from start to finish and returns why it ended. */
    private suspend fun session(address: String, name: String, onReady: () -> Unit): String {
        fun step(text: String) {
            log(text)
            _state.update { it.copy(link = Link.Connecting(name, text)) }
        }

        val device = adapter?.takeIf { it.isEnabled }?.getRemoteDevice(address)
            ?: throw GattException("Bluetooth is off")
        val gatt = GattConnection(context, device, ::log)
        try {
            step("Connecting")
            gatt.open(SETTLE_MS)
            val protocol = WatchProtocol.fromCharacteristics(gatt.characteristics)
                ?: throw NotAWatchException()
            step("Setting up (${protocol.label})")
            val watch = protocol.open(gatt)
            watch.initialise()
            step("Setting the time")
            watch.syncTime(LocalDateTime.now())
            step("Reading watch details")
            val info = watch.readInfo()
            // A real answer is the proof that the watch accepted us, so insist on one.
            if (info.batteryPercent == null && info.firmware == null) {
                throw GattException("The watch connected but did not reply")
            }
            onReady()
            savePaired(PairedWatch(address, name, protocol, info.screen ?: loadPaired()?.takeIf { it.address == address }?.screen))
            _state.update { it.copy(link = Link.Connected(info)) }
            log("Ready")
            return coroutineScope {
                val syncer = launch {
                    syncRequests.tryReceive() // Left over from an earlier connection.
                    do {
                        val face = pendingFace
                        pendingFace = null
                        if (face != null) sendFace(watch, face) else sync(watch)
                    } while (syncRequests.receiveCatching().isSuccess)
                }
                gatt.awaitClosed().also { syncer.cancel() }
            }
        } finally {
            gatt.close()
            pendingFace = null
            _state.update { if (it.face is FaceTransfer.Sending) it.copy(face = FaceTransfer.Failed("The watch disconnected")) else it }
        }
    }

    private suspend fun sendFace(watch: WatchSession, file: ByteArray) {
        log("Sending a watch face of ${file.size} bytes")
        val result = try {
            watch.sendFace(file) { percent ->
                _state.update { if (it.face == FaceTransfer.Sending(percent)) it else it.copy(face = FaceTransfer.Sending(percent)) }
            }
            FaceTransfer.Done
        } catch (e: GattException) {
            FaceTransfer.Failed(e.message.orEmpty())
        }
        log("Watch face: $result")
        _state.update { it.copy(face = result) }
    }

    private suspend fun sync(watch: WatchSession) {
        _state.update { it.copy(syncing = true, syncError = null) }
        val error = try {
            val history = watch.readHistory(LocalDateTime.now())
            if (history != null) store.save(history)
            when {
                history == null -> "Stats are not supported for this watch yet"
                !history.isComplete ->
                    "Some data did not arrive. Sync again to retry."
                else -> null
            }
        } catch (e: GattException) {
            "Sync stopped: ${e.message}"
        } finally {
            _state.update { it.copy(syncing = false) }
        }
        log(error ?: "Synced")
        _state.update { it.copy(syncError = error, lastSync = if (error == null) LocalDateTime.now() else it.lastSync) }
    }

    // --- Storage and log ------------------------------------------------------------------

    private fun savePaired(watch: PairedWatch) {
        prefs.edit {
            putString("address", watch.address)
            putString("name", watch.name)
            putString("protocol", watch.protocol.name)
            putString("screen", watch.screen?.run { listOf(width, height, if (round) 1 else 0, maxFaceBytes, formatLevel, faceSlots, cornerRadius).joinToString(",") })
        }
        _state.update { it.copy(paired = watch) }
    }

    private fun loadPaired(): PairedWatch? {
        val address = prefs.getString("address", null) ?: return null
        val protocol = WatchProtocol.entries.find { it.name == prefs.getString("protocol", null) } ?: return null
        val s = prefs.getString("screen", null)?.split(",")?.mapNotNull(String::toIntOrNull)?.takeIf { it.size == 7 }
        val screen = s?.let { WatchScreen(it[0], it[1], it[2] == 1, it[3], it[4], it[5], it[6], current = null) }
        return PairedWatch(address, prefs.getString("name", null) ?: address, protocol, screen)
    }

    /** Kept in memory only, so the user can copy it when something goes wrong. */
    private fun log(message: String) {
        if (BuildConfig.DEBUG) Log.d("OpenBeat", message)
        val time = LocalTime.now().truncatedTo(ChronoUnit.MILLIS)
        _state.update { it.copy(log = (it.log + "$time $message").takeLast(LOG_LINES)) }
    }

    private class NotAWatchException : Exception("This device is not a supported watch")

    private companion object {
        const val SCAN_MS = 15_000L
        const val SYNC_AGE_MIN = 5L
        const val PAIR_ATTEMPTS = 3
        const val LOG_LINES = 200

        /** Pause between connecting and discovery. The longer of the two the beatXP app uses. */
        const val SETTLE_MS = 1_600L
        val RETRY_DELAYS_MS = longArrayOf(1_000, 3_000, 10_000, 30_000, 60_000)
    }
}
