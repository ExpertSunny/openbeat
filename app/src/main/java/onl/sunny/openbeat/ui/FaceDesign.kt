package onl.sunny.openbeat.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.PathParser
import androidx.core.graphics.createBitmap
import onl.sunny.openbeat.protocol.Face
import onl.sunny.openbeat.protocol.FaceElement
import onl.sunny.openbeat.protocol.FacePart
import onl.sunny.openbeat.protocol.Pixels
import onl.sunny.openbeat.protocol.WatchScreen
import java.time.LocalDateTime
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class DigitStyle(val label: String, private val family: String, private val weight: Int) {
    BOLD("Bold", "sans-serif-black", Typeface.NORMAL),
    CLEAN("Clean", "sans-serif-medium", Typeface.NORMAL),
    THIN("Thin", "sans-serif-light", Typeface.NORMAL),
    TALL("Tall", "sans-serif-condensed", Typeface.BOLD),
    CLASSIC("Classic", "serif", Typeface.BOLD),
    ;

    val typeface: Typeface get() = Typeface.create(family, weight)
}

/** [CUSTOM] is for faces from the web editor, whose pictures come with the file. */
enum class FaceTheme(val label: String) { STANDARD("Standard"), TERMINAL("Terminal"), CUSTOM("Web editor") }

/** Where a photo sits: [zoom] of 1 just fills the screen, [x] and [y] run from 0 to 1 over what is cropped. */
data class PhotoCrop(val zoom: Float = 1f, val x: Float = 0.5f, val y: Float = 0.5f) {
    companion object {
        const val MAX_ZOOM = 5f
    }
}

/** Whether the phone writes 25/12 and not 12/25. [order] is what Android calls the date format order. */
fun dayFirst(order: CharArray) = order.indexOf('d') < order.indexOf('M')

data class FaceDesign(
    val photo: Bitmap? = null,
    val crop: PhotoCrop = PhotoCrop(),
    val backgroundColor: Int = 0xff000000.toInt(),
    val theme: FaceTheme = FaceTheme.STANDARD,
    val style: DigitStyle = DigitStyle.BOLD,
    val color: Int = 0xffffffff.toInt(),
    val position: ClockPosition = ClockPosition.MIDDLE,
    val extras: Set<FaceItem> = EXTRAS,
    /** Where the user dragged things. Empty until the first drag. */
    val placed: Map<FaceItem, Spot> = emptyMap(),
    /** Who is logged in to the terminal. */
    val prompt: String = DEFAULT_PROMPT,
    /** For [prompt] and the sign after it. Null is the same as [color]. */
    val promptColor: Int? = null,
    /** Only with [FaceTheme.CUSTOM], where it replaces everything but the photo. */
    val custom: CustomFace? = null,
) {
    companion object {
        val EXTRAS = FaceItem.entries.toSet() - setOf(FaceItem.CLOCK, FaceItem.PROMPT, FaceItem.CURSOR)

        const val DEFAULT_PROMPT = "user@watch"

        /** With what follows it, this still fits on one line. */
        private const val MAX_PROMPT = 12

        /** Every character has to exist in the terminal font. */
        fun cleanPrompt(text: String) = text.filter { it in '!'..'~' }.take(MAX_PROMPT)

        /** The AM/PM mark only makes sense with a 12-hour clock. */
        fun initial(is24Hour: Boolean) =
            FaceDesign(extras = if (is24Hour) EXTRAS - FaceItem.AM_PM else EXTRAS)
    }
}

/** Turns a [FaceDesign] into the pictures the watch needs. */
class FaceRenderer(private val screen: WatchScreen) {
    private val w = screen.width
    private val h = screen.height

    fun background(photo: Bitmap?, crop: PhotoCrop, color: Int): Pixels {
        val bitmap = createBitmap(w, h)
        val canvas = Canvas(bitmap)
        canvas.drawColor(color or OPAQUE)
        if (photo != null) {
            val scale = fill(photo) * crop.zoom
            val matrix = Matrix().apply {
                setScale(scale, scale)
                postTranslate((w - photo.width * scale) * crop.x, (h - photo.height * scale) * crop.y)
            }
            canvas.drawBitmap(photo, matrix, Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG))
        }
        return bitmap.pixels()
    }

    /** Moves [crop] by a drag of [dx] and [dy] watch pixels and a pinch of [zoomBy]. */
    fun move(photo: Bitmap, crop: PhotoCrop, dx: Float, dy: Float, zoomBy: Float): PhotoCrop {
        val zoom = (crop.zoom * zoomBy).coerceIn(1f, PhotoCrop.MAX_ZOOM)
        val scale = fill(photo) * zoom
        fun shift(at: Float, by: Float, hidden: Float) = if (hidden < 1f) 0.5f else (at - by / hidden).coerceIn(0f, 1f)
        return PhotoCrop(zoom, shift(crop.x, dx, photo.width * scale - w), shift(crop.y, dy, photo.height * scale - h))
    }

    private fun fill(photo: Bitmap) = max(w.toFloat() / photo.width, h.toFloat() / photo.height)

    fun layout(theme: FaceTheme) = FaceLayout(w, h, terminal = theme == FaceTheme.TERMINAL)

    /** The pictures of the clock and of everything in [FaceDesign.extras], not placed yet. */
    fun items(design: FaceDesign, dayFirst: Boolean): Map<FaceItem, FacePicture> = when (design.theme) {
        FaceTheme.STANDARD -> standard(design.style, design.color, design.extras, dayFirst)
        FaceTheme.TERMINAL -> terminal(design, dayFirst)
        FaceTheme.CUSTOM -> emptyMap()
    }

    private fun terminal(design: FaceDesign, dayFirst: Boolean): Map<FaceItem, FacePicture> {
        val color = design.color
        val extras = design.extras
        val type = TerminalType(if (screen.round) w / 28 else (w * 0.046f).roundToInt())
        fun fixed(text: String, ink: Int = color) = Cell(null, listOf(type.text(text, ink)))
        fun prompt(command: String): List<Cell> {
            val name = design.prompt.ifEmpty { FaceDesign.DEFAULT_PROMPT }
            val ink = design.promptColor ?: color
            // As in a real shell, root gets another sign.
            return listOf(fixed(name, ink), fixed(":~ "), fixed(if (name.startsWith("root@")) "# " else "$ ", ink), fixed(command))
        }
        fun label(name: String) = fixed("[$name]".padEnd(7))
        fun digits(ink: Int, vararg elements: FaceElement): List<Cell> {
            val images = Face.DIGITS.map { type.text(it.toString(), ink) }
            return elements.map { Cell(it, images) }
        }
        fun words(element: FaceElement, words: List<String>, ink: Int): Cell {
            val images = words.map { type.text(it, ink) }
            return Cell(element, images + images)
        }
        return (extras + setOf(FaceItem.PROMPT, FaceItem.CLOCK, FaceItem.CURSOR)).associateWith { item ->
            FacePicture(
                when (item) {
                    FaceItem.PROMPT -> prompt("now")
                    FaceItem.CURSOR -> prompt("_")
                    FaceItem.CLOCK -> listOf(label("TIME")) + digits(TERMINAL_TIME, FaceElement.HOUR_1, FaceElement.HOUR_2) +
                        Cell(FaceElement.COLON, listOf(type.text(":", TERMINAL_TIME))) +
                        digits(TERMINAL_TIME, FaceElement.MINUTE_1, FaceElement.MINUTE_2)
                    FaceItem.AM_PM -> listOf(words(FaceElement.AM_PM, HALVES, TERMINAL_TIME))
                    FaceItem.WEEKDAY -> listOf(label("DATE"), words(FaceElement.WEEKDAY, WEEKDAYS, TERMINAL_DATE))
                    FaceItem.DATE -> {
                        val day = digits(TERMINAL_DATE, FaceElement.DAY_1, FaceElement.DAY_2)
                        val month = digits(TERMINAL_DATE, FaceElement.MONTH_1, FaceElement.MONTH_2)
                        val slash = Cell(FaceElement.DATE_SLASH, listOf(type.text("/", TERMINAL_DATE)))
                        val date = if (dayFirst) day + slash + month else month + slash + day
                        // The line has one label, in front of whatever comes first.
                        if (FaceItem.WEEKDAY in extras) date else listOf(label("DATE")) + date
                    }
                    FaceItem.BATTERY -> listOf(label("BATT"), Cell(FaceElement.BATTERY, listOf(1, 3, 5, 8, 10).map(type::bar)))
                    FaceItem.STEPS -> listOf(label("STEP")) + digits(
                        TERMINAL_STEPS, FaceElement.STEPS_1, FaceElement.STEPS_2, FaceElement.STEPS_3, FaceElement.STEPS_4, FaceElement.STEPS_5,
                    )
                    FaceItem.HEART -> listOf(label("BPM")) +
                        digits(TERMINAL_HEART, FaceElement.HEART_1, FaceElement.HEART_2, FaceElement.HEART_3)
                },
            )
        }
    }

    /** Fixed text has no place of its own in the file, so it becomes part of the background. */
    fun withFixedText(background: Pixels, items: Map<FaceItem, FacePicture>, spots: Map<FaceItem, Spot>): Pixels {
        val fixed = items.flatMap { (item, picture) -> picture.fixedAt(spots.getValue(item)) }
        if (fixed.isEmpty()) return background
        val bitmap = background.bitmap()
        val canvas = Canvas(bitmap)
        for ((spot, image) in fixed) canvas.drawBitmap(image.bitmap(), spot.x.toFloat(), spot.y.toFloat(), null)
        return bitmap.pixels()
    }

    private fun standard(style: DigitStyle, color: Int, extras: Set<FaceItem>, dayFirst: Boolean): Map<FaceItem, FacePicture> {
        val clock = Glyphs(style.typeface, color, maxWidth = w * 0.2f, maxHeight = h * 0.24f)
        val small = Glyphs(Typeface.create("sans-serif-medium", Typeface.NORMAL), color, maxWidth = w * 0.046f, maxHeight = h * 0.056f)
        val digits = small.digits()
        return (extras + FaceItem.CLOCK).associateWith { item ->
            FacePicture(
                when (item) {
                    FaceItem.CLOCK -> clock(clock)
                    FaceItem.WEEKDAY -> listOf(weekday(small))
                    FaceItem.DATE -> date(small, digits, dayFirst)
                    FaceItem.AM_PM -> listOf(amPm(small))
                    FaceItem.STEPS -> listOf(Cell(FaceElement.STEPS_ICON, listOf(icon(Icons.STEPS_PATH, small.height, color)), ICON_GAP)) +
                        listOf(FaceElement.STEPS_1, FaceElement.STEPS_2, FaceElement.STEPS_3, FaceElement.STEPS_4, FaceElement.STEPS_5).map { Cell(it, digits) }
                    FaceItem.HEART -> listOf(Cell(FaceElement.HEART_ICON, listOf(icon(Icons.HEART_PATH, small.height, color)), ICON_GAP)) +
                        listOf(FaceElement.HEART_1, FaceElement.HEART_2, FaceElement.HEART_3).map { Cell(it, digits) }
                    FaceItem.BATTERY -> listOf(Cell(FaceElement.BATTERY, (0..4).map { battery(it, small.height, color) }))
                    FaceItem.PROMPT, FaceItem.CURSOR -> error("Only in the terminal style")
                },
            )
        }
    }

    /** One element, or fixed text when [element] is null, with [space] left free after it. */
    class Cell(val element: FaceElement?, val images: List<Pixels>, val space: Int = 0) {
        val width get() = images.first().width
    }

    /** An item as a row of [cells]. */
    class FacePicture(private val cells: List<Cell>) {
        val block = Block(cells.sumOf { it.width + it.space }, cells.maxOf { it.images.first().height })

        fun at(spot: Spot): List<FacePart> =
            placed(spot).mapNotNull { (at, cell) -> cell.element?.let { FacePart(it, at.x, at.y, cell.images) } }

        fun fixedAt(spot: Spot): List<Pair<Spot, Pixels>> =
            placed(spot).filter { it.second.element == null }.map { (at, cell) -> at to cell.images.single() }

        private fun placed(spot: Spot): List<Pair<Spot, Cell>> {
            var x = spot.x
            return cells.map { cell -> (Spot(x, spot.y) to cell).also { x += cell.width + cell.space } }
        }
    }

    private fun clock(glyphs: Glyphs): List<Cell> {
        val digits = glyphs.digits()
        return listOf(
            Cell(FaceElement.HOUR_1, digits), Cell(FaceElement.HOUR_2, digits),
            Cell(FaceElement.COLON, listOf(glyphs.text(":", (glyphs.width * 0.45f).roundToInt()))),
            Cell(FaceElement.MINUTE_1, digits), Cell(FaceElement.MINUTE_2, digits),
        )
    }

    /** The watch wants words twice: for Chinese and for every other language. English serves both. */
    private fun words(glyphs: Glyphs, words: List<String>): List<Pixels> {
        val width = words.maxOf(glyphs::measure)
        val images = words.map { glyphs.text(it, width) }
        return images + images
    }

    private fun amPm(glyphs: Glyphs) = Cell(FaceElement.AM_PM, words(glyphs, HALVES))

    private fun weekday(glyphs: Glyphs) =
        Cell(FaceElement.WEEKDAY, words(glyphs, WEEKDAYS))

    private fun date(glyphs: Glyphs, digits: List<Pixels>, dayFirst: Boolean): List<Cell> {
        val day = listOf(FaceElement.DAY_1, FaceElement.DAY_2)
        val month = listOf(FaceElement.MONTH_1, FaceElement.MONTH_2)
        val (first, second) = if (dayFirst) day to month else month to day
        return first.map { Cell(it, digits) } + Cell(FaceElement.DATE_SLASH, listOf(glyphs.text("/", glyphs.width))) +
            second.map { Cell(it, digits) }
    }
    private fun icon(path: String, size: Int, color: Int): Pixels {
        val bitmap = createBitmap(size, size)
        val shape = PathParser().parsePathString(path).toPath().asAndroidPath()
        Canvas(bitmap).apply { scale(size / 24f, size / 24f) }.drawPath(shape, paint(color))
        return bitmap.pixels()
    }

    private fun battery(level: Int, height: Int, color: Int): Pixels {
        val width = height * 3 / 2
        val bitmap = createBitmap(width, height)
        val canvas = Canvas(bitmap)
        val top = height * 0.2f
        val bottom = height - top
        val outline = paint(color).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f }
        canvas.drawRoundRect(RectF(1f, top, width - 4f, bottom), 2.5f, 2.5f, outline)
        canvas.drawRect(width - 3f, height * 0.38f, width - 1f, height * 0.62f, paint(color))
        val inside = width - 4f - 1f - 5f
        // An empty battery still shows a sliver, so that it does not look like a missing one.
        canvas.drawRect(3.5f, top + 2.5f, 3.5f + max(1.5f, inside * level / 4), bottom - 2.5f, paint(color))
        return bitmap.pixels()
    }

    /** The finished screen with example readings, used on the page and in the watch's own face list. */
    fun picture(background: Pixels, overlay: List<FacePart>, now: LocalDateTime): Bitmap {
        val bitmap = background.bitmap()
        val canvas = Canvas(bitmap)
        val halfDay = overlay.any { it.element == FaceElement.AM_PM }
        for (part in overlay) {
            val image = part.images[example(part.element, now, halfDay)]
            canvas.drawBitmap(image.bitmap(), part.x.toFloat(), part.y.toFloat(), null)
        }
        return bitmap
    }

    /** A face from the web editor is made for one size of screen. */
    fun fits(face: CustomFace) = face.width == w && face.height == h

    /** All steps in one, for the gallery. */
    fun preview(design: FaceDesign, dayFirst: Boolean, now: LocalDateTime): Bitmap {
        if (design.custom != null) {
            return picture(background(design.photo, design.crop, design.backgroundColor), if (fits(design.custom)) design.custom.parts else emptyList(), now)
        }
        val items = items(design, dayFirst)
        val spots = layout(design.theme).arrange(items.mapValues { it.value.block }, design.position, design.placed)
        val background = withFixedText(background(design.photo, design.crop, design.backgroundColor), items, spots)
        return picture(background, items.flatMap { (item, picture) -> picture.at(spots.getValue(item)) }, now)
    }

    private fun example(element: FaceElement, now: LocalDateTime, halfDay: Boolean): Int {
        val hour = if (halfDay) (now.hour + 11) % 12 + 1 else now.hour
        fun digit(value: Int, place: Int) = Face.DIGITS.indexOf('0' + value / place % 10)
        return when (element) {
            FaceElement.HOUR_1 -> digit(hour, 10)
            FaceElement.HOUR_2 -> digit(hour, 1)
            FaceElement.MINUTE_1 -> digit(now.minute, 10)
            FaceElement.MINUTE_2 -> digit(now.minute, 1)
            FaceElement.DAY_1 -> digit(now.dayOfMonth, 10)
            FaceElement.DAY_2 -> digit(now.dayOfMonth, 1)
            FaceElement.MONTH_1 -> digit(now.monthValue, 10)
            FaceElement.MONTH_2 -> digit(now.monthValue, 1)
            FaceElement.AM_PM -> 2 + now.hour / 12
            FaceElement.WEEKDAY -> 7 + now.dayOfWeek.value % 7
            FaceElement.STEPS_1 -> digit(EXAMPLE_STEPS, 10_000)
            FaceElement.STEPS_2 -> digit(EXAMPLE_STEPS, 1_000)
            FaceElement.STEPS_3 -> digit(EXAMPLE_STEPS, 100)
            FaceElement.STEPS_4 -> digit(EXAMPLE_STEPS, 10)
            FaceElement.STEPS_5 -> digit(EXAMPLE_STEPS, 1)
            FaceElement.HEART_1 -> digit(EXAMPLE_BPM, 100)
            FaceElement.HEART_2 -> digit(EXAMPLE_BPM, 10)
            FaceElement.HEART_3 -> digit(EXAMPLE_BPM, 1)
            FaceElement.BATTERY -> 3
            else -> 0
        }
    }

    /** The complete file for the watch. */
    fun file(background: Pixels, overlay: List<FacePart>, now: LocalDateTime): ByteArray {
        // The watch shows this in its face list, so it is a small picture with a dark edge.
        val list = createBitmap(w, h)
        val canvas = Canvas(list)
        canvas.drawColor(OPAQUE)
        val inner = RectF(w * 0.1f, h * 0.1f, w * 0.9f, h * 0.9f)
        val radius = if (screen.round) inner.width() / 2 else w * 0.1f
        canvas.clipPath(Path().apply { addRoundRect(inner, radius, radius, Path.Direction.CW) })
        canvas.drawBitmap(picture(background, overlay, now), null, inner, Paint(Paint.FILTER_BITMAP_FLAG))
        val fixed = listOf(
            FacePart(FaceElement.BACKGROUND, 0, 0, listOf(background)),
            FacePart(FaceElement.PREVIEW, 0, 0, listOf(list.pixels())),
        )
        return Face.encode(w, h, screen.formatLevel, fixed + overlay)
    }

    /** Characters drawn into cells of one size, as large as fits [maxWidth] and [maxHeight]. */
    private class Glyphs(typeface: Typeface, color: Int, maxWidth: Float, maxHeight: Float) {
        private val paint = paint(color).apply { this.typeface = typeface; textAlign = Paint.Align.CENTER }
        val width: Int
        val height: Int
        private val baseline: Float

        init {
            paint.textSize = 100f
            val widest = "0123456789".maxOf { paint.measureText(it.toString()) }
            val bounds = android.graphics.Rect()
            paint.getTextBounds("0123456789", 0, 10, bounds)
            paint.textSize = 100f * min(maxWidth / widest, (maxHeight - 2) / bounds.height())
            width = ceil(widest * paint.textSize / 100f).toInt()
            height = ceil(bounds.height() * paint.textSize / 100f).toInt() + 2
            baseline = 1 - bounds.top * paint.textSize / 100f
        }

        fun measure(text: String) = ceil(paint.measureText(text)).toInt() + 1
        fun digits() = Face.DIGITS.map { text(it.toString(), width) }
        fun text(text: String, width: Int): Pixels {
            val bitmap = createBitmap(width, height)
            Canvas(bitmap).drawText(text, width / 2f, baseline, paint)
            return bitmap.pixels()
        }
    }

    /** Terminal text, where every character takes [cell] pixels. */
    private class TerminalType(private val cell: Int) {
        private val paint = paint(0).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            textSize = 100f
            textSize = 100f * cell / measureText("0")
        }
        private val metrics = paint.fontMetrics
        private val height = ceil(metrics.descent - metrics.ascent).toInt()

                /** Ten steps, of which [filled] are on. Turns red when almost empty. */
        fun bar(filled: Int): Pixels {
            val ink = if (filled == 1) TERMINAL_HEART else TERMINAL_BATTERY
            return text("[" + "#".repeat(filled).padEnd(10, '.') + "]", ink)
        }

        fun text(text: String, ink: Int): Pixels {
            val bitmap = createBitmap(cell * text.length, height)
            val canvas = Canvas(bitmap)
            paint.color = ink
            text.forEachIndexed { i, char ->
                canvas.drawText(char.toString(), (i + 0.5f) * cell, -metrics.ascent, paint)
            }
            return bitmap.pixels()
        }
    }

    private companion object {
        val HALVES = listOf("AM", "PM")
        val WEEKDAYS = listOf("SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT")
        const val TERMINAL_TIME = 0xffffd54a.toInt()
        const val TERMINAL_DATE = 0xffb8f04a.toInt()
        const val TERMINAL_BATTERY = 0xff2ee65c.toInt()
        const val TERMINAL_STEPS = 0xff6cb6ff.toInt()
        const val TERMINAL_HEART = 0xffff4d4d.toInt()
        const val OPAQUE = 0xff000000.toInt()
        const val ICON_GAP = 3
        const val EXAMPLE_STEPS = 10_240
        const val EXAMPLE_BPM = 72

        fun paint(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

        fun Pixels.bitmap(): Bitmap = createBitmap(width, height).also { it.setPixels(argb, 0, width, 0, 0, width, height) }

        fun Bitmap.pixels(): Pixels {
            val argb = IntArray(width * height)
            getPixels(argb, 0, width, 0, 0, width, height)
            return Pixels(width, height, argb)
        }
    }
}

/** Reads a picked photo, scaled down to what a watch screen can use. Returns null if it cannot be read. */
fun loadPhoto(context: Context, uri: Uri): Bitmap? = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            val shrink = min(1f, PHOTO_SIZE.toFloat() / min(info.size.width, info.size.height))
            decoder.setTargetSize(max(1, (info.size.width * shrink).roundToInt()), max(1, (info.size.height * shrink).roundToInt()))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } else {
        fun <T> open(read: (java.io.InputStream) -> T) = context.contentResolver.openInputStream(uri)?.use(read)
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open { BitmapFactory.decodeStream(it, null, size) }
        open { stream ->
            BitmapFactory.decodeStream(stream, null, BitmapFactory.Options().apply {
                inSampleSize = max(1, min(size.outWidth, size.outHeight) / PHOTO_SIZE)
            })
        }
    }
}.getOrNull()

internal const val PHOTO_SIZE = 1000
