package onl.sunny.openbeat.ui

import kotlin.math.abs

/** Something on a face that is placed as a whole. [PROMPT] and [CURSOR] only exist in the terminal style. */
enum class FaceItem(val label: String) {
    WEEKDAY("Weekday"), DATE("Date"), AM_PM("AM/PM"),
    CLOCK("Clock"),
    STEPS("Steps"), HEART("Heart rate"), BATTERY("Battery"),
    PROMPT("Prompt"), CURSOR("Cursor"),
}

/** Where items go until the user moves them, from top to bottom. */
private val ROWS = listOf(
    listOf(FaceItem.WEEKDAY, FaceItem.DATE, FaceItem.AM_PM),
    listOf(FaceItem.CLOCK),
    listOf(FaceItem.STEPS, FaceItem.HEART, FaceItem.BATTERY),
)
private val TERMINAL_LINES = listOf(
    listOf(FaceItem.PROMPT),
    listOf(FaceItem.CLOCK, FaceItem.AM_PM),
    listOf(FaceItem.WEEKDAY, FaceItem.DATE),
    listOf(FaceItem.BATTERY),
    listOf(FaceItem.STEPS),
    listOf(FaceItem.HEART),
    listOf(FaceItem.CURSOR),
)

enum class ClockPosition(val label: String) { TOP("Top"), MIDDLE("Middle"), BOTTOM("Bottom") }

data class Block(val width: Int, val height: Int)

data class Spot(val x: Int, val y: Int)

fun spotsToText(spots: Map<FaceItem, Spot>) = spots.entries.joinToString(";") { (item, spot) -> "${item.name},${spot.x},${spot.y}" }

/** Leaves out anything it does not understand. */
fun spotsFromText(text: String): Map<FaceItem, Spot> = text.split(";").mapNotNull { entry ->
    val parts = entry.split(",")
    val item = FaceItem.entries.find { it.name == parts[0] }
    val x = parts.getOrNull(1)?.toIntOrNull()
    val y = parts.getOrNull(2)?.toIntOrNull()
    if (item == null || x == null || y == null) null else item to Spot(x, y)
}.toMap()

/**
 * Decides where items go on a screen of [width] by [height]: always fully on it, and never over each other.
 * A [terminal] has lines that start at the same edge, other faces have centred rows.
 */
class FaceLayout(private val width: Int, private val height: Int, private val terminal: Boolean = false) {

    /** Keeps items where the user [placed] them, as far as they still fit there. The others get their usual place. */
    fun arrange(blocks: Map<FaceItem, Block>, position: ClockPosition, placed: Map<FaceItem, Spot>): Map<FaceItem, Spot> {
        val usual = rows(blocks, position)
        if (placed.isEmpty()) return usual
        val done = mutableMapOf<FaceItem, Spot>()
        // The clock is the hardest to fit, and what the user placed goes before what was just switched on.
        for (item in blocks.keys.sortedBy { if (it == FaceItem.CLOCK) 0 else if (it in placed) 1 else 2 }) {
            done[item] = nearest(item, placed[item] ?: usual.getValue(item), blocks, done) ?: return usual
        }
        return done
    }

    /** Where [item] ends up when dragged to [to], or null if there is no room for it at all. */
    fun drag(item: FaceItem, to: Spot, blocks: Map<FaceItem, Block>, spots: Map<FaceItem, Spot>): Spot? {
        val block = blocks.getValue(item)
        val others = spots - item
        val centre = (width - block.width) / 2
        val level = others.map { (other, spot) -> spot.y + (blocks.getValue(other).height - block.height) / 2 }
            .minByOrNull { abs(it - to.y) }
        val edge = others.values.filter { terminal }.map { it.x }.minByOrNull { abs(it - to.x) }
        val snapped = Spot(
            if (edge != null && abs(edge - to.x) <= SNAP) edge else if (abs(to.x - centre) <= SNAP) centre else to.x,
            if (level != null && abs(level - to.y) <= SNAP) level else to.y,
        )
        return nearest(item, snapped, blocks, others)
    }

    /** The item at [x], [y], or the closest one within a finger's reach. */
    fun itemAt(x: Float, y: Float, blocks: Map<FaceItem, Block>, spots: Map<FaceItem, Spot>): FaceItem? {
        fun away(at: Float, from: Int, size: Int) = maxOf(from - at, at - (from + size), 0f)
        return spots.map { (item, spot) ->
            val block = blocks.getValue(item)
            item to maxOf(away(x, spot.x, block.width), away(y, spot.y, block.height))
        }.filter { it.second <= REACH }.minByOrNull { it.second }?.first
    }

    private fun rows(blocks: Map<FaceItem, Block>, position: ClockPosition): Map<FaceItem, Spot> {
        val rows = (if (terminal) TERMINAL_LINES else ROWS).map { row -> row.filter { it in blocks } }.filter { it.isNotEmpty() }
        fun tall(row: List<FaceItem>) = row.maxOf { blocks.getValue(it).height }
        val between = if (terminal) height / 28 else height / 20
        fun space(row: List<FaceItem>) = if (terminal || row.first() in ROWS.first()) width / 22 else width / 15
        fun wide(row: List<FaceItem>) = row.sumOf { blocks.getValue(it).width } + space(row) * (row.size - 1)
        val left = (width - rows.maxOf(::wide)) / 2
        val total = rows.sumOf { tall(it) + between } - between
        var y = when (position) {
            ClockPosition.TOP -> height / 9
            ClockPosition.MIDDLE -> (height - total) / 2
            ClockPosition.BOTTOM -> height - height / 9 - total
        }
        return buildMap {
            for (row in rows) {
                var x = if (terminal) left else (width - wide(row)) / 2
                for (item in row) {
                    put(item, Spot(x, y))
                    x += blocks.getValue(item).width + space(row)
                }
                y += tall(row) + between
            }
        }
    }

    /** The free spot closest to [to]. It always lines up with [to], another item or the edge of the screen. */
    private fun nearest(item: FaceItem, to: Spot, blocks: Map<FaceItem, Block>, others: Map<FaceItem, Spot>): Spot? {
        val block = blocks.getValue(item)
        val taken = others.map { (other, spot) -> spot to blocks.getValue(other) }
        val right = width - block.width
        val bottom = height - block.height
        if (right < 0 || bottom < 0) return null
        val xs = taken.flatMap { (s, b) -> listOf(s.x - block.width, s.x + b.width) }.filter { it in 0..right } + to.x.coerceIn(0, right)
        val ys = taken.flatMap { (s, b) -> listOf(s.y - block.height, s.y + b.height) }.filter { it in 0..bottom } + to.y.coerceIn(0, bottom)
        return xs.flatMap { x -> ys.map { y -> Spot(x, y) } }
            .filter { (x, y) ->
                taken.none { (s, b) -> x < s.x + b.width && s.x < x + block.width && y < s.y + b.height && s.y < y + block.height }
            }
            .minByOrNull { (it.x - to.x) * (it.x - to.x) + (it.y - to.y) * (it.y - to.y) }
    }

    private companion object {
        const val SNAP = 4
        const val REACH = 10f
    }
}