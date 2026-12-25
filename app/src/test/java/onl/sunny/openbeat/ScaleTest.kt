package onl.sunny.openbeat

import onl.sunny.openbeat.ui.OXYGEN_RANGE
import onl.sunny.openbeat.ui.Scale
import org.junit.Assert.assertEquals
import org.junit.Test

class ScaleTest {
    @Test
    fun `oxygen axis runs from 90 to 100 and only stretches down`() {
        assertEquals(listOf(90f, 95f, 100f), Scale.from(OXYGEN_RANGE.start, OXYGEN_RANGE.endInclusive, 1f).lines)
        for (low in 70..89) {
            val scale = Scale.from(low.toFloat(), OXYGEN_RANGE.endInclusive, 1f)
            assertEquals("top for $low", 100f, scale.max)
            assertEquals("covers $low", true, scale.min <= low)
        }
    }
}