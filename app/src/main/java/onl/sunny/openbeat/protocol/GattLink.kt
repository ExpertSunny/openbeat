package onl.sunny.openbeat.protocol

import kotlinx.coroutines.flow.SharedFlow
import java.util.UUID

/** Expands a 16-bit Bluetooth UUID to its full form. */
fun uuid16(short: Int): UUID = UUID.fromString("%08x-0000-1000-8000-00805f9b34fb".format(short))

/** A characteristic together with the service that holds it. */
data class CharId(val service: UUID, val characteristic: UUID)

class Notification(val characteristic: UUID, val value: ByteArray)

/** Raised when the link breaks, times out, or the watch answers with an error status. */
open class GattException(message: String) : Exception(message)

/** One operation was rejected, but the link itself is still usable. */
class GattStatusException(message: String) : GattException(message)

/**
 * The few GATT operations the watch protocols need. Implementations run one operation at a
 * time. Keeping this free of Android types lets the handshakes be tested against a fake watch.
 */
interface GattLink {
    /** Everything the watch exposes, in discovery order. */
    val characteristics: List<CharId>
    val notifications: SharedFlow<Notification>

    suspend fun enableNotifications(id: CharId)
    suspend fun read(id: CharId): ByteArray
    suspend fun write(id: CharId, value: ByteArray, withResponse: Boolean)

    /** Returns the MTU that was actually negotiated. */
    suspend fun requestMtu(mtu: Int): Int
}

data class WatchInfo(val batteryPercent: Int?, val firmware: String?, val screen: WatchScreen? = null)

/** What the watch accepts as a custom face. [current] is the id of the downloaded face it shows, if any. */
data class WatchScreen(
    val width: Int,
    val height: Int,
    val round: Boolean,
    val maxFaceBytes: Int,
    val formatLevel: Int,
    val faceSlots: Int,
    val cornerRadius: Int,
    val current: Long?,
)

/** A watch speaking one particular protocol over an open [GattLink]. */
interface WatchSession {
    /** Subscribes to the watch and negotiates the link, in the order the watch expects. */
    suspend fun initialise()
    suspend fun syncTime(now: java.time.LocalDateTime)
    suspend fun readInfo(): WatchInfo

    /** Reads everything the watch has stored, or null if that is not supported for this watch yet. */
    suspend fun readHistory(now: java.time.LocalDateTime): WatchHistory? = null

    /** Replaces the custom watch face with [file], reporting progress in percent. Throws if the watch refuses. */
    suspend fun sendFace(file: ByteArray, onProgress: (Int) -> Unit): Unit =
        throw GattException("Watch faces are not supported for this watch yet")
}

enum class WatchProtocol(val label: String) {
    /** Moyoung / DaFit firmware (`com.crrepa` in the beatXP app). */
    MOYOUNG("Moyoung"),

    /** UTE / GloryFit firmware (`com.yc.utesdk` in the beatXP app). */
    UTE("GloryFit");

    fun open(link: GattLink): WatchSession = when (this) {
        MOYOUNG -> MoyoungSession(link)
        UTE -> UteSession(link)
    }

    companion object {
        /** Definitive check, once connected. */
        fun fromCharacteristics(characteristics: List<CharId>): WatchProtocol? = when {
            Moyoung.COMMAND_OUT in characteristics && Moyoung.COMMAND_IN in characteristics -> MOYOUNG
            Ute.COMMAND_OUT in characteristics && Ute.COMMAND_IN in characteristics -> UTE
            else -> null
        }

        /**
         * Best guess while scanning, only used to sort and label results. The beatXP app
         * tells the two hardware variants apart by the bytes 36 55 anywhere in the advert.
         */
        fun fromAdvert(scanRecord: ByteArray, serviceUuids: List<UUID>): WatchProtocol? = when {
            (0 until scanRecord.size - 1).any {
                scanRecord[it] == 0x36.toByte() && scanRecord[it + 1] == 0x55.toByte()
            } -> UTE
            Moyoung.SERVICE in serviceUuids -> MOYOUNG
            else -> null
        }
    }
}

fun ByteArray.toHex(): String = joinToString(" ") { "%02X".format(it) }

/** Firmware strings arrive as ASCII, sometimes padded with NULs. */
internal fun ByteArray.toCleanText(): String? =
    String(this, Charsets.US_ASCII).filter { it.code in 0x20..0x7e }.trim().ifEmpty { null }
