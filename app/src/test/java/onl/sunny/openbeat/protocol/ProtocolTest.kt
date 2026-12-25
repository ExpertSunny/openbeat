package onl.sunny.openbeat.protocol

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.LocalDateTime

private fun hex(text: String) = text.split(" ").map { it.toInt(16).toByte() }.toByteArray()
private fun id(service: Int, characteristic: Int) = CharId(uuid16(service), uuid16(characteristic))

/** Records what is sent and plays back scripted answers. */
private class FakeWatch(
    override val characteristics: List<CharId>,
    private val reads: Map<CharId, ByteArray> = emptyMap(),
    private val replies: Map<Int, String> = emptyMap(),
    private val mtu: Int = 247,
    private val refuses: Set<CharId> = emptySet(),
) : GattLink {
    val events = mutableListOf<String>()
    override val notifications = MutableSharedFlow<Notification>(extraBufferCapacity = 16)

    private val CharId.short get() = characteristic.toString().substring(4, 8)

    override suspend fun enableNotifications(id: CharId) {
        if (id in refuses) throw GattStatusException("refused")
        events += "notify ${id.short}"
    }

    override suspend fun read(id: CharId): ByteArray {
        events += "read ${id.short}"
        return reads[id] ?: throw GattStatusException("unreadable")
    }

    override suspend fun write(id: CharId, value: ByteArray, withResponse: Boolean) {
        events += "write ${id.short} ${value.toHex()}" + if (withResponse) "" else " (no response)"
        replies[value[0].toInt() and 0xff]?.let {
            notifications.emit(Notification(Ute.COMMAND_IN.characteristic, hex(it)))
        }
    }

    override suspend fun requestMtu(mtu: Int): Int {
        events += "mtu $mtu"
        return this.mtu
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ProtocolTest {
    private val now = LocalDateTime.of(2026, 12, 25, 18, 30, 5)

    private val moyoung = listOf(
        id(0x180a, 0x2a29), id(0x180a, 0x2a28), id(0x180f, 0x2a19), id(0x180d, 0x2a37),
        id(0xfeea, 0xfee1), id(0xfeea, 0xfee2), id(0xfeea, 0xfee3),
    )
    private val ute = listOf(id(0x55ff, 0x33f1), id(0x55ff, 0x33f2), id(0x56ff, 0x34f1), id(0x56ff, 0x34f2))

    @Test
    fun `moyoung frames carry version, total length and command`() {
        assertArrayEquals(hex("FE EA 10 06 5A 00"), Moyoung.frame(0x5a, byteArrayOf(0), 20))
        assertArrayEquals(hex("FE EA 20 06 5A 00"), Moyoung.frame(0x5a, byteArrayOf(0), 244))
        val long = Moyoung.frame(1, ByteArray(300), 244)
        assertArrayEquals(hex("FE EA 21 31 01"), long.copyOf(5))
        assertThrows(IllegalArgumentException::class.java) { Moyoung.frame(1, ByteArray(300), 20) }
    }

    @Test
    fun `moyoung time is local wall clock read as GMT+8`() {
        // 2026-12-25 18:30:05 +08:00 is 2026-12-25 10:30:05 UTC.
        val expected = java.time.Instant.parse("2026-12-25T10:30:05Z").epochSecond
        val payload = Moyoung.timePayload(now)
        val actual = payload.take(4).fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xff) }
        assertEquals(expected, actual)
        assertEquals(8, payload[4].toInt())
    }

    @Test
    fun `chunk size follows the mtu`() {
        assertEquals(20, Moyoung.chunkSizeForMtu(23))
        assertEquals(244, Moyoung.chunkSizeForMtu(247))
        assertEquals(508, Moyoung.chunkSizeForMtu(512))
    }

    @Test
    fun `moyoung v2 handshake runs in order`() = runTest {
        val watch = FakeWatch(
            moyoung,
            reads = mapOf(
                Moyoung.MANUFACTURER to "MOYOUNG-V2\u0000".toByteArray(),
                Moyoung.BATTERY to byteArrayOf(87),
                Moyoung.FIRMWARE to "MOY-AAA1-2.0.1".toByteArray(),
            ),
        )
        val session = WatchProtocol.fromCharacteristics(moyoung)!!.open(watch)
        session.initialise()
        session.syncTime(now)
        assertEquals(WatchInfo(87, "MOY-AAA1-2.0.1"), session.readInfo())
        assertEquals(
            listOf(
                "notify fee3", "notify 2a37", "notify fee1", "read 2a29",
                "write fee2 FE EA 10 06 5A 00", "mtu 512",
                "write fee2 FE EA 20 0A 31 ${Moyoung.timePayload(now).toHex()}",
                "read 2a19", "read 2a28",
            ),
            watch.events,
        )
    }

    @Test
    fun `moyoung v1 keeps the default mtu and writes without response`() = runTest {
        val watch = FakeWatch(moyoung, reads = mapOf(Moyoung.MANUFACTURER to "MOYOUNG".toByteArray()))
        val session = MoyoungSession(watch)
        session.initialise()
        assertEquals("write fee2 FE EA 10 06 5A 00 (no response)", watch.events.last())
        assertEquals(WatchInfo(null, null), session.readInfo())
    }

    @Test
    fun `only the moyoung command channel is essential`() = runTest {
        MoyoungSession(FakeWatch(moyoung, refuses = setOf(id(0x180d, 0x2a37)))).initialise()
        val error = runCatching {
            MoyoungSession(FakeWatch(moyoung, refuses = setOf(Moyoung.COMMAND_IN))).initialise()
        }.exceptionOrNull()
        assertEquals(GattStatusException::class, error!!::class)
    }

    @Test
    fun `ute handshake runs in order and reads replies`() = runTest {
        val watch = FakeWatch(
            ute,
            reads = ute.associateWith { ByteArray(20) },
            replies = mapOf(0xa1 to "A1 52 42 31 2E 30", 0xa2 to "A2 4B", 0xa3 to "A3",
                0x26 to "26 01 FF FF FF FE 00 F0 01 18 01 00 10 00 00 02 01 00 00 00"),
        )
        val session = WatchProtocol.fromCharacteristics(ute)!!.open(watch)
        session.initialise()
        session.syncTime(now)
        val screen = WatchScreen(240, 280, false, 1 shl 20, formatLevel = 2, faceSlots = 1, cornerRadius = 0, current = 0xfffffffe)
        assertEquals(WatchInfo(75, "RB1.0", screen), session.readInfo())
        assertEquals(
            listOf(
                "read 33f1", "notify 33f2", "read 34f1", "notify 34f2", "mtu 247",
                "write 33f1 A3 07 EA 0C 19 12 1E 05", "write 33f1 A2", "write 33f1 A1", "write 33f1 26 01",
            ),
            watch.events,
        )
    }

    @Test
    fun `silent ute watch yields no info instead of hanging`() = runTest {
        assertEquals(WatchInfo(null, null), UteSession(FakeWatch(ute)).readInfo())
    }

    /** Takes a face the way the watch does, asking for [lost] again when it goes missing. */
    private class FaceWatch(private val fake: FakeWatch, private var lost: Int? = null, private val verdict: String = "26 03 00") : GattLink by fake {
        val sections = sortedMapOf<Int, ByteArray>()
        private var confirmed = 0
        private suspend fun say(text: String) = fake.notifications.emit(Notification(Ute.COMMAND_IN.characteristic, hex(text)))

        override suspend fun write(id: CharId, value: ByteArray, withResponse: Boolean) {
            if (value.toHex() == "26 02") return say("26 02")
            if (value.toHex() == "26 03 00") return say(verdict)
            assertEquals(Ute.BULK_OUT, id)
            assertEquals(0x27, value[0].toInt())
            val section = (value[1].toInt() and 0xff shl 8) or (value[2].toInt() and 0xff)
            if (section == lost) lost = null else sections[section] = value.copyOfRange(3, value.size)
            val missing = (0..section).firstOrNull { it !in sections }
            if (sections.values.sumOf { it.size } / 4096 > confirmed) {
                if (missing != null) return say("26 03 03 %02X %02X".format(missing shr 8, missing and 0xff))
                confirmed++
                say("26 03 04")
            }
        }
    }

    @Test
    fun `a face arrives complete, also when the watch asks for a part again`() = runTest {
        // The second size fills its last packet exactly.
        for (length in listOf(200_000, 241 * 300)) for (lost in listOf(null, 40)) {
            val file = ByteArray(length) { (it * 31 shr 3).toByte() }
            val watch = FaceWatch(FakeWatch(ute), lost)
            val session = UteSession(watch)
            session.initialise()
            val progress = mutableListOf<Int>()
            session.sendFace(file, progress::add)
            assertEquals(241, watch.sections.getValue(0).size)
            assertArrayEquals(file, watch.sections.values.reduce(ByteArray::plus))
            assertEquals(100, progress.last())
        }
    }

    @Test
    fun `a refused or unanswered face is an error`() = runTest {
        suspend fun failure(link: GattLink) = runCatching { UteSession(link).sendFace(ByteArray(5000)) {} }.exceptionOrNull()?.message
        assertEquals("The watch refused the face (code 1)", failure(FaceWatch(FakeWatch(ute), verdict = "26 03 01")))
        assertEquals("The watch is not ready for a new face", failure(FakeWatch(ute)))
    }

    @Test
    fun `protocol is detected from adverts and services`() {
        assertEquals(WatchProtocol.UTE, WatchProtocol.fromAdvert(hex("02 01 06 03 03 36 55"), emptyList()))
        assertEquals(WatchProtocol.MOYOUNG, WatchProtocol.fromAdvert(hex("02 01 06"), listOf(Moyoung.SERVICE)))
        assertNull(WatchProtocol.fromAdvert(hex("02 55 36"), emptyList()))
        assertNull(WatchProtocol.fromAdvert(ByteArray(0), emptyList()))
        assertNull(WatchProtocol.fromCharacteristics(listOf(id(0x180f, 0x2a19))))
    }
}
