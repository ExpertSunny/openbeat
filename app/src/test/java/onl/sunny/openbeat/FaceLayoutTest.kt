package onl.sunny.openbeat

import onl.sunny.openbeat.ui.Block
import onl.sunny.openbeat.ui.ClockPosition
import onl.sunny.openbeat.ui.FaceItem
import onl.sunny.openbeat.ui.FaceLayout
import onl.sunny.openbeat.ui.Spot
import onl.sunny.openbeat.ui.spotsFromText
import onl.sunny.openbeat.ui.spotsToText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class FaceLayoutTest {
    private val layout = FaceLayout(240, 280)
    private val blocks = mapOf(
        FaceItem.WEEKDAY to Block(32, 16), FaceItem.DATE to Block(55, 16), FaceItem.AM_PM to Block(25, 16),
        FaceItem.CLOCK to Block(214, 62), FaceItem.STEPS to Block(74, 16), FaceItem.HEART to Block(52, 16),
        FaceItem.BATTERY to Block(24, 16),
    )

    private fun check(spots: Map<FaceItem, Spot>, blocks: Map<FaceItem, Block> = this.blocks) {
        assertEquals(blocks.keys, spots.keys)
        val boxes = spots.map { (item, s) -> Triple(item, s, blocks.getValue(item)) }
        for ((item, s, b) in boxes) assertTrue("$item at $s", s.x >= 0 && s.y >= 0 && s.x + b.width <= 240 && s.y + b.height <= 280)
        for ((i, s, b) in boxes) for ((j, t, c) in boxes) if (i < j) {
            assertTrue("$i over $j", s.x >= t.x + c.width || t.x >= s.x + b.width || s.y >= t.y + c.height || t.y >= s.y + b.height)
        }
    }

    @Test
    fun usualPlacesFit() = ClockPosition.entries.forEach { check(layout.arrange(blocks, it, emptyMap())) }

    @Test
    fun anItemGoesWhereItIsDraggedWhenThereIsRoom() {
        val spots = layout.arrange(blocks, ClockPosition.MIDDLE, emptyMap())
        assertEquals(Spot(10, 20), layout.drag(FaceItem.BATTERY, Spot(10, 20), blocks, spots))
        // Straightens a nearly centred item, and stops at the edge.
        assertEquals(Spot(108, 20), layout.drag(FaceItem.BATTERY, Spot(111, 20), blocks, spots))
        assertEquals(Spot(216, 264), layout.drag(FaceItem.BATTERY, Spot(500, 500), blocks, spots))
    }

    @Test
    fun anyDraggingKeepsItemsApartAndOnTheScreen() {
        val random = Random(1)
        var spots = layout.arrange(blocks, ClockPosition.MIDDLE, emptyMap())
        repeat(5000) {
            val item = blocks.keys.random(random)
            val spot = layout.drag(item, Spot(random.nextInt(-60, 300), random.nextInt(-60, 340)), blocks, spots)
            assertNotNull(spot)
            spots = spots + (item to spot!!)
            check(spots)
            assertEquals(spots, layout.arrange(blocks, ClockPosition.MIDDLE, spots))
        }
    }

    @Test
    fun placesSurviveChangesToOtherItems() {
        val placed = layout.arrange(blocks, ClockPosition.MIDDLE, emptyMap()) + (FaceItem.BATTERY to Spot(10, 20))
        val without = blocks - FaceItem.HEART
        assertEquals(placed - FaceItem.HEART, layout.arrange(without, ClockPosition.MIDDLE, placed))
        assertEquals(placed, layout.arrange(blocks, ClockPosition.MIDDLE, placed))
        // Taller digits push away what is now in their way.
        val taller = blocks + (FaceItem.CLOCK to Block(220, 90))
        check(layout.arrange(taller, ClockPosition.MIDDLE, placed), taller)
    }

    @Test
    fun terminalLinesStartAtTheSameEdge() {
        val terminal = FaceLayout(240, 280, terminal = true)
        val lines = mapOf(
            FaceItem.PROMPT to Block(198, 22), FaceItem.CLOCK to Block(132, 22), FaceItem.AM_PM to Block(22, 22),
            FaceItem.WEEKDAY to Block(110, 22), FaceItem.DATE to Block(55, 22), FaceItem.BATTERY to Block(209, 22),
            FaceItem.STEPS to Block(132, 22), FaceItem.HEART to Block(110, 22), FaceItem.CURSOR to Block(176, 22),
        )
        for (position in ClockPosition.entries) {
            val spots = terminal.arrange(lines, position, emptyMap())
            check(spots, lines)
            val starts = spots - FaceItem.AM_PM - FaceItem.DATE
            assertEquals(setOf(15), starts.values.map { it.x }.toSet())
            assertEquals(spots.getValue(FaceItem.CLOCK).y, spots.getValue(FaceItem.AM_PM).y)
            val order = listOf(FaceItem.PROMPT, FaceItem.CLOCK, FaceItem.WEEKDAY, FaceItem.BATTERY, FaceItem.STEPS, FaceItem.HEART, FaceItem.CURSOR)
            assertEquals(order, starts.entries.sortedBy { it.value.y }.map { it.key })
        }
        // A line dragged roughly back to the edge lines up with the others again.
        val without = terminal.arrange(lines, ClockPosition.MIDDLE, emptyMap())
        val home = without.getValue(FaceItem.HEART)
        assertEquals(home, terminal.drag(FaceItem.HEART, Spot(home.x + 3, home.y), lines, without))
    }

    @Test
    fun placesCanBeSavedAndReadBack() {
        val spots = layout.arrange(blocks, ClockPosition.TOP, emptyMap())
        assertEquals(spots, spotsFromText(spotsToText(spots)))
        assertEquals(emptyMap<FaceItem, Spot>(), spotsFromText(spotsToText(emptyMap())))
        assertEquals(mapOf(FaceItem.DATE to Spot(3, 4)), spotsFromText("MOON,1,2;DATE,3,4;CLOCK,x,2;STEPS"))
    }

    @Test
    fun findsTheItemUnderAFinger() {
        val spots = mapOf(FaceItem.CLOCK to Spot(10, 100), FaceItem.BATTERY to Spot(10, 20))
        assertEquals(FaceItem.CLOCK, layout.itemAt(50f, 130f, blocks, spots))
        assertEquals(FaceItem.BATTERY, layout.itemAt(40f, 42f, blocks, spots))
        assertNull(layout.itemAt(120f, 60f, blocks, spots))
    }
}