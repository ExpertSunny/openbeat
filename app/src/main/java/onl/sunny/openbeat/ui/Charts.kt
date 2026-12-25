package onl.sunny.openbeat.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import onl.sunny.openbeat.protocol.SleepStage
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** A label under the plot, [at] a position in the same units as the data. */
class Tick(val at: Float, val label: String)

class Part(val value: Float, val color: Color)

/** Columns at 0, 1, 2 … Each is a stack of parts, bottom first; an empty stack leaves a gap. */
@Composable
fun ColumnChart(
    columns: List<List<Part>>,
    ticks: List<Tick>,
    description: String,
    selected: Int?,
    onSelect: (Int) -> Unit,
    formatY: (Float) -> String,
    yUnit: Float = 1f,
) {
    val scale = Scale.from(0f, columns.maxOfOrNull { c -> c.sumOf { it.value.toDouble() }.toFloat() } ?: 0f, yUnit)
    Plot(description, onTouch = { onSelect((it * columns.size).toInt().coerceIn(columns.indices)) }) { measurer, style ->
        val area = frame(measurer, style, scale, formatY)
        val slot = area.width / columns.size
        val width = (slot - 2.dp.toPx()).coerceAtMost(minOf(24.dp.toPx(), slot * 0.7f)).coerceAtLeast(1f)
        val gap = 2.dp.toPx()
        columns.forEachIndexed { i, parts ->
            val left = area.left + slot * i + (slot - width) / 2
            val alpha = if (selected == null || selected == i) 1f else 0.45f
            var base = 0f
            val visible = parts.filter { it.value > 0 }
            visible.forEachIndexed { p, part ->
                val bottom = area.y(scale, base) - if (p > 0) gap else 0f
                base += part.value
                val top = area.y(scale, base)
                if (bottom > top) {
                    column(Rect(left, top, left + width, bottom), part.color.copy(alpha = alpha), rounded = p == visible.lastIndex)
                }
            }
        }
        ticks.forEach { xLabel(measurer, style, area, area.left + slot * (it.at + 0.5f), it.label) }
    }
}

/**
 * A line through [points], broken wherever neighbours are more than [maxGap] apart.
 * The y axis always covers [yAtLeast], and more if the points need it.
 */
@Composable
fun LineChart(
    points: List<Offset>,
    xRange: ClosedFloatingPointRange<Float>,
    maxGap: Float,
    ticks: List<Tick>,
    color: Color,
    description: String,
    selected: Int?,
    onSelect: (Int) -> Unit,
    markers: Boolean = false,
    yAtLeast: ClosedFloatingPointRange<Float>? = null,
) {
    val levels = points.map { it.y } + listOfNotNull(yAtLeast?.start, yAtLeast?.endInclusive)
    val scale = Scale.from(levels.minOrNull() ?: 0f, levels.maxOrNull() ?: 0f, 1f)
    val span = xRange.endInclusive - xRange.start
    Plot(description, onTouch = { at ->
        val x = xRange.start + at * span
        points.indices.minByOrNull { abs(points[it].x - x) }?.let(onSelect)
    }) { measurer, style ->
        val area = frame(measurer, style, scale) { it.toInt().toString() }
        fun place(p: Offset) = Offset(area.left + (p.x - xRange.start) / span * area.width, area.y(scale, p.y))

        val path = Path()
        points.forEachIndexed { i, p ->
            val at = place(p)
            val joined = i > 0 && p.x - points[i - 1].x <= maxGap
            if (joined) path.lineTo(at.x, at.y) else path.moveTo(at.x, at.y)
            // A reading with no neighbours would otherwise be invisible.
            val alone = !joined && (i == points.lastIndex || points[i + 1].x - p.x > maxGap)
            if (markers || alone) drawCircle(color, (if (markers) 4 else 2).dp.toPx(), at)
        }
        drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        ticks.forEach { xLabel(measurer, style, area, area.left + (it.at - xRange.start) / span * area.width, it.label) }

        selected?.let(points::getOrNull)?.let {
            val at = place(it)
            drawLine(Palette.muted, Offset(at.x, area.top), Offset(at.x, area.bottom), 1.dp.toPx())
            drawCircle(Palette.card, 6.dp.toPx(), at)
            drawCircle(color, 4.dp.toPx(), at)
        }
    }
}

/** Upright bars from a low to a high value, such as diastolic to systolic pressure. */
@Composable
fun RangeChart(
    ranges: List<ClosedFloatingPointRange<Float>>,
    ticks: List<Tick>,
    color: Color,
    description: String,
    selected: Int?,
    onSelect: (Int) -> Unit,
) {
    val scale = Scale.from(ranges.minOf { it.start }, ranges.maxOf { it.endInclusive }, 1f)
    Plot(description, onTouch = { onSelect((it * ranges.size).toInt().coerceIn(ranges.indices)) }) { measurer, style ->
        val area = frame(measurer, style, scale) { it.toInt().toString() }
        val slot = area.width / ranges.size
        val width = minOf(14.dp.toPx(), slot * 0.7f)
        ranges.forEachIndexed { i, range ->
            val top = area.y(scale, range.endInclusive)
            drawRoundRect(
                color.copy(alpha = if (selected == null || selected == i) 1f else 0.4f),
                Offset(area.left + slot * (i + 0.5f) - width / 2, top),
                Size(width, area.y(scale, range.start) - top), CornerRadius(width / 2),
            )
        }
        ticks.forEach { xLabel(measurer, style, area, area.left + slot * (it.at + 0.5f), it.label) }
    }
}

/** Progress towards a goal. A full ring means the goal was met. */
@Composable
fun Ring(progress: Float, color: Color, modifier: Modifier = Modifier, width: Dp = 7.dp) {
    Canvas(modifier) {
        val stroke = Stroke(width.toPx(), cap = StrokeCap.Round)
        val inset = width.toPx() / 2
        val box = Size(size.width - inset * 2, size.height - inset * 2)
        drawArc(Palette.raised, 0f, 360f, false, Offset(inset, inset), box, style = stroke)
        if (progress > 0) drawArc(color, -90f, 360f * progress.coerceAtMost(1f), false, Offset(inset, inset), box, style = stroke)
    }
}

/**
 * A bare line for cards, without axes. Breaks where neighbours are more than [maxGap] apart.
 * Covers at least [MIN_RANGE], so small changes do not look dramatic.
 */
@Composable
fun Sparkline(points: List<Offset>, maxGap: Float, color: Color, modifier: Modifier = Modifier) {
    if (points.isEmpty()) return
    Canvas(modifier) {
        val range = points.maxOf { it.y } - points.minOf { it.y }
        val height = range.coerceAtLeast(MIN_RANGE)
        val low = points.minOf { it.y } - (height - range) / 2
        val from = points.first().x
        val span = (points.last().x - from).coerceAtLeast(1f)
        val path = Path()
        points.forEachIndexed { i, p ->
            val x = (p.x - from) / span * size.width
            val y = size.height - (p.y - low) / height * size.height
            if (i > 0 && p.x - points[i - 1].x <= maxGap) path.lineTo(x, y) else path.moveTo(x, y)
        }
        drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

private const val MIN_RANGE = 40f

class Span(val from: Float, val to: Float, val stage: SleepStage)

/** One night, with a lane per stage so that the stage never depends on colour alone. */
@Composable
fun SleepChart(
    spans: List<Span>,
    ticks: List<Tick>,
    description: String,
    selected: Int?,
    onSelect: (Int) -> Unit,
) {
    val start = spans.minOf { it.from }
    val total = (spans.maxOf { it.to } - start).coerceAtLeast(1f)
    Plot(description, onTouch = { at ->
        val x = start + at * total
        spans.indices.minByOrNull { maxOf(spans[it].from - x, x - spans[it].to, 0f) }?.let(onSelect)
    }) { measurer, style ->
        val area = plotArea(measurer, style)
        val lane = area.height / LANES.size
        LANES.forEachIndexed { i, stage ->
            val middle = area.top + lane * (i + 0.5f)
            val text = measurer.measure(stage.label, style)
            drawText(text, topLeft = Offset(0f, middle - text.size.height / 2))
            drawLine(Palette.grid, Offset(area.left, middle), Offset(area.right, middle), 1.dp.toPx())
        }
        spans.forEachIndexed { i, span ->
            val middle = area.top + lane * (LANES.indexOf(span.stage) + 0.5f)
            val left = area.left + (span.from - start) / total * area.width
            val right = area.left + (span.to - start) / total * area.width
            drawRoundRect(
                Palette.stage(span.stage).copy(alpha = if (selected == null || selected == i) 1f else 0.45f),
                Offset(left, middle - 8.dp.toPx()),
                Size((right - left - 1.dp.toPx()).coerceAtLeast(1.dp.toPx()), 16.dp.toPx()),
                CornerRadius(3.dp.toPx()),
            )
        }
        ticks.forEach { xLabel(measurer, style, area, area.left + (it.at - start) / total * area.width, it.label) }
    }
}

private val LANES = listOf(SleepStage.AWAKE, SleepStage.REM, SleepStage.LIGHT, SleepStage.DEEP)

// --- Shared drawing ---------------------------------------------------------------------------

/** Rounded axis limits with a few evenly spaced gridlines. */
internal class Scale(val min: Float, val max: Float, val step: Float) {
    val lines get() = generateSequence(min) { it + step }.takeWhile { it <= max + step / 100 }.toList()

    companion object {
        /** [unit] is what one round number is worth, such as 60 for minutes shown as hours. */
        fun from(low: Float, high: Float, unit: Float): Scale {
            val span = ((high - low) / unit).coerceAtLeast(1f)
            val rough = span / 3
            val power = 10f.pow(floor(log10(rough)))
            val step = (listOf(1f, 2f, 5f, 10f).first { it * power >= rough * 0.999f } * power).coerceAtLeast(1f) * unit
            val min = floor(low / step) * step
            return Scale(min, maxOf(ceil(high / step) * step, min + step), step)
        }
    }
}

@Composable
private fun Plot(
    description: String,
    onTouch: (Float) -> Unit,
    draw: DrawScope.(TextMeasurer, TextStyle) -> Unit,
) {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall.copy(color = Palette.muted)
    val touch by rememberUpdatedState(onTouch)
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(168.dp)
            .semantics { contentDescription = description }
            .pointerInput(Unit) {
                val left = AXIS_WIDTH.toPx()
                fun report(x: Float) = touch(((x - left) / (size.width - left)).coerceIn(0f, 0.9999f))
                detectTapGestures { report(it.x) }
            }
            .pointerInput(Unit) {
                val left = AXIS_WIDTH.toPx()
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    touch(((change.position.x - left) / (size.width - left)).coerceIn(0f, 0.9999f))
                }
            },
    ) { draw(measurer, style) }
}

private val AXIS_WIDTH = 44.dp

private fun DrawScope.plotArea(measurer: TextMeasurer, style: TextStyle): Rect {
    val text = measurer.measure("0", style).size.height
    return Rect(AXIS_WIDTH.toPx(), text / 2f, size.width, size.height - text - 6.dp.toPx())
}

private fun Rect.y(scale: Scale, value: Float) = bottom - (value - scale.min) / (scale.max - scale.min) * height

private fun DrawScope.frame(
    measurer: TextMeasurer, style: TextStyle, scale: Scale, format: (Float) -> String,
): Rect {
    val area = plotArea(measurer, style)
    scale.lines.forEachIndexed { i, value ->
        val y = area.y(scale, value)
        drawLine(if (i == 0) Palette.baseline else Palette.grid, Offset(area.left, y), Offset(area.right, y), 1.dp.toPx())
        val text = measurer.measure(format(value), style)
        drawText(text, topLeft = Offset(area.left - 6.dp.toPx() - text.size.width, y - text.size.height / 2))
    }
    return area
}

private fun DrawScope.xLabel(measurer: TextMeasurer, style: TextStyle, area: Rect, x: Float, label: String) {
    val text = measurer.measure(label, style)
    val left = (x - text.size.width / 2).coerceIn(area.left, maxOf(area.left, size.width - text.size.width))
    drawText(text, topLeft = Offset(left, area.bottom + 6.dp.toPx()))
}

private fun DrawScope.column(rect: Rect, color: Color, rounded: Boolean) {
    val radius = CornerRadius(if (rounded) minOf(4.dp.toPx(), rect.width / 2, rect.height) else 0f)
    drawPath(Path().apply { addRoundRect(RoundRect(rect, topLeft = radius, topRight = radius)) }, color)
}