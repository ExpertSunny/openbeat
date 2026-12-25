package onl.sunny.openbeat

import onl.sunny.openbeat.ui.ClockPosition
import onl.sunny.openbeat.ui.DigitStyle
import onl.sunny.openbeat.ui.FaceDesign
import onl.sunny.openbeat.ui.FaceFile
import onl.sunny.openbeat.ui.FaceItem
import onl.sunny.openbeat.ui.FaceTheme
import onl.sunny.openbeat.ui.PhotoCrop
import onl.sunny.openbeat.ui.Spot
import onl.sunny.openbeat.ui.faceDesign
import onl.sunny.openbeat.ui.faceName
import onl.sunny.openbeat.ui.faceValues
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FaceFileTest {
    private val design = FaceDesign(
        crop = PhotoCrop(2.5f, 0.1f, 0.9f), backgroundColor = 0xFF0B1F3F.toInt(), theme = FaceTheme.TERMINAL, style = DigitStyle.TALL,
        color = 0xFFD8FF00.toInt(), position = ClockPosition.BOTTOM, extras = setOf(FaceItem.DATE, FaceItem.HEART),
        placed = mapOf(FaceItem.CLOCK to Spot(13, 100), FaceItem.PROMPT to Spot(0, 0)),
        prompt = "root@kurumi", promptColor = 0xFFFF2D2D.toInt(),
    )

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip -> entries.forEach { (name, data) -> zip.putNextEntry(ZipEntry(name)); zip.write(data); zip.closeEntry() } }
        return out.toByteArray()
    }

    @Test
    fun aFaceSurvivesExportAndImport() {
        val photo = ByteArray(100_000) { (it * 7).toByte() }
        val bytes = FaceFile(faceValues("Zoë's = face: #1 \\ 表", design), photo).write()
        val back = FaceFile.read(bytes.inputStream())
        assertEquals("Zoë's = face: #1 \\ 表", faceName(back.values))
        assertEquals(design, faceDesign(back.values, null))
        assertArrayEquals(photo, back.photo)
        assertNull(FaceFile.read(bytes.inputStream(), withPhoto = false).photo)
    }

    @Test
    fun otherFilesAreRefused() {
        val face = FaceFile(faceValues("A", design), ByteArray(5000)).write()
        val bad = listOf(
            ByteArray(0), "hello".toByteArray(), ByteArray(5000) { it.toByte() }, zip("other.txt" to ByteArray(5)),
            zip("face.properties" to "name=\\u12".toByteArray()), face.copyOf(60),
            // Unpacks to far more than the file's own size.
            zip("face.properties" to ByteArray(1_000_000)), zip("face.properties" to "name=A".toByteArray(), "photo" to ByteArray(30_000_000)),
        )
        bad.forEachIndexed { i, bytes -> assertThrows("File $i", IOException::class.java) { FaceFile.read(bytes.inputStream()) } }
        assertThrows(IOException::class.java) { faceDesign(mapOf("format" to "2"), null) }
    }

    @Test
    fun senselessValuesAreReplaced() {
        val values = mapOf(
            "format" to "1", "name" to "\u0000 \n", "theme" to "X", "style" to "", "zoom" to "NaN", "cropX" to "-5", "cropY" to "1e30",
            "color" to "zz", "background" to "00112233", "extras" to "CLOCK,DATE,PROMPT,??", "placed" to "CLOCK,999999999999,1;DATE,-5,7",
            "prompt" to "a \n\u8868b@averyveryverylongname", "promptColor" to "?",
        )
        val result = faceDesign(values, null)
        assertEquals("Face", faceName(values))
        assertEquals(PhotoCrop(1f, 0f, 1f), result.crop)
        assertEquals(0xFF112233.toInt(), result.backgroundColor)
        assertEquals(setOf(FaceItem.DATE), result.extras)
        assertEquals(mapOf(FaceItem.DATE to Spot(-5, 7)), result.placed)
        assertEquals("ab@averyvery", result.prompt)
        assertNull(result.promptColor)
        assertEquals(FaceDesign(), faceDesign(emptyMap(), null))
        assertEquals(40, faceName(mapOf("name" to "a".repeat(500))).length)
    }
}
