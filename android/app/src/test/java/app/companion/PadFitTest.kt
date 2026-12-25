package app.companion

import app.companion.ui.fitPads
import org.junit.Assert.*
import org.junit.Test

class PadFitTest {
    @Test fun nineSoundsFillAPhone() {
        val (c, s) = fitPads(9, 328f, 560f, 10f)!!
        assertEquals(3, c); assertEquals(102.67f, s, 0.01f) // 3x3 (102.7) over 2x5 (104): near-tie, fill the width
    }
    @Test fun fewSoundsAreCapped() { assertEquals(168f, fitPads(2, 600f, 900f, 10f)!!.second, 0f) }
    @Test fun tallScreenPicksFewerColumnsForBiggerPads() { assertEquals(2, fitPads(6, 328f, 700f, 10f)!!.first) }
    @Test fun manySoundsScroll() { assertNull(fitPads(60, 328f, 560f, 10f)) }
    @Test fun emptyIsNull() { assertNull(fitPads(0, 328f, 560f, 10f)) }
}
