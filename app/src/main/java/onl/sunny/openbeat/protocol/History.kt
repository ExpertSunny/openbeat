package onl.sunny.openbeat.protocol

import java.time.LocalDateTime

/** Steps taken in the hour starting at [hour]. */
data class HourlySteps(
    val hour: LocalDateTime,
    val steps: Int,
    /** The part of [steps] that was running. */
    val runSteps: Int = 0,
    val activeMinutes: Int = 0,
)

data class HeartSample(val time: LocalDateTime, val bpm: Int)

data class OxygenSample(val time: LocalDateTime, val percent: Int)

data class PressureSample(val time: LocalDateTime, val systolic: Int, val diastolic: Int)

/** [code] is the value the watch sends. */
enum class SleepStage(val code: Int, val label: String) {
    DEEP(1, "Deep"), REM(4, "REM"), LIGHT(2, "Light"), AWAKE(3, "Awake");

    companion object {
        fun fromCode(code: Int) = entries.find { it.code == code }
    }
}

data class SleepSegment(val start: LocalDateTime, val end: LocalDateTime, val stage: SleepStage)

/** What the watch has stored. A list is null if that part could not be transferred intact. */
data class WatchHistory(
    val steps: List<HourlySteps>?,
    val heart: List<HeartSample>?,
    val sleep: List<SleepSegment>?,
    val oxygen: List<OxygenSample>? = null,
    val pressure: List<PressureSample>? = null,
) {
    val isComplete get() = listOf(steps, heart, sleep, oxygen, pressure).none { it == null }
}