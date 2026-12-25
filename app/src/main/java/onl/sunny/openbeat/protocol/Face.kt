package onl.sunny.openbeat.protocol

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/** An image as ARGB pixels, row by row. */
class Pixels(val width: Int, val height: Int, val argb: IntArray) {
    init {
        require(argb.size == width * height) { "Expected ${width * height} pixels, got ${argb.size}" }
    }
}

/** What a part of a face shows. The watch picks the image that matches the current value. */
enum class FaceElement(val code: Int) {
    COLON(0x07),
    BATTERY(0x08),
    PREVIEW(0x0a),
    DATE_SLASH(0x0e),
    WEEKDAY(0x0f),
    AM_PM(0x10),
    BACKGROUND(0x11),
    HEART_ICON(0x12),
    STEPS_ICON(0x18),
    HEART_1(0x23), HEART_2(0x24), HEART_3(0x25),
    STEPS_1(0x26), STEPS_2(0x27), STEPS_3(0x28), STEPS_4(0x29), STEPS_5(0x2a),
    HOUR_1(0x39), HOUR_2(0x3a), MINUTE_1(0x3b), MINUTE_2(0x3c),
    MONTH_1(0x3f), MONTH_2(0x40), DAY_1(0x41), DAY_2(0x42),
}

/** All [images] have the same size, and [x] and [y] are where they go on the screen. */
class FacePart(val element: FaceElement, val x: Int, val y: Int, val images: List<Pixels>)

/**
 * The UTE watch face file, matched byte for byte against what the beatXP app builds.
 *
 * A 24-byte header, one 24-byte entry per part ordered by element code, two zero bytes, then the
 * images in RGB565. Numbers are little endian, but pixels are big endian. Pure black in anything
 * but the background is see-through.
 */
object Face {
    /** Digit slots hold these characters, in this order. */
    const val DIGITS = "-./0123456789:"

    private const val ENTRY = 24

    /** The id the beatXP app gives every face made on the phone. */
    private const val CUSTOM_ID = 0xfffffffeL.toInt()

    /** The watch wants these codes uncompressed. */
    private val RAW_CODES = listOf(1..3, 35..46, 52..70)

    fun encode(width: Int, height: Int, formatLevel: Int, parts: List<FacePart>): ByteArray {
        val background = parts.single { it.element == FaceElement.BACKGROUND }.images.single()
        require(background.width == width && background.height == height) { "The background must fill the screen" }
        require(parts.distinctBy { it.element }.size == parts.size) { "Each element can appear once" }
        val compress = formatLevel >= 2
        val sorted = parts.sortedBy { it.element.code }

        val table = ByteBuffer.allocate(sorted.size * ENTRY).order(ByteOrder.LITTLE_ENDIAN)
        val data = ByteArrayOutputStream()
        val dataStart = ENTRY + table.capacity() + 2
        val written = mutableListOf<Pair<ByteArray, Int>>()
        for (part in sorted) {
            val size = part.images.first()
            require(part.images.all { it.width == size.width && it.height == size.height }) { "${part.element} has mixed sizes" }
            require(part.x >= 0 && part.y >= 0 && part.x + size.width <= width && part.y + size.height <= height) {
                "${part.element} is outside the screen"
            }
            val raw = !compress || RAW_CODES.any { part.element.code in it }
            val images = ByteArrayOutputStream()
            for (image in part.images) {
                val rgb = rgb565(part, image, background)
                images.write(if (raw) rgb else compress(rgb, image.width, image.height))
            }
            // Identical image sets, such as the digits of two slots, are stored once.
            val bytes = images.toByteArray()
            val address = written.find { it.first.contentEquals(bytes) }?.second
                ?: (dataStart + data.size()).also { data.write(bytes); written += bytes to it }
            table.putShort(part.element.code.toShort()).putShort(size.width.toShort()).putInt(address)
                .putShort(size.height.toShort()).putShort(part.x.toShort()).putShort(part.y.toShort()).putShort(0)
                .put(part.images.size.toByte()).put(ByteArray(7))
        }

        val file = ByteBuffer.allocate(dataStart + data.size()).order(ByteOrder.LITTLE_ENDIAN)
        file.position(ENTRY)
        file.put(table.array()).putShort(0).put(data.toByteArray())
        val checksum = CRC32().apply { update(file.array(), ENTRY, file.capacity() - ENTRY) }.value
        file.position(0)
        file.putInt(CUSTOM_ID).putInt(file.capacity() - ENTRY).putInt(checksum.toInt())
            .putShort(width.toShort()).putShort(height.toShort())
            .put(0).put(1).put(-1)
            .put(if (compress) formatLevel.toByte() else -1).put(ByteArray(4) { -1 })
        return file.array()
    }

    private fun rgb565(part: FacePart, image: Pixels, background: Pixels): ByteArray {
        val out = ByteArray(image.argb.size * 2)
        // These two are opaque pictures; everything else is laid over the background.
        val opaque = part.element == FaceElement.BACKGROUND || part.element == FaceElement.PREVIEW
        image.argb.forEachIndexed { i, pixel ->
            val color = if (opaque) pixel else {
                over(pixel, background.argb[(part.y + i / image.width) * background.width + part.x + i % image.width])
            }
            val value = (color shr 19 and 0x1f shl 11) or (color shr 10 and 0x3f shl 5) or (color shr 3 and 0x1f)
            out[i * 2] = (value shr 8).toByte()
            out[i * 2 + 1] = value.toByte()
        }
        return out
    }

    /** The watch has no partial transparency, so soft edges are mixed with the background here. */
    private fun over(pixel: Int, below: Int): Int {
        val alpha = pixel ushr 24
        if (alpha == 0) return 0
        if (alpha == 255) return pixel
        val f = alpha / 255f
        fun mix(shift: Int) = ((pixel shr shift and 0xff) * f + (below shr shift and 0xff) * (1f - f)).toInt().coerceIn(0, 255)
        val r = mix(16)
        val g = mix(8)
        val b = mix(0)
        // Would round to pure black and turn see-through.
        return if (r <= 16 && g <= 8 && b <= 16) 0x110911 else (r shl 16) or (g shl 8) or b
    }

    /**
     * Length, the offset of every row, then the rows. A row is made of groups: how many runs,
     * how long each of them is, and one pixel per run.
     */
    internal fun compress(rgb: ByteArray, width: Int, height: Int): ByteArray {
        val rows = ByteArrayOutputStream()
        val offsets = ByteBuffer.allocate(height * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (y in 0 until height) {
            offsets.putInt(offsets.capacity() + rows.size())
            fun pixel(x: Int) = ByteBuffer.wrap(rgb).getShort((y * width + x) * 2)
            var x = 0
            var group = 0
            var length = 0
            val pixels = ByteArrayOutputStream()
            fun flush() {
                if (group == 0) return
                rows.write(group)
                rows.write(length)
                rows.write(pixels.toByteArray())
                pixels.reset()
                group = 0
            }
            while (x < width) {
                var end = x + 1
                while (end < width && end - x < 255 && pixel(end) == pixel(x)) end++
                if (end - x != length || group == 255) flush()
                length = end - x
                group++
                pixels.write(rgb, (y * width + x) * 2, 2)
                x = end
            }
            flush()
        }
        val body = offsets.array() + rows.toByteArray()
        return ByteBuffer.allocate(4 + body.size).order(ByteOrder.LITTLE_ENDIAN).putInt(body.size).put(body).array()
    }
}
