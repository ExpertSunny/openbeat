package onl.sunny.openbeat.ui

import onl.sunny.openbeat.protocol.Face
import onl.sunny.openbeat.protocol.FaceElement
import onl.sunny.openbeat.protocol.FacePart
import onl.sunny.openbeat.protocol.Pixels
import java.io.IOException

/**
 * A face from the web editor in docs/editor, for a screen of [width] by [height]. [table] and [sheet]
 * are what [parts] were read from. [design] is passed on as it is, so that the editor can open the face again.
 */
class CustomFace(val width: Int, val height: Int, val table: String, val parts: List<FacePart>, val sheet: ByteArray, val design: ByteArray?)

/** How many pictures a part has in the file. Null for those that are not allowed in it. */
private fun pictures(element: FaceElement): Int? = when (element) {
    FaceElement.BACKGROUND, FaceElement.PREVIEW -> null
    FaceElement.COLON, FaceElement.DATE_SLASH, FaceElement.HEART_ICON, FaceElement.STEPS_ICON -> 1
    FaceElement.BATTERY -> 5
    FaceElement.AM_PM -> 2
    FaceElement.WEEKDAY -> 7
    else -> Face.DIGITS.length
}

/**
 * Cuts the parts out of [sheet]. The table has "element,x,y,width,height,row" for each, separated by
 * semicolons. Its pictures lie side by side in the sheet, from the left edge, with their top at [row].
 */
fun customFace(values: Map<String, String>, sheet: Pixels, sheetFile: ByteArray, design: ByteArray?): CustomFace {
    fun damaged(): Nothing = throw IOException("Its pictures are damaged")
    val width = values["width"]?.toIntOrNull() ?: damaged()
    val height = values["height"]?.toIntOrNull() ?: damaged()
    val table = values["parts"].orEmpty()
    val parts = table.split(";").filter { it.isNotEmpty() }.map { entry ->
        val fields = entry.split(",")
        val element = FaceElement.entries.find { it.name == fields[0] } ?: damaged()
        val count = pictures(element) ?: damaged()
        val numbers = fields.drop(1).map { it.toIntOrNull() ?: damaged() }
        if (numbers.size != 5) damaged()
        val (x, y, w, h, row) = numbers
        if (w !in 1..width || h !in 1..height || x !in 0..width - w || y !in 0..height - h) damaged()
        if (row !in 0..sheet.height - h || w * count > sheet.width) damaged()
        val images = List(count) { n ->
            Pixels(w, h, IntArray(w * h) { sheet.argb[(row + it / w) * sheet.width + n * w + it % w] })
        }
        // The watch wants words twice: for Chinese and for every other language.
        FacePart(element, x, y, if (element == FaceElement.WEEKDAY || element == FaceElement.AM_PM) images + images else images)
    }
    if (parts.isEmpty() || parts.distinctBy { it.element }.size != parts.size) damaged()
    return CustomFace(width, height, table, parts, sheetFile, design)
}