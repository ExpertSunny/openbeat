package onl.sunny.openbeat.protocol

import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * Moyoung (DaFit) wire format.
 *
 * Every command is `FE EA <version> <length> <command> <payload...>`, where length counts the
 * whole frame. Frames are split into chunks that fit the MTU and written to fee2; replies
 * arrive the same way on fee3.
 */
object Moyoung {
    val SERVICE = uuid16(0xfeea)
    val COMMAND_OUT = CharId(SERVICE, uuid16(0xfee2))
    val COMMAND_IN = CharId(SERVICE, uuid16(0xfee3))
    private val STEPS = CharId(SERVICE, uuid16(0xfee1))
    private val ECG_1 = CharId(SERVICE, uuid16(0xfee7))
    private val ECG_2 = CharId(SERVICE, uuid16(0xfee8))
    private val HEART_RATE = CharId(uuid16(0x180d), uuid16(0x2a37))

    val MANUFACTURER = CharId(uuid16(0x180a), uuid16(0x2a29))
    val FIRMWARE = CharId(uuid16(0x180a), uuid16(0x2a28))
    val BATTERY = CharId(uuid16(0x180f), uuid16(0x2a19))

    /** Subscription order used by the original app. */
    val NOTIFY_ORDER = listOf(COMMAND_IN, HEART_RATE, ECG_1, ECG_2, STEPS)

    const val CMD_SYNC_TIME = 0x31
    const val CMD_HELLO = 0x5a

    /** Chunk size before any MTU negotiation, and permanently on V1 watches. */
    const val DEFAULT_CHUNK = 20

    fun frame(command: Int, payload: ByteArray, chunkSize: Int): ByteArray {
        val length = payload.size + 5
        require(length <= 0x1ff) { "Payload too long: ${payload.size}" }
        val version = if (chunkSize == DEFAULT_CHUNK) {
            require(length <= 0xff) { "Payload too long for a V1 frame: ${payload.size}" }
            0x10
        } else {
            0x20 or (length shr 8)
        }
        return byteArrayOf(0xfe.toByte(), 0xea.toByte(), version.toByte(), length.toByte(), command.toByte()) + payload
    }

    /** Usable chunk size for an MTU: 3 bytes of ATT overhead, rounded down to a multiple of 4. */
    fun chunkSizeForMtu(mtu: Int): Int = ((mtu - 3) / 4 * 4).coerceAtLeast(DEFAULT_CHUNK)

    /**
     * The watch counts seconds as if its wall clock were always in GMT+8, so the *local* time is
     * encoded with that fixed offset, followed by the offset itself.
     */
    fun timePayload(now: LocalDateTime): ByteArray {
        val seconds = now.toEpochSecond(ZoneOffset.ofHours(8))
        return byteArrayOf(
            (seconds shr 24).toByte(), (seconds shr 16).toByte(), (seconds shr 8).toByte(), seconds.toByte(),
            8,
        )
    }
}

class MoyoungSession(private val link: GattLink) : WatchSession {
    private var chunkSize = Moyoung.DEFAULT_CHUNK
    private var isV1 = true

    override suspend fun initialise() {
        for (id in Moyoung.NOTIFY_ORDER) {
            if (id !in link.characteristics) continue
            try {
                link.enableNotifications(id)
            } catch (e: GattStatusException) {
                // Only the command channel is essential; the rest are optional sensors.
                if (id == Moyoung.COMMAND_IN) throw e
            }
        }
        delay(300)

        val manufacturer = readOrNull(Moyoung.MANUFACTURER)?.toCleanText()
        isV1 = manufacturer != "MOYOUNG-V2" && manufacturer != "MOYOUNG-V3"
        send(Moyoung.CMD_HELLO, byteArrayOf(0))
        if (!isV1) chunkSize = Moyoung.chunkSizeForMtu(link.requestMtu(512))
    }

    override suspend fun syncTime(now: LocalDateTime) = send(Moyoung.CMD_SYNC_TIME, Moyoung.timePayload(now))

    override suspend fun readInfo() = WatchInfo(
        batteryPercent = readOrNull(Moyoung.BATTERY)?.firstOrNull()?.let { (it.toInt() and 0xff).coerceAtMost(100) },
        firmware = readOrNull(Moyoung.FIRMWARE)?.toCleanText(),
    )

    private suspend fun send(command: Int, payload: ByteArray) {
        for (chunk in Moyoung.frame(command, payload, chunkSize).asList().chunked(chunkSize)) {
            link.write(Moyoung.COMMAND_OUT, chunk.toByteArray(), withResponse = !isV1)
        }
        // The original app leaves this gap so the watch can process the command.
        delay(200)
    }

    private suspend fun readOrNull(id: CharId): ByteArray? {
        if (id !in link.characteristics) return null
        return try {
            link.read(id)
        } catch (_: GattStatusException) {
            null
        }
    }
}
