package onl.sunny.openbeat.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import onl.sunny.openbeat.stats.DayStats
import onl.sunny.openbeat.stats.Profile
import kotlin.math.abs

enum class Metric(val title: String, val icon: ImageVector, val color: Color) {
    STEPS("Steps", Icons.Steps, Palette.lime),
    CALORIES("Calories", Icons.Flame, Palette.flame),
    ACTIVE("Active time", Icons.Timer, Palette.indigo),
    HEART("Heart rate", Icons.Heart, Palette.rose),
    SLEEP("Sleep", Icons.Moon, Palette.indigo),
    OXYGEN("Blood oxygen", Icons.Drop, Palette.sky),
    PRESSURE("Blood pressure", Icons.Pulse, Palette.amber);

    /** The one number that stands for a day, used for averages and trends. */
    fun of(day: DayStats, profile: Profile): Int? = when (this) {
        STEPS -> day.steps
        CALORIES -> day.calories(profile)
        ACTIVE -> day.activeMinutes
        HEART -> day.restingBpm
        SLEEP -> day.asleepMinutes
        OXYGEN -> day.oxygenPercent
        PRESSURE -> null // Two numbers, handled separately.
    }

    fun format(value: Int): String = when (this) {
        STEPS -> "%,d steps".format(value)
        CALORIES -> "%,d kcal".format(value)
        ACTIVE, SLEEP -> duration(value)
        HEART -> "$value bpm"
        OXYGEN -> "$value%"
        PRESSURE -> "$value"
    }

    fun compare(value: Int, usual: Int?, name: String): String? = when {
        usual == null -> null
        value == usual -> "Same as your $name"
        else -> "${format(abs(value - usual))} ${if (value > usual) "above" else "below"} your $name"
    }
}

fun duration(minutes: Int) = if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"