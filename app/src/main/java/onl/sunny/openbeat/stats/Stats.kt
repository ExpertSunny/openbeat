package onl.sunny.openbeat.stats

import onl.sunny.openbeat.protocol.HeartSample
import onl.sunny.openbeat.protocol.HourlySteps
import onl.sunny.openbeat.protocol.OxygenSample
import onl.sunny.openbeat.protocol.PressureSample
import onl.sunny.openbeat.protocol.SleepSegment
import onl.sunny.openbeat.protocol.SleepStage
import java.time.Duration
import java.time.LocalDate
import kotlin.math.roundToInt

data class DayStats(
    val date: LocalDate,
    val hourlySteps: List<HourlySteps>,
    val heart: List<HeartSample>,
    val sleep: List<SleepSegment>,
    val oxygen: List<OxygenSample> = emptyList(),
    val pressure: List<PressureSample> = emptyList(),
) {
    /** Null rather than zero when the watch recorded nothing, so averages are not dragged down. */
    val steps: Int? = hourlySteps.takeIf { it.isNotEmpty() }?.sumOf { it.steps }
    val activeMinutes: Int? = hourlySteps.takeIf { it.isNotEmpty() }?.sumOf { it.activeMinutes }
    val restingBpm: Int? = restingBpm(heart)
    val oxygenPercent: Int? = oxygen.takeIf { it.isNotEmpty() }?.map { it.percent }?.average()?.roundToInt()

    fun calories(profile: Profile): Int? =
        hourlySteps.takeIf { it.isNotEmpty() && profile.isComplete }?.sumOf { profile.calories(it) }?.roundToInt()

    fun kilometres(profile: Profile): Double? =
        hourlySteps.takeIf { it.isNotEmpty() && profile.isComplete }?.sumOf { profile.kilometres(it) }

    /** Minutes per stage. */
    val sleepMinutes: Map<SleepStage, Int> =
        sleep.groupBy { it.stage }.mapValues { (_, s) -> s.sumOf { Duration.between(it.start, it.end).toMinutes().toInt() } }

    /** Time asleep, leaving out time awake in bed. */
    val asleepMinutes: Int? =
        sleepMinutes.filterKeys { it != SleepStage.AWAKE }.values.sum().takeIf { it > 0 }

    val isEmpty get() = hourlySteps.isEmpty() && heart.isEmpty() && sleep.isEmpty() && oxygen.isEmpty() && pressure.isEmpty()
}

/** Sleep from 18:00 onwards counts towards the next day, the one you wake up on. */
fun nightOf(segment: SleepSegment): LocalDate = segment.start.plusHours(6).toLocalDate()

/** One entry per day from [from] to [to], both included. */
fun daily(
    from: LocalDate,
    to: LocalDate,
    steps: List<HourlySteps>,
    heart: List<HeartSample>,
    sleep: List<SleepSegment>,
    oxygen: List<OxygenSample> = emptyList(),
    pressure: List<PressureSample> = emptyList(),
): List<DayStats> {
    val stepsByDay = steps.groupBy { it.hour.toLocalDate() }
    val heartByDay = heart.groupBy { it.time.toLocalDate() }
    val sleepByDay = sleep.groupBy(::nightOf)
    val oxygenByDay = oxygen.groupBy { it.time.toLocalDate() }
    val pressureByDay = pressure.groupBy { it.time.toLocalDate() }
    return generateSequence(from) { it.plusDays(1) }.takeWhile { it <= to }.map { day ->
        DayStats(
            day,
            stepsByDay[day].orEmpty().sortedBy { it.hour },
            heartByDay[day].orEmpty().sortedBy { it.time },
            sleepByDay[day].orEmpty().sortedBy { it.start },
            oxygenByDay[day].orEmpty().sortedBy { it.time },
            pressureByDay[day].orEmpty().sortedBy { it.time },
        )
    }.toList()
}

/**
 * Estimated resting heart rate: the lowest average over three back-to-back readings (about
 * half an hour). Averaging keeps one bad reading from setting the result.
 */
fun restingBpm(samples: List<HeartSample>): Int? = samples.sortedBy { it.time }
    .windowed(3)
    .filter { Duration.between(it.first().time, it.last().time).toMinutes() <= 20 }
    .minOfOrNull { window -> window.sumOf { it.bpm } / 3.0 }
    ?.let { it.roundToInt() }

/** Average over the days that have a value. */
fun List<DayStats>.averageOf(value: (DayStats) -> Int?): Int? =
    mapNotNull(value).takeIf { it.isNotEmpty() }?.average()?.let { it.roundToInt() }