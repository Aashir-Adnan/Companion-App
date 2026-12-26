package app.companion

import app.companion.scenery.cropAnchor
import app.companion.scenery.visiblePages
import org.junit.Assert.assertEquals
import org.junit.Test

class SceneFitTest {
    private val pads = floatArrayOf(0.1f, 0.7f, 0.9f, 0.9f)

    @Test fun sameAspectIsAPlainScale() {
        val b = cropAnchor(pads, 900f, 1800f, 450f, 900f)
        assertEquals(45f, b.left, 1e-3f); assertEquals(630f, b.top, 1e-3f); assertEquals(405f, b.right, 1e-3f); assertEquals(810f, b.bottom, 1e-3f)
    }

    @Test fun tallerPhoneCropsTheSides() {
        // 1:2.2 phone vs 1:2 render: height fills, width overflows and is centred
        val b = cropAnchor(pads, 900f, 1800f, 400f, 880f)
        val s = 880f / 1800f; val dx = (400f - 900f * s) / 2f
        assertEquals(dx + 90f * s, b.left, 1e-3f); assertEquals(1260f * s, b.top, 1e-3f)
    }

    @Test fun widerPhoneCropsTopAndBottom() {
        val b = cropAnchor(pads, 900f, 1800f, 500f, 900f)
        val s = 500f / 900f; val dy = (900f - 1800f * s) / 2f
        assertEquals(90f * s, b.left, 1e-3f); assertEquals(dy + 1260f * s, b.top, 1e-3f)
    }

    @Test fun onlySettledAndIncomingPagesAnimate() {
        assertEquals(setOf(0), visiblePages(0, 0f, 3))
        assertEquals(setOf(1, 2), visiblePages(1, 0.3f, 3))
        assertEquals(setOf(0, 1), visiblePages(1, -0.3f, 3))
        assertEquals(setOf(2), visiblePages(2, 0.5f, 3))
    }
}
