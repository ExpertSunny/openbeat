package onl.sunny.openbeat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import onl.sunny.openbeat.ble.Link
import onl.sunny.openbeat.ble.WatchState
import onl.sunny.openbeat.stats.DayStats
import onl.sunny.openbeat.stats.Profile
import onl.sunny.openbeat.stats.StatsStore
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

private val LONG_DATE = DateTimeFormatter.ofPattern("EEEE, d MMM")
private val LONG_DATE_YEAR = DateTimeFormatter.ofPattern("EEEE, d MMM yyyy")
private val SHORT_DATE = DateTimeFormatter.ofPattern("d MMM yyyy")
private val WEEKDAY = DateTimeFormatter.ofPattern("EEE")
private val TIME = DateTimeFormatter.ofPattern("HH:mm")

private fun monday(date: LocalDate) = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

class Week(val days: List<DayStats>, val latest: LocalDate?)

/** Null until the first load. Keeps showing the previous data while newer data is read. */
@Composable
fun rememberWeek(store: StatsStore, date: LocalDate): Week? {
    val revision by store.revision.collectAsState()
    val week by produceState<Week?>(null, monday(date), revision) {
        value = Week(store.days(monday(date), monday(date).plusDays(6)), store.latestDay())
    }
    return week
}

@Composable
fun Dashboard(
    state: WatchState,
    scroll: LazyListState,
    week: Week?,
    profile: Profile,
    date: LocalDate,
    onDate: (LocalDate) -> Unit,
    onOpen: (Metric) -> Unit,
    onWatch: () -> Unit,
    onSync: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = scroll,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Header(state, date, onDate, onWatch) }
        item { WeekStrip(date, onDate) }
        item { SyncLine(state, onSync) }

        val day = week?.days?.find { it.date == date } ?: return@LazyColumn
        val latest = week?.latest
        if (day.isEmpty) item { NoData(latest, onDate) }

        item { Heading("Recent Activity") }
        item { StepsCard(day, week.days, profile) { onOpen(Metric.STEPS) } }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val calories = day.calories(profile)
                val goalSteps = profile.stepGoal.toFloat()
                if (profile.isComplete) {
                    // Filled when as much is burnt as reaching the step goal would take.
                    Tile(Metric.CALORIES, calories?.let { "%,d".format(it) }, "kcal", "From steps", (day.steps ?: 0) / goalSteps) {
                        onOpen(Metric.CALORIES)
                    }
                } else {
                    Tile(Metric.CALORIES, "Set up", "", "Add height and weight", null, onWatch)
                }
                Tile(
                    Metric.ACTIVE, day.activeMinutes?.toString(), "min", "Goal ${Profile.ACTIVE_GOAL_MIN} min",
                    (day.activeMinutes ?: 0) / Profile.ACTIVE_GOAL_MIN.toFloat(),
                ) { onOpen(Metric.ACTIVE) }
            }
        }

        item { Heading("Health") }
        item { HeartCard(day) { onOpen(Metric.HEART) } }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val asleep = day.asleepMinutes
                Tile(
                    Metric.SLEEP, asleep?.let { "${it / 60}h ${it % 60}m" }, "", "Goal ${Profile.SLEEP_GOAL_MIN / 60} h",
                    (asleep ?: 0) / Profile.SLEEP_GOAL_MIN.toFloat(),
                ) { onOpen(Metric.SLEEP) }
                val oxygen = day.oxygen.lastOrNull()
                Tile(
                    Metric.OXYGEN, oxygen?.percent?.toString(), "%", oxygen?.let { "At ${it.time.format(TIME)}" } ?: "No reading",
                    (oxygen?.percent ?: 0) / 100f,
                ) { onOpen(Metric.OXYGEN) }
            }
        }
        item { PressureCard(day) { onOpen(Metric.PRESSURE) } }
    }
}

@Composable
private fun Header(state: WatchState, date: LocalDate, onDate: (LocalDate) -> Unit, onWatch: () -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    if (picking) DayPicker(date, onDate) { picking = false }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(
                Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Pick a date") { picking = true }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    date.format(if (date.year == LocalDate.now().year) LONG_DATE else LONG_DATE_YEAR),
                    color = Palette.muted, style = MaterialTheme.typography.bodyMedium,
                )
                Icon(Icons.Down, null, Modifier.size(18.dp), tint = Palette.muted)
            }
            Text("Dashboard", fontSize = 32.sp, fontWeight = FontWeight.SemiBold)
        }
        val info = (state.link as? Link.Connected)?.info
        Box(Modifier.size(50.dp).clip(CircleShape).clickable(onClickLabel = "Watch and profile", onClick = onWatch), Alignment.Center) {
            Ring((info?.batteryPercent ?: 0) / 100f, Palette.lime, Modifier.size(50.dp), 3.dp)
            Icon(Icons.Watch, "Watch and profile", Modifier.size(22.dp), tint = if (info != null) Palette.ink else Palette.muted)
        }
    }
}

/** The picker works in UTC midnights, whatever the time zone of the phone. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DayPicker(date: LocalDate, onDate: (LocalDate) -> Unit, onClose: () -> Unit) {
    val today = LocalDate.now()
    val dayMillis = 86_400_000L
    val picker = rememberDatePickerState(
        initialSelectedDateMillis = date.toEpochDay() * dayMillis,
        yearRange = today.year - 9..today.year,
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis / dayMillis <= today.toEpochDay()
        },
    )
    DatePickerDialog(
        onDismissRequest = onClose,
        confirmButton = {
            TextButton(
                onClick = { picker.selectedDateMillis?.let { onDate(LocalDate.ofEpochDay(it / dayMillis)) }; onClose() },
                enabled = picker.selectedDateMillis != null,
            ) { Text("Show") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    ) { DatePicker(picker) }
}

private const val WEEKS = 520

/** Swipe between weeks, tap a day. Days that have not happened yet cannot be picked. */
@Composable
private fun WeekStrip(date: LocalDate, onDate: (LocalDate) -> Unit) {
    val today = LocalDate.now()
    fun page(day: LocalDate) =
        (WEEKS - 1 - ChronoUnit.WEEKS.between(monday(day), monday(today)).toInt()).coerceIn(0, WEEKS - 1)

    val pager = rememberPagerState(initialPage = page(date)) { WEEKS }
    LaunchedEffect(date) { if (pager.currentPage != page(date)) pager.animateScrollToPage(page(date)) }
    HorizontalPager(pager, Modifier.fillMaxWidth()) { index ->
        val start = monday(today).minusWeeks((WEEKS - 1 - index).toLong())
        Row(Modifier.fillMaxWidth()) {
            (0L..6L).map(start::plusDays).forEach { day ->
                val selected = day == date
                val ink = when {
                    selected -> Palette.background
                    day > today -> Palette.baseline
                    else -> Palette.muted
                }
                Column(
                    Modifier
                        .weight(1f)
                        .padding(horizontal = 2.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (selected) Palette.lime else Palette.background)
                        .clickable(enabled = day <= today) { onDate(day) }
                        .padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(day.format(WEEKDAY), color = ink, fontSize = 12.sp, maxLines = 1)
                    Text("${day.dayOfMonth}", color = ink, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun SyncLine(state: WatchState, onSync: () -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                when {
                    state.syncing -> "Syncing…"
                    state.link is Link.Connected && state.lastSync != null -> "Synced at ${state.lastSync.format(TIME)}"
                    state.link is Link.Connected -> "Connected"
                    state.link is Link.Connecting -> "Connecting to your watch…"
                    else -> "Watch not connected. Showing saved data."
                },
                Modifier.weight(1f), color = Palette.muted, style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = onSync, enabled = state.link is Link.Connected && !state.syncing) { Text("Sync") }
        }
        state.syncError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun NoData(latest: LocalDate?, onDate: (LocalDate) -> Unit) = Panel {
    if (latest == null) {
        Text("Wear the watch and sync to see your stats here.")
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Nothing recorded on this day.", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { onDate(latest) }) { Text("Show ${latest.format(SHORT_DATE)}") }
        }
    }
}

@Composable
private fun StepsCard(day: DayStats, week: List<DayStats>, profile: Profile, onClick: () -> Unit) = Panel(onClick) {
    Title(Metric.STEPS)
    Row(verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Value(day.steps?.let { "%,d".format(it) }, "steps", large = true)
            val km = day.kilometres(profile)
            Text(
                if (day.steps == null) "No steps recorded"
                else if (km != null) "%.2f km  |  %,d kcal".format(km, day.calories(profile))
                else "%d%% of %,d goal".format((day.steps ?: 0) * 100 / profile.stepGoal, profile.stepGoal),
                color = Palette.muted, style = MaterialTheme.typography.bodySmall,
            )
        }
        WeekBars(week, day.date)
    }
}

@Composable
private fun WeekBars(week: List<DayStats>, selected: LocalDate) {
    val most = week.maxOf { it.steps ?: 0 }.coerceAtLeast(1)
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.Bottom) {
        week.forEach { day ->
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val steps = day.steps ?: 0
                Box(
                    Modifier
                        .size(16.dp, if (steps == 0) 3.dp else (56f * steps / most).coerceAtLeast(6f).dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (steps == 0) Palette.raised else Palette.lime),
                )
                Text(
                    day.date.format(WEEKDAY).take(1), fontSize = 11.sp,
                    color = if (day.date == selected) Palette.ink else Palette.muted,
                    fontWeight = if (day.date == selected) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
private fun HeartCard(day: DayStats, onClick: () -> Unit) = Panel(onClick) {
    Title(Metric.HEART)
    Row(verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Value(day.heart.lastOrNull()?.bpm?.toString(), "bpm", large = true)
            Text(
                if (day.heart.isEmpty()) "No readings" else listOfNotNull(
                    day.restingBpm?.let { "Resting $it" }, "${day.heart.minOf { it.bpm }}–${day.heart.maxOf { it.bpm }}",
                ).joinToString("  |  "),
                color = Palette.muted, style = MaterialTheme.typography.bodySmall,
            )
        }
        Sparkline(
            day.heart.map { Offset(it.time.hour * 60f + it.time.minute, it.bpm.toFloat()) }, 20f, Palette.rose,
            Modifier.size(150.dp, 52.dp),
        )
    }
}

@Composable
private fun PressureCard(day: DayStats, onClick: () -> Unit) = Panel(onClick) {
    Title(Metric.PRESSURE)
    val last = day.pressure.lastOrNull()
    Value(last?.let { "${it.systolic}/${it.diastolic}" }, "mmHg", large = true)
    Text(
        last?.let { "At ${it.time.format(TIME)}. Watch estimate, not a medical reading." } ?: "No reading",
        color = Palette.muted, style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun RowScope.Tile(metric: Metric, value: String?, unit: String, note: String, progress: Float?, onClick: () -> Unit) {
    Panel(onClick, Modifier.weight(1f).height(136.dp)) {
        Title(metric)
        Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Value(value, unit)
                Text(note, color = Palette.muted, style = MaterialTheme.typography.bodySmall)
            }
            if (progress != null) Ring(progress, metric.color, Modifier.size(42.dp))
        }
    }
}

// --- Pieces shared with the other screens -----------------------------------------------------

@Composable
fun Heading(text: String) =
    Text(text, Modifier.padding(top = 8.dp), fontSize = 20.sp, fontWeight = FontWeight.SemiBold)

@Composable
fun Panel(onClick: (() -> Unit)? = null, modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Palette.card)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun Title(metric: Metric) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(metric.icon, null, Modifier.size(20.dp), tint = metric.color)
        Spacer(Modifier.width(8.dp))
        Text(metric.title, Modifier.weight(1f), fontWeight = FontWeight.Medium, fontSize = 15.sp, maxLines = 1)
        Icon(Icons.Next, null, Modifier.size(18.dp), tint = Palette.muted)
    }
}

/** Null shows a dash: nothing recorded is not the same as zero. */
@Composable
private fun Value(value: String?, unit: String, large: Boolean = false) {
    Text(
        buildAnnotatedString {
            append(value ?: "–")
            if (value != null && unit.isNotEmpty()) withStyle(SpanStyle(fontSize = if (large) 18.sp else 14.sp)) { append(" $unit") }
        },
        fontSize = if (large) 28.sp else 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
    )
}