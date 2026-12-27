package onl.sunny.openbeat

import onl.sunny.openbeat.protocol.Pixels
import onl.sunny.openbeat.ui.ClockPosition
import onl.sunny.openbeat.ui.CustomFace
import onl.sunny.openbeat.ui.DigitStyle
import onl.sunny.openbeat.ui.FaceDesign
import onl.sunny.openbeat.ui.FaceFile
import onl.sunny.openbeat.ui.FaceItem
import onl.sunny.openbeat.ui.FaceTheme
import onl.sunny.openbeat.ui.PhotoCrop
import onl.sunny.openbeat.ui.Spot
import onl.sunny.openbeat.ui.customFace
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
        assertThrows(IOException::class.java) { faceDesign(mapOf("format" to "3"), null) }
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

    private fun custom(table: String): CustomFace {
        // 14 pictures of 2 × 1 in the first row, and one of 3 × 2 below it. Every pixel is different.
        val sheet = Pixels(28, 3, IntArray(28 * 3) { it })
        return customFace(mapOf("width" to "240", "height" to "280", "parts" to table), sheet, byteArrayOf(1, 2), byteArrayOf(3))
    }

    @Test
    fun partsAreCutFromTheSheet() {
        val face = custom("HOUR_1,238,279,2,1,0;COLON,0,0,3,2,1;AM_PM,5,5,2,1,0")
        val (hour, colon, half) = face.parts
        assertEquals(14, hour.images.size)
        assertArrayEquals(intArrayOf(26, 27), hour.images.last().argb)
        assertArrayEquals(intArrayOf(28, 29, 30, 56, 57, 58), colon.images.single().argb)
        assertEquals(listOf(0, 2, 0, 2), half.images.map { it.argb.first() })

        val design = FaceDesign(theme = FaceTheme.CUSTOM, custom = face)
        val back = FaceFile.read(FaceFile(faceValues("A", design), byteArrayOf(9), face.sheet, face.design).write().inputStream())
        assertArrayEquals(face.sheet, back.parts)
        assertArrayEquals(face.design, back.design)
        assertEquals("2", back.values["format"])
        assertEquals(face.table, back.values["parts"])
        assertThrows(IOException::class.java) { faceDesign(back.values, null) }
    }

    @Test
    fun badPartsAreRefused() {
        val bad = listOf(
            "", "HOUR_1", "HOUR_1,0,0,2,1", "HOUR_1,0,0,2,1,0,0", "NOPE,0,0,2,1,0", "BACKGROUND,0,0,2,1,0", "HOUR_1,239,0,2,1,0", "HOUR_1,-1,0,2,1,0",
            "HOUR_1,0,0,0,1,0", "HOUR_1,0,0,3,1,0", "HOUR_1,0,0,2,1,3", "HOUR_1,0,0,2,1,-1", "HOUR_1,0,0,2,4,0", "COLON,0,0,2147483647,1,0",
            "HOUR_1,0,0,2,1,0;HOUR_1,9,9,2,1,0", "HOUR_1,x,0,2,1,0",
        )
        for (table in bad) assertThrows(table, IOException::class.java) { custom(table) }
    }
}
