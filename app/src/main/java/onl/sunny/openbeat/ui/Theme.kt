package onl.sunny.openbeat.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import onl.sunny.openbeat.protocol.SleepStage

/** One dark look for the whole app: charcoal cards on near-black, with lime as the accent. */
object Palette {
    val background = Color(0xFF0E0D11)
    val card = Color(0xFF1C1B1F)
    val raised = Color(0xFF2A292F)
    val ink = Color(0xFFF5F5F7)
    val muted = Color(0xFF9C9BA3)
    val grid = Color(0xFF2E2D33)
    val baseline = Color(0xFF47464D)

    val lime = Color(0xFFD8FF00)
    val flame = Color(0xFFFF4A2E)
    val indigo = Color(0xFF8F8DFB)
    val rose = Color(0xFFFF5C7F)
    val sky = Color(0xFF3FB6F2)
    val amber = Color(0xFFF2A93B)

    // Checked against [card] for contrast and colour blindness, in the order they are stacked.
    fun stage(stage: SleepStage) = when (stage) {
        SleepStage.DEEP -> Color(0xFF338CED)
        SleepStage.REM -> Color(0xFFE76624)
        SleepStage.LIGHT -> Color(0xFF00A888)
        SleepStage.AWAKE -> Color(0xFFD28E05)
    }
}

@Composable
fun OpenBeatTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Palette.lime, onPrimary = Palette.background,
        secondaryContainer = Palette.lime, onSecondaryContainer = Palette.background,
        background = Palette.background, onBackground = Palette.ink,
        surface = Palette.background, onSurface = Palette.ink, onSurfaceVariant = Palette.muted,
        surfaceContainerHighest = Palette.card, surfaceContainerHigh = Palette.card,
        outline = Palette.baseline, outlineVariant = Palette.grid,
        error = Color(0xFFFF8A75),
    ),
    shapes = Shapes(small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(22.dp), large = RoundedCornerShape(26.dp)),
    content = content,
)

object Icons {
    /** Also drawn onto watch faces. */
    internal const val STEPS_PATH =
        "M7 3c2 0 3 2 3 4.5S9.2 12 8.6 13H5.2C4.6 12 4 10 4 7.5S5 3 7 3z M5.3 14.5h3.2c.2 2-.3 3.5-1.6 3.5s-1.8-1.5-1.6-3.5z " +
            "M17 6c2 0 3 2 3 4.5S19.4 15 18.8 16h-3.4C14.8 15 14 13 14 10.5S15 6 17 6z M15.5 17.5h3.2c.2 2-.3 3.5-1.6 3.5s-1.8-1.5-1.6-3.5z"
    internal const val HEART_PATH =
        "M12 21.35l-1.45-1.32C5.4 15.36 2 12.28 2 8.5 2 5.42 4.42 3 7.5 3c1.74 0 3.41.81 4.5 2.09C13.09 3.81 14.76 3 16.5 3 19.58 3 22 5.42 22 8.5" +
            "c0 3.78-3.4 6.86-8.55 11.54L12 21.35z"

    val Steps = icon(STEPS_PATH)
    val Flame = icon(
        "M13.5.67s.74 2.65.74 4.8c0 2.06-1.35 3.73-3.41 3.73-2.07 0-3.63-1.67-3.63-3.73l.03-.36C5.21 7.51 4 10.62 4 14c0 4.42 3.58 8 8 8s8-3.58 8-8" +
            "C20 8.61 17.41 3.8 13.5.67zM11.71 19c-1.78 0-3.22-1.4-3.22-3.14 0-1.62 1.05-2.76 2.81-3.12 1.77-.36 3.6-1.21 4.62-2.58" +
            ".39 1.29.59 2.65.59 4.04 0 2.65-2.15 4.8-4.8 4.8z",
    )
    val Timer = icon(
        "M15 1H9v2h6V1zm-4 13h2V8h-2v6zm8.03-6.61l1.42-1.42c-.43-.51-.9-.99-1.41-1.41l-1.42 1.42C16.07 4.74 14.12 4 12 4c-4.97 0-9 4.03-9 9" +
            "s4.02 9 9 9 9-4.03 9-9c0-2.12-.74-4.07-1.97-5.61zM12 20c-3.87 0-7-3.13-7-7s3.13-7 7-7 7 3.13 7 7-3.13 7-7 7z",
    )
    val Heart = icon(HEART_PATH)
    val Moon = icon(
        "M12 3c-4.97 0-9 4.03-9 9s4.03 9 9 9 9-4.03 9-9c0-.46-.04-.92-.1-1.36-.98 1.37-2.58 2.26-4.4 2.26-2.98 0-5.4-2.42-5.4-5.4" +
            " 0-1.81.89-3.42 2.26-4.4-.44-.06-.9-.1-1.36-.1z",
    )
    val Drop = icon("M12 2c-5.33 4.55-8 8.48-8 11.8 0 4.98 3.8 8.2 8 8.2s8-3.22 8-8.2c0-3.32-2.67-7.25-8-11.8z")
    val Pulse = icon("M3.5 18.49l6-6.01 4 4L22 6.92l-1.41-1.41-7.09 7.97-4-4L2 16.99z")
    val Watch = icon(
        "M20 12c0-2.54-1.19-4.81-3.04-6.27L16 0H8l-.95 5.73C5.19 7.19 4 9.45 4 12s1.19 4.81 3.05 6.27L8 24h8l.96-5.73C18.81 16.81 20 14.54 20 12z" +
            "M6 12c0-3.31 2.69-6 6-6s6 2.69 6 6-2.69 6-6 6-6-2.69-6-6z",
    )
    val Home = icon("M10 20v-6h4v6h5v-8h3L12 3 2 12h3v8z")
    val Faces = icon(
        "M12 3c-4.97 0-9 4.03-9 9s4.03 9 9 9c.83 0 1.5-.67 1.5-1.5 0-.39-.15-.74-.39-1.01-.23-.26-.38-.61-.38-.99 0-.83.67-1.5 1.5-1.5H16" +
            "c2.76 0 5-2.24 5-5 0-4.42-4.03-8-9-8zm-5.5 9c-.83 0-1.5-.67-1.5-1.5S5.67 9 6.5 9 8 9.67 8 10.5 7.33 12 6.5 12z" +
            "m3-4C8.67 8 8 7.33 8 6.5S8.67 5 9.5 5s1.5.67 1.5 1.5S10.33 8 9.5 8zm5 0c-.83 0-1.5-.67-1.5-1.5S13.67 5 14.5 5s1.5.67 1.5 1.5S15.33 8 14.5 8z" +
            "m3 4c-.83 0-1.5-.67-1.5-1.5S16.67 9 17.5 9s1.5.67 1.5 1.5-.67 1.5-1.5 1.5z",
    )
    val Next = icon("M10 6L8.59 7.41 13.17 12l-4.58 4.59L10 18l6-6z")
    val Previous = icon("M15.41 7.41L14 6l-6 6 6 6 1.41-1.41L10.83 12z")
    val Down = icon("M7 10l5 5 5-5z")
    val Back = icon("M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20v-2z")

    private fun icon(path: String): ImageVector = ImageVector.Builder(
        defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f,
    ).addPath(addPathNodes(path), fill = SolidColor(Color.White)).build()
}