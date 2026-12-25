package onl.sunny.openbeat.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

class FaceTest {
    private fun pixels(w: Int, h: Int, color: (x: Int, y: Int) -> Int) = Pixels(w, h, IntArray(w * h) { color(it % w, it / w) })
    private val photo = pixels(240, 280) { x, y -> (0xff shl 24) or (x shl 16) or ((y and 255) shl 8) or (x * y and 255) }

    private fun digits(w: Int, h: Int, count: Int) = List(count) { i ->
        pixels(w, h) { x, y ->
            val d = (x * 7 + y * 3 + i * 11) % 40
            if (d < 12) 0 else if (d < 20) (d * 12 shl 24) or 0xffffff else -1
        }
    }

    private fun everyElement() = buildList {
        fun add(element: String, w: Int, h: Int, x: Int, y: Int, count: Int = 14) =
            add(FacePart(FaceElement.valueOf(element), x, y, digits(w, h, count)))
        add(FacePart(FaceElement.BACKGROUND, 0, 0, listOf(photo)))
        add(FacePart(FaceElement.PREVIEW, 0, 0, listOf(photo)))
        listOf("HOUR_1", "HOUR_2", "MINUTE_1", "MINUTE_2").forEachIndexed { i, e -> add(e, 40, 60, 20 + i * 50, 30) }
        add("COLON", 9, 60, 111, 30, 1)
        for (i in 1..5) add("STEPS_$i", 12, 18, 80 + i * 13, 240)
        for (i in 1..3) add("HEART_$i", 12, 18, 180 + i * 13, 210)
        listOf("DAY_1", "DAY_2", "MONTH_1", "MONTH_2").forEachIndexed { i, e -> add(e, 12, 18, 20 + i * 14, 120) }
        add("DATE_SLASH", 8, 18, 80, 120, 1); add("WEEKDAY", 40, 18, 120, 120)
        add("STEPS_ICON", 20, 20, 60, 238, 1)
        add("HEART_ICON", 20, 20, 150, 208, 1)
        add("BATTERY", 30, 14, 105, 5, 5)
    }

    /** The hashes are of files the beatXP app's own code built from the same pictures. */
    @Test
    fun `face files are identical to the original app's`() {
        fun hash(level: Int) = MessageDigest.getInstance("SHA-256").digest(Face.encode(240, 280, level, everyElement()))
            .joinToString("") { "%02x".format(it) }
        assertEquals("08c28071c67f47a8273db44c4f6de75e6253c1cec4863f393cf79e17c40e5ae0", hash(2))
        assertEquals("8c541a737327ebeb173c8bb7f671dccb9e8170bb58b2271380f3ddbc1a52f298", hash(0))
    }

    @Test
    fun `slots with the same digits share one copy`() {
        val plain = pixels(240, 280) { _, _ -> 0xff shl 24 }
        fun size(vararg slots: FaceElement) = Face.encode(
            240, 280, 2,
            slots.mapIndexed { i, e -> FacePart(e, i * 50, 0, digits(40, 60, 14)) } + FacePart(FaceElement.BACKGROUND, 0, 0, listOf(plain)),
        ).size
        assertEquals(24, size(FaceElement.HOUR_1, FaceElement.HOUR_2) - size(FaceElement.HOUR_1))
    }

    @Test
    fun `compression survives a round trip, even for the widest rows`() {
        for (w in listOf(1, 240, 300, 600)) for (kind in 0..2) {
            val rgb = ByteArray(w * 3 * 2) { if (kind == 0) 7 else if (kind == 1) (it * 31).toByte() else (it / 14).toByte() }
            val packed = ByteBuffer.wrap(Face.compress(rgb, w, 3)).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(packed.capacity() - 4, packed.getInt(0))
            val out = mutableListOf<Byte>()
            for (y in 0 until 3) {
                var at = 4 + packed.getInt(4 + y * 4)
                val rowEnd = out.size + w * 2
                while (out.size < rowEnd) {
                    val runs = packed.get(at).toInt() and 0xff
                    val length = packed.get(at + 1).toInt() and 0xff
                    at += 2
                    repeat(runs) {
                        repeat(length) { out += packed.get(at); out += packed.get(at + 1) }
                        at += 2
                    }
                }
            }
            assertArrayEquals(rgb, out.toByteArray())
        }
    }

    @Test
    fun `parts that do not fit are refused`() {
        val background = FacePart(FaceElement.BACKGROUND, 0, 0, listOf(photo))
        assertThrows(IllegalArgumentException::class.java) {
            Face.encode(240, 280, 2, listOf(background, FacePart(FaceElement.HOUR_1, 201, 0, digits(40, 60, 14))))
        }
        assertThrows(IllegalArgumentException::class.java) { Face.encode(240, 240, 2, listOf(background)) }
    }
}
