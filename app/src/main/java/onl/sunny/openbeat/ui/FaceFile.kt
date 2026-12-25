package onl.sunny.openbeat.ui

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * A saved or shared face: a zip with its settings as text and, if it has one, its photo.
 * A file may come from anywhere, so nothing in it is trusted.
 */
class FaceFile(val values: Map<String, String>, val photo: ByteArray?) {

    fun write(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            // The settings come first, so a list of faces can be made without reading any photos.
            zip.putNextEntry(ZipEntry(SETTINGS))
            val writer = zip.writer()
            Properties().also { it.putAll(values) }.store(writer, null)
            writer.flush()
            zip.closeEntry()
            if (photo != null) {
                zip.putNextEntry(ZipEntry(PHOTO))
                zip.write(photo)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    companion object {
        private const val SETTINGS = "face.properties"
        private const val PHOTO = "photo"
        private const val MAX_SETTINGS = 64 * 1024
        private const val MAX_PHOTO = 24 * 1024 * 1024
        private const val MAX_ENTRIES = 8

        fun read(input: InputStream, withPhoto: Boolean = true): FaceFile {
            var values: Map<String, String>? = null
            var photo: ByteArray? = null
            try {
                val zip = ZipInputStream(input)
                for (i in 0 until MAX_ENTRIES) {
                    val entry = zip.nextEntry ?: break
                    when (entry.name) {
                        SETTINGS -> {
                            val text = zip.readAtMost(MAX_SETTINGS).decodeToString()
                            values = Properties().apply { load(text.reader()) }.let { all -> all.stringPropertyNames().associateWith(all::getProperty) }
                            if (!withPhoto) break
                        }
                        PHOTO -> photo = zip.readAtMost(MAX_PHOTO)
                    }
                }
            } catch (e: IllegalArgumentException) {
                throw IOException("Damaged file", e)
            }
            return FaceFile(values ?: throw IOException("Not an OpenBeat face"), photo)
        }

        /** Unpacked data can be far larger than the file, so it is counted while reading. */
        private fun InputStream.readAtMost(limit: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val count = read(buffer)
                if (count < 0) return out.toByteArray()
                if (out.size() + count > limit) throw IOException("File too large")
                out.write(buffer, 0, count)
            }
        }
    }
}

private const val FORMAT = 1
private const val MAX_NAME = 40

fun cleanName(name: String) = name.filterNot(Char::isISOControl).trim().take(MAX_NAME).trim()

fun faceName(values: Map<String, String>) = cleanName(values["name"].orEmpty()).ifEmpty { "Face" }

fun faceValues(name: String, design: FaceDesign): Map<String, String> = listOfNotNull(
    "format" to FORMAT.toString(),
    "name" to name,
    "theme" to design.theme.name,
    "style" to design.style.name,
    "position" to design.position.name,
    "color" to "%08X".format(design.color),
    "background" to "%08X".format(design.backgroundColor),
    "zoom" to design.crop.zoom.toString(),
    "cropX" to design.crop.x.toString(),
    "cropY" to design.crop.y.toString(),
    "extras" to design.extras.joinToString(",") { it.name },
    "placed" to spotsToText(design.placed),
    "prompt" to design.prompt,
    design.promptColor?.let { "promptColor" to "%08X".format(it) },
).toMap()

/** Anything missing or senseless falls back to the usual value. */
fun faceDesign(values: Map<String, String>, photo: Bitmap?): FaceDesign {
    if ((values["format"]?.toIntOrNull() ?: 0) > FORMAT) throw IOException("Made by a newer version of OpenBeat")
    val usual = FaceDesign()
    fun number(key: String, range: ClosedFloatingPointRange<Float>, other: Float) =
        values[key]?.toFloatOrNull()?.takeIf(Float::isFinite)?.coerceIn(range) ?: other
    fun color(key: String) = values[key]?.toLongOrNull(16)?.let { it.toInt() or 0xff000000.toInt() }
    return FaceDesign(
        photo = photo,
        crop = PhotoCrop(number("zoom", 1f..PhotoCrop.MAX_ZOOM, 1f), number("cropX", 0f..1f, 0.5f), number("cropY", 0f..1f, 0.5f)),
        backgroundColor = color("background") ?: usual.backgroundColor,
        theme = FaceTheme.entries.find { it.name == values["theme"] } ?: usual.theme,
        style = DigitStyle.entries.find { it.name == values["style"] } ?: usual.style,
        color = color("color") ?: usual.color,
        position = ClockPosition.entries.find { it.name == values["position"] } ?: usual.position,
        extras = values["extras"]?.split(",")?.let { names -> FaceDesign.EXTRAS.filter { it.name in names }.toSet() } ?: usual.extras,
        placed = spotsFromText(values["placed"].orEmpty()),
        prompt = FaceDesign.cleanPrompt(values["prompt"].orEmpty()).ifEmpty { usual.prompt },
        promptColor = color("promptColor"),
    )
}
