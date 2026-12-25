package onl.sunny.openbeat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import onl.sunny.openbeat.protocol.PressureSample
import onl.sunny.openbeat.protocol.SleepStage
import onl.sunny.openbeat.stats.DayStats
import onl.sunny.openbeat.stats.Profile
import onl.sunny.openbeat.stats.StatsStore
import onl.sunny.openbeat.stats.averageOf
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private enum class Period(val label: String, val days: Long) { DAY("Day", 1), WEEK("Week", 7), MONTH("30 days", 30) }

/** [days] is the chosen period and [before] the days leading up to it, for comparison. */
private class Loaded(val days: List<DayStats>, val before: List<DayStats>)

private val DAY_NAME = DateTimeFormatter.ofPattern("EEE d MMM")
private val DAY_SHORT = DateTimeFormatter.ofPattern("d MMM")
private val WEEKDAY = DateTimeFormatter.ofPattern("EEE")
private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")

/** What a chart shows for one metric and period. */
private class Report(
    val headline: String?,
    val note: String? = null,
    /** Label and value pairs, two to a row. */
    val facts: List<Pair<String, String>> = emptyList(),
    /** Every value in the chart, for reading without it. */
    val rows: List<Pair<String, String>> = emptyList(),
    /** Text for the point under the finger. */
    val readout: (Int) -> String? = { null },
    val chart: @Composable (selected: Int?, onSelect: (Int) -> Unit) -> Unit = { _, _ -> },
)

@Composable
fun DetailScreen(
    metric: Metric,
    store: StatsStore,
    profile: Profile,
    date: LocalDate,
    onDate: (LocalDate) -> Unit,
    onBack: () -> Unit,
) {
    var period by rememberSaveable { mutableStateOf(Period.DAY) }
    val revision by store.revision.collectAsState()
    val loaded by produceState<Loaded?>(null, period, date, revision) {
        val from = date.minusDays(period.days - 1)
        val compare = maxOf(period.days, 7)
        val all = store.days(from.minusDays(compare), date)
        value = Loaded(all.drop(compare.toInt()), all.take(compare.toInt()))
    }
    val today = LocalDate.now()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { ScreenTitle(metric.title, onBack) }
        item { PeriodPicker(period) { period = it } }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { onDate(date.minusDays(period.days)) }) { Icon(Icons.Previous, "Earlier") }
                Text(
                    when {
                        period != Period.DAY -> "${date.minusDays(period.days - 1).format(DAY_SHORT)} – ${date.format(DAY_SHORT)}"
                        date == today -> "Today"
                        else -> date.format(DAY_NAME)
                    },
                    Modifier.weight(1f), textAlign = TextAlign.Center, fontWeight = FontWeight.Medium,
                )
                IconButton(onClick = { onDate(minOf(date.plusDays(period.days), today)) }, enabled = date < today) {
                    Icon(Icons.Next, "Later")
                }
            }
        }
        // The first frame after switching still holds the old period.
        val data = loaded?.takeIf { it.days.size == period.days.toInt() && it.days.last().date == date } ?: return@LazyColumn
        val report = if (period == Period.DAY) dayReport(metric, data, profile) else trendReport(metric, data, profile)
        item { ReportPanel(metric, report, key = data) }
        items(report.facts.chunked(2).size) { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                report.facts.chunked(2)[row].forEach { (label, value) ->
                    Panel(modifier = Modifier.weight(1f)) {
                        Text(label, color = Palette.muted, style = MaterialTheme.typography.bodySmall)
                        Text(value, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        if (report.rows.isNotEmpty()) item { Numbers(report.rows) }
    }
}

@Composable
fun ScreenTitle(title: String, onBack: (() -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onClick = onBack, Modifier.padding(end = 4.dp)) { Icon(Icons.Back, "Back") }
        Text(title, fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun PeriodPicker(period: Period, onPick: (Period) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(CircleShape).background(Palette.card).padding(4.dp)) {
        Period.entries.forEach {
            val chosen = it == period
            Text(
                it.label,
                Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(if (chosen) Palette.lime else Palette.card)
                    .clickable { onPick(it) }
                    .padding(vertical = 10.dp),
                color = if (chosen) Palette.background else Palette.muted,
                fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun ReportPanel(metric: Metric, report: Report, key: Any) = Panel {
    var selected by remember(key) { mutableStateOf<Int?>(null) }
    if (report.headline == null) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(metric.icon, null, Modifier.size(20.dp), tint = Palette.muted)
            Text(report.note ?: "Nothing recorded.", color = Palette.muted)
        }
        return@Panel
    }
    Text(report.headline, fontSize = 34.sp, fontWeight = FontWeight.SemiBold)
    report.note?.takeIf { it.isNotBlank() }?.let { Text(it, color = Palette.muted, style = MaterialTheme.typography.bodySmall) }
    // Keeps its line when nothing is selected, so the chart does not jump.
    val readout = selected?.let(report.readout)
    Text(
        readout ?: "Tap or drag on the chart for details",
        color = if (readout == null) Palette.muted else Palette.ink, style = MaterialTheme.typography.labelLarge,
    )
    report.chart(selected) { selected = it }
    if (metric == Metric.SLEEP) StageLegend()
}

@Composable
private fun StageLegend() = Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
    SleepStage.entries.forEach {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.size(9.dp).background(Palette.stage(it), CircleShape))
            Text(it.label, style = MaterialTheme.typography.labelMedium, color = Palette.muted)
        }
    }
}

@Composable
private fun Numbers(rows: List<Pair<String, String>>) {
    var open by rememberSaveable { mutableStateOf(false) }
    Panel(onClick = { open = !open }) {
        Text(if (open) "Hide all values" else "Show all values", color = Palette.lime, fontWeight = FontWeight.Medium)
        if (open) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            rows.forEach { (label, value) ->
                Row(Modifier.fillMaxWidth()) {
                    Text(label, Modifier.weight(1f), color = Palette.muted, style = MaterialTheme.typography.bodyMedium)
                    Text(value, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

// --- One day ----------------------------------------------------------------------------------

private const val SETUP_NOTE = "Add your height, weight and sex on the watch page to see this."
private val HOURS = listOf(0, 6, 12, 18, 23).map { Tick(it.toFloat(), "%02d".format(it)) }
private val CLOCK_TICKS = (0..24 step 6).map { Tick(it * 60f, "%02d".format(it)) }
private fun LocalDateTime.minuteOfDay() = hour * 60f + minute

private fun dayReport(metric: Metric, data: Loaded, profile: Profile): Report {
    val day = data.days.single()
    val value = metric.of(day, profile)
    val comparison = value?.let { metric.compare(it, data.before.averageOf { d -> metric.of(d, profile) }, "previous 7-day average") }
    return when (metric) {
        Metric.STEPS -> hourly(
            metric, day, comparison, facts = listOfNotNull(
                "Goal" to "${(day.steps ?: 0) * 100 / profile.stepGoal}%",
                day.kilometres(profile)?.let { "Distance" to "%.2f km".format(it) },
                day.calories(profile)?.let { "Calories" to "%,d kcal".format(it) },
                "Running" to "%,d steps".format(day.hourlySteps.sumOf { it.runSteps }),
            ), headline = value,
        ) { it.steps }
        Metric.CALORIES ->
            if (!profile.isComplete) Report(null, SETUP_NOTE)
            else hourly(metric, day, listOfNotNull("Burnt by walking and running", comparison).joinToString("\n"), emptyList(), value) {
                profile.calories(it).roundToInt()
            }
        Metric.ACTIVE -> hourly(
            metric, day, comparison,
            listOf("Goal" to "${(value ?: 0) * 100 / Profile.ACTIVE_GOAL_MIN}%", "Active hours" to "${day.hourlySteps.count { it.activeMinutes > 0 }}"),
            value,
        ) { it.activeMinutes }
        Metric.HEART -> heartDay(day, comparison)
        Metric.SLEEP -> sleepDay(day, comparison)
        Metric.OXYGEN -> oxygenDay(day, comparison)
        Metric.PRESSURE -> pressureReport(day.pressure, CLOCK)
    }
}

private fun hourly(
    metric: Metric, day: DayStats, note: String?, facts: List<Pair<String, String>>, headline: Int?,
    value: (onl.sunny.openbeat.protocol.HourlySteps) -> Int,
): Report {
    if (headline == null) return Report(null)
    val byHour = day.hourlySteps.associate { it.hour.hour to value(it) }
    return Report(
        headline = metric.format(headline), note = note, facts = facts,
        rows = byHour.toSortedMap().map { (h, v) -> "%02d:00".format(h) to metric.format(v) },
        readout = { "%02d:00–%02d:00   %s".format(it, it + 1, metric.format(byHour[it] ?: 0)) },
    ) { selected, onSelect ->
        ColumnChart(
            (0..23).map { listOf(Part((byHour[it] ?: 0).toFloat(), metric.color)) }, HOURS,
            "${metric.title} per hour, ${metric.format(headline)} in total", selected, onSelect, { "%,d".format(it.toInt()) },
        )
    }
}

private fun heartDay(day: DayStats, comparison: String?): Report {
    if (day.heart.isEmpty()) return Report(null)
    val low = day.heart.minOf { it.bpm }
    val high = day.heart.maxOf { it.bpm }
    return Report(
        headline = day.restingBpm?.let { "$it bpm" } ?: "$low–$high bpm",
        note = day.restingBpm?.let { listOfNotNull("Resting, estimated from your calmest half hour", comparison).joinToString("\n") },
        facts = listOf(
            "Lowest" to "$low bpm", "Highest" to "$high bpm",
            "Average" to "${day.heart.map { it.bpm }.average().roundToInt()} bpm", "Readings" to "${day.heart.size}",
        ),
        rows = day.heart.groupBy { it.time.hour }.toSortedMap().map { (h, s) ->
            "%02d:00".format(h) to "${s.minOf { it.bpm }}–${s.maxOf { it.bpm }} bpm"
        },
        readout = { i -> day.heart.getOrNull(i)?.let { "${it.time.format(CLOCK)}   ${it.bpm} bpm" } },
    ) { selected, onSelect ->
        LineChart(
            day.heart.map { Offset(it.time.minuteOfDay(), it.bpm.toFloat()) }, 0f..1440f, 20f, CLOCK_TICKS, Metric.HEART.color,
            "Heart rate through the day, from $low to $high beats per minute", selected, onSelect,
        )
    }
}

private fun sleepDay(day: DayStats, comparison: String?): Report {
    val asleep = day.asleepMinutes ?: return Report(null)
    val from = day.sleep.first().start
    val to = day.sleep.maxOf { it.end }
    fun minutes(t: LocalDateTime) = Duration.between(from, t).toMinutes().toFloat()
    val step = (Duration.between(from, to).toHours() / 4).coerceAtLeast(1)
    return Report(
        headline = duration(asleep),
        note = listOfNotNull("${from.format(CLOCK)}–${to.format(CLOCK)}", comparison).joinToString("\n"),
        facts = SleepStage.entries.map { it.label to duration(day.sleepMinutes[it] ?: 0) },
        rows = day.sleep.map { "${it.start.format(CLOCK)}–${it.end.format(CLOCK)}" to it.stage.label },
        readout = { i -> day.sleep.getOrNull(i)?.let { "${it.start.format(CLOCK)}–${it.end.format(CLOCK)}   ${it.stage.label}" } },
    ) { selected, onSelect ->
        SleepChart(
            day.sleep.map { Span(minutes(it.start), minutes(it.end), it.stage) },
            generateSequence(from.withMinute(0).plusHours(1)) { it.plusHours(step) }.takeWhile { it < to }
                .map { Tick(minutes(it), it.format(CLOCK)) }.toList(),
            "Sleep stages, ${duration(asleep)} asleep", selected, onSelect,
        )
    }
}

/** Without this, a lone 99% would sit at the bottom of the chart and look low. */
internal val OXYGEN_RANGE = 90f..100f

private fun oxygenDay(day: DayStats, comparison: String?): Report {
    val average = day.oxygenPercent ?: return Report(null)
    return Report(
        headline = "$average%",
        note = listOfNotNull(if (day.oxygen.size == 1) "One reading" else "Average of ${day.oxygen.size} readings", comparison).joinToString("\n"),
        facts = listOf("Lowest" to "${day.oxygen.minOf { it.percent }}%", "Highest" to "${day.oxygen.maxOf { it.percent }}%"),
        rows = day.oxygen.map { it.time.format(CLOCK) to "${it.percent}%" },
        readout = { i -> day.oxygen.getOrNull(i)?.let { "${it.time.format(CLOCK)}   ${it.percent}%" } },
    ) { selected, onSelect ->
        LineChart(
            day.oxygen.map { Offset(it.time.minuteOfDay(), it.percent.toFloat()) }, 0f..1440f, 20f, CLOCK_TICKS, Metric.OXYGEN.color,
            "Blood oxygen readings, $average percent on average", selected, onSelect, markers = true, yAtLeast = OXYGEN_RANGE,
        )
    }
}

private fun pressureReport(readings: List<PressureSample>, time: DateTimeFormatter): Report {
    if (readings.isEmpty()) return Report(null)
    fun text(p: PressureSample) = "${p.systolic}/${p.diastolic}"
    val average = "${readings.map { it.systolic }.average().roundToInt()}/${readings.map { it.diastolic }.average().roundToInt()}"
    val step = (readings.size + 3) / 4 // At most four labels, so dates do not run together.
    return Report(
        headline = "$average mmHg",
        note = (if (readings.size == 1) "One reading" else "Average of ${readings.size} readings") +
            "\nEstimated by the watch without a cuff. Do not use it for medical decisions.",
        facts = listOf("Highest" to text(readings.maxBy { it.systolic }), "Lowest" to text(readings.minBy { it.systolic })),
        rows = readings.map { it.time.format(DateTimeFormatter.ofPattern("d MMM HH:mm")) to text(it) },
        readout = { i -> readings.getOrNull(i)?.let { "${it.time.format(DateTimeFormatter.ofPattern("d MMM HH:mm"))}   ${text(it)} mmHg" } },
    ) { selected, onSelect ->
        RangeChart(
            readings.map { it.diastolic.toFloat()..it.systolic.toFloat() },
            readings.indices.step(step).map { Tick(it.toFloat(), readings[it].time.format(time)) },
            Metric.PRESSURE.color, "Blood pressure readings, $average on average", selected, onSelect,
        )
    }
}

// --- Several days -----------------------------------------------------------------------------

private fun trendReport(metric: Metric, data: Loaded, profile: Profile): Report {
    if (metric == Metric.PRESSURE) return pressureReport(data.days.flatMap { it.pressure }, DAY_SHORT)
    if (metric == Metric.CALORIES && !profile.isComplete) return Report(null, SETUP_NOTE)

    val value = { day: DayStats -> metric.of(day, profile) }
    val average = data.days.averageOf(value) ?: return Report(null)
    val measured = data.days.withIndex().filter { value(it.value) != null }
    val best = measured.maxBy { value(it.value)!! }.value
    val least = measured.minBy { value(it.value)!! }.value
    // A line only has points for days with data, columns have a slot for every day.
    val isLine = metric == Metric.HEART || metric == Metric.OXYGEN
    fun day(i: Int) = if (isLine) measured.getOrNull(i)?.value else data.days.getOrNull(i)
    return Report(
        headline = metric.format(average),
        note = listOfNotNull(
            (if (metric == Metric.HEART) "Resting rate, average of " else "Daily average over ") +
                "${measured.size} ${if (measured.size == 1) "day" else "days"} with data",
            metric.compare(average, data.before.averageOf(value), "previous ${data.days.size} days"),
        ).joinToString("\n"),
        facts = listOf(
            "Highest, ${best.date.format(DAY_SHORT)}" to metric.format(value(best)!!),
            "Lowest, ${least.date.format(DAY_SHORT)}" to metric.format(value(least)!!),
        ) + if (metric == Metric.STEPS) listOf(
            "Total" to "%,d".format(measured.sumOf { it.value.steps ?: 0 }),
            "Goal reached" to measured.count { (it.value.steps ?: 0) >= profile.stepGoal }.let { "$it ${if (it == 1) "day" else "days"}" },
        ) else emptyList(),
        rows = measured.map { (_, d) -> d.date.format(DAY_NAME) to metric.format(value(d)!!) },
        readout = { i -> day(i)?.let { "${it.date.format(DAY_NAME)}   ${value(it)?.let(metric::format) ?: "No data"}" } },
    ) { selected, onSelect ->
        val description = "${metric.title} per day, ${metric.format(average)} on average"
        if (isLine) {
            LineChart(
                measured.map { Offset(it.index.toFloat(), value(it.value)!!.toFloat()) },
                -0.5f..data.days.size - 0.5f, 1f, dayTicks(data.days), metric.color, description, selected, onSelect, markers = true,
                yAtLeast = OXYGEN_RANGE.takeIf { metric == Metric.OXYGEN },
            )
        } else {
            val inHours = metric == Metric.SLEEP
            ColumnChart(
                data.days.map { d ->
                    if (metric == Metric.SLEEP) SleepStage.entries.map { Part((d.sleepMinutes[it] ?: 0).toFloat(), Palette.stage(it)) }
                    else listOf(Part((value(d) ?: 0).toFloat(), metric.color))
                },
                dayTicks(data.days), description, selected, onSelect,
                formatY = { if (inHours) "${(it / 60).toInt()} h" else "%,d".format(it.toInt()) },
                yUnit = if (inHours) 60f else 1f,
            )
        }
    }
}

private fun dayTicks(days: List<DayStats>): List<Tick> {
    val step = if (days.size <= 7) 1 else 7
    return days.indices.step(step).map { Tick(it.toFloat(), days[it].date.format(if (step == 1) WEEKDAY else DAY_SHORT)) }
}