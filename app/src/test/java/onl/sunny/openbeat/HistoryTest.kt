package onl.sunny.openbeat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runTest
import onl.sunny.openbeat.protocol.CharId
import onl.sunny.openbeat.protocol.GattLink
import onl.sunny.openbeat.protocol.HeartSample
import onl.sunny.openbeat.protocol.HourlySteps
import onl.sunny.openbeat.protocol.Notification
import onl.sunny.openbeat.protocol.OxygenSample
import onl.sunny.openbeat.protocol.PressureSample
import onl.sunny.openbeat.protocol.SleepSegment
import onl.sunny.openbeat.protocol.SleepStage
import onl.sunny.openbeat.protocol.Ute
import onl.sunny.openbeat.protocol.UteSession
import onl.sunny.openbeat.protocol.toHex
import onl.sunny.openbeat.protocol.uuid16
import onl.sunny.openbeat.stats.Profile
import onl.sunny.openbeat.stats.Sex
import onl.sunny.openbeat.stats.averageOf
import onl.sunny.openbeat.stats.daily
import onl.sunny.openbeat.stats.nightOf
import onl.sunny.openbeat.stats.restingBpm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

private fun hex(text: String) = text.split(" ").map { it.toInt(16).toByte() }.toByteArray()

/** Made-up readings in the packet layout captured from a real Marv Neo. */
@OptIn(ExperimentalCoroutinesApi::class)
class HistoryTest {
    private val day = LocalDate.of(2026, 1, 26)
    private fun at(hour: Int, minute: Int = 0) = day.atTime(hour, minute)

    private val steps = "B2 07 EA 01 1A 0A 01 2C 05 09 04 00 64 0A 14 03 00 C8"
    private val heart = "F7 07 EA 01 1A 02 FF 50 51 52 FF 54 55 28 C8 58 59 5A"

    private fun closing(op: String, vararg packets: String): String {
        val sum = packets.flatMap { hex(it).drop(1) }.fold(0) { a, b -> a xor (b.toInt() and 0xff) }
        return "$op FD %02X".format(sum)
    }

    @Test
    fun `steps are filed under their hour`() {
        assertEquals(listOf(HourlySteps(at(10), 300, runSteps = 100, activeMinutes = 7)), Ute.parseSteps(listOf(hex(steps), hex("B2 FD 00"))))
        assertTrue(Ute.parseSteps(listOf(hex(steps.replace("01 1A 0A", "0D 1A 0A")))).isEmpty())
    }

    @Test
    fun `heart readings lead up to the packet hour and bad values are dropped`() {
        val samples = Ute.parseHeart(listOf(hex(heart)))
        assertEquals(HeartSample(at(0, 20), 0x50), samples.first())
        assertEquals(HeartSample(at(2), 0x5a), samples.last())
        // FF twice, 0x28 = 40 and 0xC8 = 200 are out of range.
        assertEquals(8, samples.size)
    }

    @Test
    fun `heart packet for hour zero belongs to the day before`() {
        val samples = Ute.parseHeart(listOf(hex(heart.replace("1A 02", "1A 00"))))
        assertEquals(LocalDateTime.of(2026, 1, 25, 22, 20), samples.first().time)
        assertEquals(at(0), samples.last().time)
    }

    @Test
    fun `checksum catches a lost packet`() {
        val end = hex(closing("B2", steps, steps.replace("0A 01 2C", "0B 01 2D")))
        assertTrue(Ute.isIntact(listOf(hex(steps), hex(steps.replace("0A 01 2C", "0B 01 2D")), end)))
        assertFalse(Ute.isIntact(listOf(hex(steps), end)))
    }

    @Test
    fun `sleep records split across packets cross midnight`() {
        val night = Ute.parseSleep(
            listOf(
                "31 01 07 EA 01 19 00",
                "31 01 07 EA 01 1A 03",
                "32 17 1E 02 00 00 28 00 0A 01",
                "32 00 00 5A 01 28 03 00 00 05",
                "31 02",
            ).map(::hex),
        )
        val start = LocalDateTime.of(2026, 1, 25, 23, 30)
        assertEquals(
            listOf(
                SleepSegment(start, at(0, 10), SleepStage.LIGHT),
                SleepSegment(at(0, 10), at(1, 40), SleepStage.DEEP),
                SleepSegment(at(1, 40), at(1, 45), SleepStage.AWAKE),
            ),
            night,
        )
        assertTrue(night.all { nightOf(it) == day })
        val stats = daily(day, day, emptyList(), emptyList(), night).single()
        assertEquals(130, stats.asleepMinutes)
        assertEquals(5, stats.sleepMinutes[SleepStage.AWAKE])
    }

    @Test
    fun `resting rate ignores single dips and gaps`() {
        val bpm = listOf(80, 45, 81, 70, 71, 72, 90)
        val samples = bpm.mapIndexed { i, b -> HeartSample(at(1).plusMinutes(i * 10L), b) }
        assertEquals(65, restingBpm(samples))
        assertNull(restingBpm(listOf(HeartSample(at(1), 60), HeartSample(at(3), 60), HeartSample(at(5), 60))))
    }

    @Test
    fun `days without data do not count as zero`() {
        val days = daily(day.minusDays(2), day, listOf(HourlySteps(at(9), 500), HourlySteps(at(10), 700)), emptyList(), emptyList())
        assertEquals(3, days.size)
        assertEquals(1200, days.averageOf { it.steps })
        assertNull(days.averageOf { it.restingBpm })
        assertTrue(days.first().isEmpty)
    }

    private val oxygen = "34 FA 07 EA 01 1A 0C 00 63 FF FF FF FF FF FF FF FF FF 41 61"
    private val pressure = "C8 07 EA 01 1A 0A 11 78 4E"

    @Test
    fun `oxygen and pressure are read at their times`() {
        assertEquals(
            listOf(OxygenSample(at(10, 10), 99), OxygenSample(at(12), 97)),
            Ute.parseOxygen(listOf(hex(oxygen), hex("34 FA FD 00"))),
        )
        assertEquals(listOf(PressureSample(at(10, 17), 120, 78)), Ute.parsePressure(listOf(hex(pressure))))
        val sum = hex(oxygen).drop(2).fold(0) { a, b -> a xor (b.toInt() and 0xff) }
        assertTrue(Ute.isIntact(listOf(hex(oxygen), hex("34 FA FD %02X".format(sum)))))
        assertFalse(Ute.isIntact(listOf(hex(oxygen), hex("34 FA FD %02X".format(sum xor 1)))))
    }

    @Test
    fun `distance and calories follow the profile and running counts for more`() {
        val profile = Profile(heightCm = 170, weightKg = 70, sex = Sex.MALE)
        val walk = daily(day, day, listOf(HourlySteps(at(9), 1000)), emptyList(), emptyList()).single()
        val run = daily(day, day, listOf(HourlySteps(at(9), 1000, runSteps = 1000)), emptyList(), emptyList()).single()
        assertEquals(0.697, walk.kilometres(profile)!!, 0.001)
        assertEquals(29, walk.calories(profile))
        assertEquals(0.928, run.kilometres(profile)!!, 0.001)
        assertEquals(60, run.calories(profile))
        assertNull(walk.calories(Profile(heightCm = 170)))
    }

    /** Answers each command with a fixed list of (characteristic, packet) pairs. */
    private class Replies(private val replies: Map<String, List<Pair<Int, String>>>) : GattLink {
        override val characteristics = emptyList<CharId>()
        override val notifications = MutableSharedFlow<Notification>(extraBufferCapacity = 64)
        override suspend fun enableNotifications(id: CharId) = Unit
        override suspend fun read(id: CharId) = ByteArray(0)
        override suspend fun requestMtu(mtu: Int) = mtu
        override suspend fun write(id: CharId, value: ByteArray, withResponse: Boolean) {
            replies[value.toHex().take(5)].orEmpty().forEach { (from, packet) ->
                notifications.emit(Notification(uuid16(from), hex(packet)))
            }
        }
    }

    @Test
    fun `history sync merges both channels and skips live readings`() = runTest {
        val link = Replies(
            mapOf(
                "B2 FA" to listOf(0x33f2 to steps, 0x33f2 to closing("B2", steps)),
                "F7 FA" to listOf(
                    0x33f2 to "F7 03 07 EA 01 1A 0A 05 50", 0x33f2 to heart, 0x33f2 to closing("F7", heart),
                ),
                "31 01" to listOf(
                    0x33f2 to "31 01 07 EA 01 1A 01", 0x34f2 to "32 01 00 02 00 00 1E", 0x33f2 to "31 02",
                ),
                "34 FA" to listOf(0x33f2 to "34 FA FD 00"),
                "C8 FA" to listOf(0x33f2 to pressure, 0x33f2 to closing("C8", pressure)),
            ),
        )
        val history = UteSession(link).readHistory(at(20))
        assertEquals(300, history.steps!!.single().steps)
        assertEquals(8, history.heart!!.size)
        assertEquals(SleepSegment(at(1), at(1, 30), SleepStage.LIGHT), history.sleep!!.single())
        assertEquals(emptyList<OxygenSample>(), history.oxygen)
        assertEquals(120, history.pressure!!.single().systolic)
        assertTrue(history.isComplete)
    }

    @Test
    fun `incomplete transfers are reported as missing`() = runTest {
        val history = UteSession(
            Replies(mapOf("B2 FA" to listOf(0x33f2 to steps), "F7 FA" to listOf(0x33f2 to heart, 0x33f2 to "F7 FD 00"))),
        ).readHistory(at(20))
        assertNull(history.steps)
        assertNull(history.heart)
        assertNull(history.sleep)
    }
}