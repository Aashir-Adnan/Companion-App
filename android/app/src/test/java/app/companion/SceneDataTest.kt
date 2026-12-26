package app.companion

import app.companion.scenery.SceneData
import app.companion.scenery.imagesFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards the generated scene data: every control the pages place has an anchor, inside the render. */
class SceneDataTest {
    private val needs = mapOf(
        SceneData.club to listOf("pads"),
        SceneData.living to listOf("screen", "volume"),
        SceneData.garage to listOf("board", "guide", "plate", "check", "monitor", "pair", "forget"),
    )

    @Test fun controlsHaveAnchorsInsideTheFrame() {
        for ((c, keys) in needs) for (k in keys) {
            val a = c.anchors[k]
            assertTrue("missing $k", a != null)
            a!!
            assertTrue("$k out of frame: ${a.toList()}", a[0] >= 0f && a[1] >= 0f && a[2] <= 1f && a[3] <= 1f && a[0] < a[2] && a[1] < a[3])
        }
    }

    @Test fun layersStartWithAnOpaqueBackground() {
        for (c in needs.keys) {
            assertTrue(c.layers.first().name == "bg" && c.layers.first().rect.toList() == listOf(0f, 0f, 1f, 1f))
            assertTrue(c.layers.all { it.rect[0] < it.rect[2] && it.rect[1] < it.rect[3] })
        }
    }

    /** Regression: rotating drew the previous comp's bitmaps against the new comp's layers (IndexOutOfBounds). */
    @Test fun staleLayersAreNeverDrawn() {
        val a = SceneData.club; val b = SceneData.living
        assertEquals(null, imagesFor(a, b to List(b.layers.size) { it }))           // decoded for another comp
        assertEquals(null, imagesFor(a, a to List(a.layers.size - 1) { it }))       // wrong count
        assertEquals(null, imagesFor<Int>(a, null))                                      // still decoding
        assertEquals(a.layers.size, imagesFor(a, a to List(a.layers.size) { it })!!.size)
    }
}
