package onl.sunny.openbeat.protocol

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID

/**
 * UTE (GloryFit) wire format.
 *
 * Commands are bare: one opcode byte followed by its arguments, written to 33f1. The watch
 * replies on 33f2, starting with the same opcode.
 */
object Ute {
    private val MAIN = uuid16(0x55ff)
    private val BULK = uuid16(0x56ff)

    val COMMAND_OUT = CharId(MAIN, uuid16(0x33f1))
    val COMMAND_IN = CharId(MAIN, uuid16(0x33f2))
    val BULK_OUT = CharId(BULK, uuid16(0x34f1))
    private val BULK_IN = CharId(BULK, uuid16(0x34f2))

    private val NOTIFY = setOf(
        uuid16(0x33f2),
        uuid16(0x34f2),
        uuid16(0x6002),
        uuid16(0x6102),
        UUID.fromString("5f78df94-798c-46f5-990a-b3eb6a065c88"),
    )

    /** Reading these returns the watch's feature flags and is part of the original handshake. */
    private val READ = setOf(COMMAND_OUT, BULK_OUT)

    fun isNotify(id: CharId) = id.characteristic in NOTIFY
    fun isHandshakeRead(id: CharId) = id in READ
    fun isEssential(id: CharId) = id == COMMAND_IN || id == BULK_IN

    /** Most replies use 33f2; bulk data such as sleep segments uses 34f2. */
    val REPLIES = setOf(COMMAND_IN.characteristic, BULK_IN.characteristic)

    const val MTU = 247
    const val CMD_FIRMWARE = 0xa1
    const val CMD_BATTERY = 0xa2
    const val CMD_SYNC_TIME = 0xa3

    fun timeCommand(now: LocalDateTime): ByteArray = byteArrayOf(
        CMD_SYNC_TIME.toByte(),
        (now.year shr 8).toByte(), now.year.toByte(),
        now.monthValue.toByte(), now.dayOfMonth.toByte(),
        now.hour.toByte(), now.minute.toByte(), now.second.toByte(),
    )

    fun parseBattery(reply: ByteArray): Int? =
        reply.getOrNull(1)?.let { (it.toInt() and 0xff).coerceAtMost(100) }

    /** `A1` is followed by the version as ASCII; `A1 01` is a separate DSP version reply. */
    fun parseFirmware(reply: ByteArray): String? =
        reply.drop(1).toByteArray().toCleanText()

    // --- Watch faces ----------------------------------------------------------------------

    /** Asks what kind of face the watch accepts. Changes nothing on the watch. */
    val SCREEN_COMMAND = byteArrayOf(0x26, 0x01)

    /** `26 01 <face id, u32> <width> <height> <shape> <max bytes, u32> [format level] [slots] [corner radius]` */
    fun parseScreen(reply: ByteArray): WatchScreen? {
        if (reply.size < 15) return null
        val id = (reply.u16(2).toLong() shl 16) or reply.u16(4).toLong()
        val width = reply.u16(6)
        val height = reply.u16(8)
        if (width !in 64..1024 || height !in 64..1024) return null
        return WatchScreen(
            width, height,
            round = reply.u8(10) != 1,
            maxFaceBytes = (reply.u16(11) shl 16) or reply.u16(13),
            formatLevel = if (reply.size > 15) reply.u8(15) else 0,
            faceSlots = if (reply.size > 16) reply.u8(16).coerceAtLeast(1) else 1,
            cornerRadius = if (reply.size > 17) reply.u8(17) else 0,
            current = id.takeIf { it != 0xffffffffL },
        )
    }

    internal val FACE_BEGIN = byteArrayOf(0x26, 0x02)
    internal val FACE_END = byteArrayOf(0x26, 0x03, 0x00)

    internal fun isFaceReply(packet: ByteArray) = packet.isOp(0x26) && packet.size >= 2

    /** `27 <section, u16> <data>` */
    internal fun facePacket(file: ByteArray, section: Int, size: Int) =
        byteArrayOf(0x27, (section shr 8).toByte(), section.toByte()) +
            file.copyOfRange(section * size, minOf((section + 1) * size, file.size))

    internal fun faceAnswer(packet: ByteArray): FaceAnswer? = if (packet.size < 3 || packet.u8(1) != 3) null else when (packet.u8(2)) {
        0 -> FaceAnswer.Complete
        1, 2 -> FaceAnswer.Refused(packet.u8(2))
        3 -> if (packet.size < 5) null else FaceAnswer.Resend(packet.u16(3))
        4 -> FaceAnswer.Continue
        else -> null
    }

    // --- Stored history -------------------------------------------------------------------
    // Steps and heart rate arrive as fixed-size packets, closed by `<opcode> FD <checksum>`.

    val STEPS_COMMAND = byteArrayOf(0xb2.toByte(), 0xfa.toByte())
    val SLEEP_COMMAND = byteArrayOf(0x31, 0x01)

    /** The date is part of the command, but the tested watch sends everything it has regardless. */
    private fun historyCommand(op: Int, from: LocalDateTime): ByteArray = byteArrayOf(
        op.toByte(), 0xfa.toByte(),
        (from.year shr 8).toByte(), from.year.toByte(), from.monthValue.toByte(), from.dayOfMonth.toByte(),
        from.hour.toByte(), from.minute.toByte(),
    )

    fun heartCommand(from: LocalDateTime) = historyCommand(0xf7, from)
    fun oxygenCommand(from: LocalDateTime) = historyCommand(0x34, from)
    fun pressureCommand(from: LocalDateTime) = historyCommand(0xc8, from)

    private const val STEPS_PACKET = 18
    private const val HEART_PACKET = 18
    private const val OXYGEN_PACKET = 20
    private const val PRESSURE_PACKET = 9
    private const val SAMPLE_INTERVAL_MIN = 10L
    private const val SLEEP_RECORD = 6
    private const val EVENING_HOUR = 18

    private fun ByteArray.u8(i: Int) = this[i].toInt() and 0xff
    private fun ByteArray.u16(i: Int) = (u8(i) shl 8) or u8(i + 1)
    private fun ByteArray.isOp(op: Int) = isNotEmpty() && u8(0) == op

    /** Four bytes: year (big endian), month, day. */
    private fun ByteArray.date(i: Int): LocalDate? =
        runCatching { LocalDate.of(u16(i), u8(i + 2), u8(i + 3)) }.getOrNull()

    fun isEnd(packet: ByteArray) = packet.size == 3 && packet.u8(1) == 0xfd
    fun isStepsReply(packet: ByteArray) = packet.isOp(0xb2) && (isEnd(packet) || packet.size == STEPS_PACKET)

    /** The size check leaves out live readings, which share the opcode but are shorter. */
    fun isHeartReply(packet: ByteArray) = packet.isOp(0xf7) && (isEnd(packet) || packet.size == HEART_PACKET)
    fun isPressureReply(packet: ByteArray) = packet.isOp(0xc8) && (isEnd(packet) || packet.size == PRESSURE_PACKET)

    /** Oxygen packets repeat the FA from the command, which shifts everything by one byte. */
    fun isOxygenEnd(packet: ByteArray) = packet.isOp(0x34) && packet.size == 4 && packet.u8(2) == 0xfd
    fun isOxygenReply(packet: ByteArray) =
        packet.isOp(0x34) && packet.size >= 2 && packet.u8(1) == 0xfa && (isOxygenEnd(packet) || packet.size == OXYGEN_PACKET)

    fun isSleepReply(packet: ByteArray) = packet.isOp(0x31) || packet.isOp(0x32)
    fun isSleepEnd(packet: ByteArray) = packet.isOp(0x31) && packet.size >= 2 && packet.u8(1) == 2

    /** The closing packet carries the XOR of every byte before it, opcodes excluded. */
    fun isIntact(packets: List<ByteArray>): Boolean {
        val end = packets.last()
        val opcodes = if (isOxygenEnd(end)) 2 else 1
        val sum = packets.dropLast(1).fold(0) { acc, p -> (opcodes until p.size).fold(acc) { a, i -> a xor p.u8(i) } }
        return (isEnd(end) || isOxygenEnd(end)) && end.u8(end.size - 1) == sum
    }

    /**
     * `B2 <date> <hour> <steps>`, then for running and for walking: start and end minute,
     * minutes active, and steps as u16.
     */
    fun parseSteps(packets: List<ByteArray>): List<HourlySteps> = packets.filterNot(::isEnd).mapNotNull { p ->
        val date = p.date(1) ?: return@mapNotNull null
        val hour = p.u8(5).takeIf { it < 24 } ?: return@mapNotNull null
        HourlySteps(date.atTime(hour, 0), p.u16(6), p.u16(11), (p.u8(10) + p.u8(15)).coerceAtMost(60))
    }

    /** `F7 <date> <hour>` and the twelve 10-minute readings leading up to that hour. */
    fun parseHeart(packets: List<ByteArray>): List<HeartSample> = packets.filterNot(::isEnd).flatMap { p ->
        val date = p.date(1) ?: return@flatMap emptyList()
        // Hour 0 closes the previous day, which plain date arithmetic already gets right.
        val last = date.atStartOfDay().plusHours(p.u8(5).toLong())
        (6 until p.size).mapNotNull { i ->
            // The original app discards the same out-of-range values; FF means no reading.
            val bpm = p.u8(i).takeIf { it in 41..199 } ?: return@mapNotNull null
            HeartSample(last.minusMinutes((p.size - 1 - i) * SAMPLE_INTERVAL_MIN), bpm)
        }
    }

    /** `34 FA <date> <hour> 00` and twelve 10-minute slots, laid out like heart rate. */
    fun parseOxygen(packets: List<ByteArray>): List<OxygenSample> = packets.filterNot(::isOxygenEnd).flatMap { p ->
        val date = p.date(2) ?: return@flatMap emptyList()
        val last = date.atStartOfDay().plusHours(p.u8(6).toLong())
        (8 until p.size).mapNotNull { i ->
            val percent = p.u8(i).takeIf { it in 70..100 } ?: return@mapNotNull null
            OxygenSample(last.minusMinutes((p.size - 1 - i) * SAMPLE_INTERVAL_MIN), percent)
        }
    }

    /** `C8 <date> <hour> <minute> <systolic> <diastolic>`, one packet per measurement. */
    fun parsePressure(packets: List<ByteArray>): List<PressureSample> = packets.filterNot(::isEnd).mapNotNull { p ->
        val date = p.date(1) ?: return@mapNotNull null
        if (p.u8(5) > 23 || p.u8(6) > 59 || p.u8(7) <= p.u8(8) || p.u8(8) == 0) return@mapNotNull null
        PressureSample(date.atTime(p.u8(5), p.u8(6)), p.u8(7), p.u8(8))
    }

    /**
     * `31 01 <date> <count>` opens a night, `32 …` packets carry its 6-byte records
     * (hour, minute, stage, unused, minutes as u16), and `31 02` closes the transfer.
     */
    fun parseSleep(packets: List<ByteArray>): List<SleepSegment> {
        val result = mutableListOf<SleepSegment>()
        var date: LocalDate? = null
        var data = ByteArray(0)
        for (p in packets) {
            if (p.isOp(0x32)) {
                data += p.copyOfRange(1, p.size)
            } else {
                date?.let { result += parseNight(it, data) }
                data = ByteArray(0)
                date = if (p.size >= 6 && p.u8(1) == 1) p.date(2) else null
            }
        }
        return result
    }

    private fun parseNight(date: LocalDate, data: ByteArray): List<SleepSegment> {
        val result = mutableListOf<SleepSegment>()
        var previous: LocalDateTime? = null
        for (i in 0..data.size - SLEEP_RECORD step SLEEP_RECORD) {
            val hour = data.u8(i)
            val minute = data.u8(i + 1)
            if (hour > 23 || minute > 59) continue
            // A night is filed under the day it ends, so an evening start is the day before.
            var start = date.atTime(hour, minute)
            if (previous == null) {
                if (hour >= EVENING_HOUR) start = start.minusDays(1)
            } else {
                start = previous.toLocalDate().atTime(hour, minute)
                if (start < previous) start = start.plusDays(1)
            }
            previous = start
            val stage = SleepStage.fromCode(data.u8(i + 2)) ?: continue
            val minutes = data.u16(i + 4)
            if (minutes in 1..24 * 60) result += SleepSegment(start, start.plusMinutes(minutes.toLong()), stage)
        }
        return result
    }
}

/** What the watch says while it receives a face. */
internal sealed interface FaceAnswer {
    data object Complete : FaceAnswer
    data object Continue : FaceAnswer
    data class Resend(val section: Int) : FaceAnswer
    data class Refused(val code: Int) : FaceAnswer
}

class UteSession(private val link: GattLink) : WatchSession {
    private var mtu = DEFAULT_MTU

    override suspend fun initialise() {
        // Discovery order, exactly as the original app walks it.
        for (id in link.characteristics) {
            try {
                if (Ute.isNotify(id)) link.enableNotifications(id)
                if (Ute.isHandshakeRead(id)) link.read(id)
            } catch (e: GattStatusException) {
                if (Ute.isEssential(id)) throw e
            }
        }
        try {
            mtu = link.requestMtu(Ute.MTU)
        } catch (_: GattStatusException) {
            // Everything sent while pairing fits the default MTU.
        }
    }

    override suspend fun syncTime(now: LocalDateTime) {
        request(Ute.timeCommand(now)) { true }
    }

    override suspend fun readInfo() = WatchInfo(
        batteryPercent = request(byteArrayOf(Ute.CMD_BATTERY.toByte())) { true }?.let(Ute::parseBattery),
        firmware = request(byteArrayOf(Ute.CMD_FIRMWARE.toByte())) { it.getOrNull(1) != 1.toByte() }
            ?.let(Ute::parseFirmware),
        screen = request(Ute.SCREEN_COMMAND) { it.getOrNull(1) == 1.toByte() }?.let(Ute::parseScreen),
    )

    override suspend fun readHistory(now: LocalDateTime) = WatchHistory(
        steps = collect(Ute.STEPS_COMMAND, Ute::isStepsReply, Ute::isEnd)
            ?.takeIf(Ute::isIntact)?.let(Ute::parseSteps),
        heart = collect(Ute.heartCommand(now.minusDays(HISTORY_DAYS)), Ute::isHeartReply, Ute::isEnd)
            ?.takeIf(Ute::isIntact)?.let(Ute::parseHeart),
        sleep = collect(Ute.SLEEP_COMMAND, Ute::isSleepReply, Ute::isSleepEnd)?.let(Ute::parseSleep),
        oxygen = collect(Ute.oxygenCommand(now.minusDays(HISTORY_DAYS)), Ute::isOxygenReply, Ute::isOxygenEnd)
            ?.takeIf(Ute::isIntact)?.let(Ute::parseOxygen),
        pressure = collect(Ute.pressureCommand(now.minusDays(HISTORY_DAYS)), Ute::isPressureReply, Ute::isEnd)
            ?.takeIf(Ute::isIntact)?.let(Ute::parsePressure),
    )

    /** Keeps to the pace of the original app: the watch confirms every 4 KB before more is sent. */
    override suspend fun sendFace(file: ByteArray, onProgress: (Int) -> Unit) = coroutineScope {
        val answers = Channel<ByteArray>(Channel.UNLIMITED)
        val listener = launch(start = CoroutineStart.UNDISPATCHED) {
            link.notifications.collect {
                if (it.characteristic == Ute.COMMAND_IN.characteristic && Ute.isFaceReply(it.value)) answers.send(it.value)
            }
        }
        suspend fun answer(timeout: Long) = withTimeoutOrNull(timeout) {
            var known = Ute.faceAnswer(answers.receive())
            while (known == null) known = Ute.faceAnswer(answers.receive())
            known
        }
        try {
            link.write(Ute.COMMAND_OUT, Ute.FACE_BEGIN, withResponse = true)
            withTimeoutOrNull(REPLY_TIMEOUT_MS) { while (answers.receive()[1] != Ute.FACE_BEGIN[1]) Unit }
                ?: throw GattException("The watch is not ready for a new face")

            val size = mtu - ATT_HEADER - FACE_HEADER
            val count = (file.size + size - 1) / size
            var section = 0
            var resends = 0
            var complete = false
            while (!complete) {
                val said = if (section < count) {
                    link.write(Ute.BULK_OUT, Ute.facePacket(file, section, size), withResponse = false)
                    section++
                    onProgress(section * 100 / count)
                    if (section < count && section * size / FACE_BLOCK != (section - 1) * size / FACE_BLOCK) {
                        // The original app carries on as well when this confirmation never comes.
                        answer(FACE_BLOCK_TIMEOUT_MS)
                    } else {
                        if (resends > 2) delay(100) else if (section % 10 == 0) delay(20)
                        answers.tryReceive().getOrNull()?.let(Ute::faceAnswer)
                    }
                } else {
                    delay(FACE_END_DELAY_MS)
                    link.write(Ute.COMMAND_OUT, Ute.FACE_END, withResponse = true)
                    var last = answer(FACE_END_TIMEOUT_MS)
                    while (last == FaceAnswer.Continue) last = answer(FACE_END_TIMEOUT_MS)
                    last ?: throw GattException("The watch did not confirm the new face")
                }
                when (said) {
                    FaceAnswer.Complete -> complete = true
                    is FaceAnswer.Refused -> throw GattException("The watch refused the face (code ${said.code})")
                    is FaceAnswer.Resend -> {
                        if (++resends > MAX_RESENDS) throw GattException("Too many errors while sending the face")
                        section = said.section.coerceAtMost(count - 1)
                    }
                    FaceAnswer.Continue, null -> Unit
                }
            }
        } finally {
            listener.cancel()
        }
    }

    /** Sends [command] and waits for the reply that echoes its opcode, or null if none comes. */
    private suspend fun request(command: ByteArray, accept: (ByteArray) -> Boolean): ByteArray? = coroutineScope {
        // Start listening before writing, so a fast reply cannot be missed.
        val reply = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull(REPLY_TIMEOUT_MS) {
                link.notifications.first {
                    it.characteristic == Ute.COMMAND_IN.characteristic &&
                        it.value.firstOrNull() == command[0] && accept(it.value)
                }.value
            }
        }
        link.write(Ute.COMMAND_OUT, command, withResponse = true)
        reply.await()
    }

    /**
     * Sends [command] and gathers the packets that answer it, up to and including the one
     * [isEnd] recognises. Returns null if the watch goes quiet first, so that a partial
     * transfer is never mistaken for a complete one.
     */
    private suspend fun collect(
        command: ByteArray,
        isReply: (ByteArray) -> Boolean,
        isEnd: (ByteArray) -> Boolean,
    ): List<ByteArray>? = coroutineScope {
        val incoming = Channel<ByteArray>(Channel.UNLIMITED)
        val listener = launch(start = CoroutineStart.UNDISPATCHED) {
            link.notifications.collect { if (it.characteristic in Ute.REPLIES && isReply(it.value)) incoming.send(it.value) }
        }
        try {
            link.write(Ute.COMMAND_OUT, command, withResponse = true)
            val packets = mutableListOf<ByteArray>()
            while (packets.lastOrNull()?.let(isEnd) != true) {
                packets += withTimeoutOrNull(QUIET_TIMEOUT_MS) { incoming.receive() } ?: return@coroutineScope null
            }
            packets
        } finally {
            listener.cancel()
        }
    }

    private companion object {
        const val REPLY_TIMEOUT_MS = 3_000L
        const val HISTORY_DAYS = 30L
        const val QUIET_TIMEOUT_MS = 8_000L

        const val DEFAULT_MTU = 23
        const val ATT_HEADER = 3
        const val FACE_HEADER = 3
        const val FACE_BLOCK = 4096
        const val FACE_BLOCK_TIMEOUT_MS = 5_000L
        const val FACE_END_DELAY_MS = 500L
        const val FACE_END_TIMEOUT_MS = 30_000L
        const val MAX_RESENDS = 20
    }
}
