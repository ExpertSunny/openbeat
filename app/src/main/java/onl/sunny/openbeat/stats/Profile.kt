package onl.sunny.openbeat.stats

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import onl.sunny.openbeat.protocol.HourlySteps

/** Stride length as a share of height, and energy per kg and km, as the original app uses them. */
enum class Sex(
    val label: String,
    private val walkStride: Double, private val walkEnergy: Double,
    private val runStride: Double, private val runEnergy: Double,
) {
    FEMALE("Female", 0.4151582, 0.7918928, 0.5047813, 1.23493),
    MALE("Male", 0.410267, 0.5907296, 0.5461055, 0.9288487);

    fun stride(run: Boolean) = if (run) runStride else walkStride
    fun energy(run: Boolean) = if (run) runEnergy else walkEnergy
}

/** What distance and calories are worked out from. Stays on the phone, like everything else. */
data class Profile(
    val heightCm: Int? = null,
    val weightKg: Int? = null,
    val sex: Sex? = null,
    val stepGoal: Int = DEFAULT_STEP_GOAL,
) {
    val isComplete get() = heightCm != null && weightKg != null && sex != null

    fun kilometres(hour: HourlySteps) = kilometres(hour, run = false) + kilometres(hour, run = true)

    fun calories(hour: HourlySteps): Double {
        if (!isComplete) return 0.0
        return listOf(false, true).sumOf { run -> kilometres(hour, run) * weightKg!! * sex!!.energy(run) }
    }

    private fun kilometres(hour: HourlySteps, run: Boolean): Double {
        if (!isComplete) return 0.0
        val steps = if (run) hour.runSteps else (hour.steps - hour.runSteps).coerceAtLeast(0)
        return steps * heightCm!! * sex!!.stride(run) / 100_000
    }

    companion object {
        const val DEFAULT_STEP_GOAL = 8_000
        const val ACTIVE_GOAL_MIN = 30
        const val SLEEP_GOAL_MIN = 8 * 60
    }
}

class ProfileStore(context: Context) {
    private val prefs = context.getSharedPreferences("profile", Context.MODE_PRIVATE)
    private val _profile = MutableStateFlow(
        Profile(
            heightCm = prefs.getInt("height", 0).takeIf { it > 0 },
            weightKg = prefs.getInt("weight", 0).takeIf { it > 0 },
            sex = Sex.entries.find { it.name == prefs.getString("sex", null) },
            stepGoal = prefs.getInt("steps", Profile.DEFAULT_STEP_GOAL),
        ),
    )
    val profile = _profile.asStateFlow()

    fun save(profile: Profile) {
        prefs.edit {
            putInt("height", profile.heightCm ?: 0)
            putInt("weight", profile.weightKg ?: 0)
            putString("sex", profile.sex?.name)
            putInt("steps", profile.stepGoal)
        }
        _profile.value = profile
    }
}