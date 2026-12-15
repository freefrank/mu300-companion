package dev.mu300.companion

import dev.mu300.companion.widget.WidgetLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetLayoutTest {

    @Test
    fun rowsAlwaysFit() {
        for (fs in listOf(1f, 1.15f, 1.3f)) {
            for (w in 110..420 step 5) {
                for (h in 100..420 step 5) {
                    val l = WidgetLayout.of(w.toFloat(), h.toFloat(), fs)
                    if (l.kind != WidgetLayout.Kind.FULL) continue
                    assertTrue("${w}x$h @$fs: ${l.contentHeight} > ${l.innerHeight}", l.contentHeight <= l.innerHeight)
                    assertTrue("${w}x$h @$fs: rates ${l.rateSp} sp", l.rateSp >= 14f)
                }
            }
        }
    }

    @Test
    fun ratesFitTheirWidth() {
        for (w in 110..420 step 5) {
            val l = WidgetLayout.of(w.toFloat(), 200f)
            val room = if (l.stacked) w - 2 * l.side else (w - 2 * l.side - 12) / 2
            // "12.4 MB/s" with its arrow, at the size chosen
            assertTrue("$w: ${l.rateSp} sp", 3.9f * l.rateSp + 11f <= room + 0.5f || l.rateSp == 12f)
        }
    }

    /** Little height left over at the sizes phones give a 3x2 and a 4x2: the rows fill the widget. */
    @Test
    fun littleEmptySpace() {
        for ((w, h) in listOf(240 to 150, 231 to 207, 180 to 147, 195 to 163, 274 to 225, 175 to 225, 368 to 343)) {
            val l = WidgetLayout.of(w.toFloat(), h.toFloat())
            val left = l.innerHeight - l.contentHeight
            assertTrue("${w}x$h: $left dp left over", left <= 0.12f * h + 4f)
        }
    }

    @Test
    fun aTall3x2GetsBigRates() {
        val l = WidgetLayout.of(240f, 150f)
        assertEquals(WidgetLayout.Kind.FULL, l.kind)
        assertEquals(3, l.stats)
        // and the footer only where it does not shrink them
        assertTrue(WidgetLayout.of(231f, 207f).footer)
        assertTrue("${l.rateSp}", l.rateSp >= 20f)
        // the numbers never as big as the rates
        assertTrue("${l.statSp} vs ${l.rateSp}", l.statSp <= 0.8f * l.rateSp + 0.01f)
    }

    @Test
    fun smallSizes() {
        assertEquals(WidgetLayout.Kind.TINY, WidgetLayout.of(175f, 70f).kind)
        assertEquals(WidgetLayout.Kind.ROW, WidgetLayout.of(370f, 70f).kind)
        // a 4x1 on a Pixel is 103 dp high: one line, not a cramped full layout
        assertEquals(WidgetLayout.Kind.ROW, WidgetLayout.of(370f, 103f).kind)
        val square = WidgetLayout.of(150f, 150f)
        assertTrue(square.stacked)
        assertEquals(2, square.stats)
        assertEquals(4, WidgetLayout.of(274f, 225f).stats)
    }
}
