package app.companion

import app.companion.scenery.Kit
import app.companion.scenery.SceneData
import app.companion.scenery.imagesFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Guards the generated scene-kit data: same layer slots everywhere, every control the pages place has an anchor in frame. */
class SceneDataTest {
    private val pages = listOf("soundboard", "spotify", "clock", "claude", "launcher", "league", "garage")
    private val needs = mapOf(
        SceneData.soundboard to listOf("focal"),
        SceneData.spotify to listOf("focal", "volume"),
        SceneData.clock to listOf("focal"),
        SceneData.claude to listOf("focal"),
        SceneData.launcher to listOf("focal"),
        SceneData.league to listOf("focal"),
        SceneData.garage to listOf("board", "guide", "plate", "check", "monitor", "pair", "forget"),
    )

    @Test fun theSevenPagesAndNoOthers() = assertEquals(pages.toSet(), SceneData.scenes.keys)

    /** The kit's core rule: every page has exactly the page slots, one layer each, in the same order. */
    @Test fun everyPageHasExactlyTheKitSlots() {
        assertEquals(listOf("L2", "light", "L3", "L4"), Kit.PageSlots)
        for ((id, c) in SceneData.scenes) {
            assertEquals("$id layer slots", Kit.PageSlots, c.layers.map { it.name })
            assertEquals("$id: only the light slot is additive", listOf("light"), c.layers.filter { it.additive }.map { it.name })
        }
        assertEquals(Kit.WorldSlots, SceneData.world.map { it.name })
    }

    /** Same rule checked on kit.json, the renderer's output (catches a scene re-rendered with extra or missing slots). */
    @Test fun kitJsonHasTheSameSlotsForEveryPage() {
        val json = File("../../design/scenery/kit-out/kit.json").readText()
        val scenes = json.substringAfter("\"scenes\"")
        for (id in pages) {
            val block = scenes.substringAfter("\"$id\": {").substringBefore("\"anchors\"")
            val slots = Regex("\"(L\\d|light)\": \\{").findAll(block).map { it.groupValues[1] }.toList()
            assertEquals("$id in kit.json", Kit.PageSlots, slots)
        }
    }

    @Test fun controlsHaveAnchorsInsideTheFrame() {
        for ((c, keys) in needs) for (k in keys) {
            val a = c.anchors[k]
            assertTrue("missing $k", a != null)
            a!!
            assertTrue("$k out of frame: ${a.toList()}", a[0] >= 0f && a[1] >= 0f && a[2] <= 1f && a[3] <= 1f && a[0] < a[2] && a[1] < a[3])
        }
    }

    /** Parallax overscan: a layer that shifts by lag x the page width must cover the frame at a full page of offset. */
    @Test fun layersCoverTheFrameAtFullParallax() {
        for ((id, c) in SceneData.scenes) for (l in c.layers.filter { it.name != "light" }) {
            val lag = Kit.PageLag.getValue(l.name)
            assertTrue("$id ${l.name} too narrow for lag $lag: ${l.rect.toList()}", l.rect[2] - l.rect[0] >= 1f + 2 * kotlin.math.abs(lag) - .01f || l.name == "L3")
        }
        for (w in SceneData.world) assertTrue("${w.name} panorama too short", w.rect[2] >= 1f + Kit.WorldPan.getValue(w.name) * (Kit.Pages - 1) - .001f)
    }

    @Test fun gatewaySpriteHasAnOpening() {
        val o = SceneData.gateway.anchors.getValue("opening")
        assertTrue(o[0] > 0f && o[2] < 1f && o[1] > 0f && o[3] < 1f && o[0] < o[2] && o[1] < o[3])
    }

    /** Regression: rotating drew the previous comp's bitmaps against the new comp's layers (IndexOutOfBounds). */
    @Test fun staleLayersAreNeverDrawn() {
        val a = SceneData.soundboard; val b = SceneData.spotify
        assertEquals(null, imagesFor(a, b to List(b.layers.size) { it }))           // decoded for another comp
        assertEquals(null, imagesFor(a, a to List(a.layers.size - 1) { it }))       // wrong count
        assertEquals(null, imagesFor<Int>(a, null))                                      // still decoding
        assertEquals(a.layers.size, imagesFor(a, a to List(a.layers.size) { it })!!.size)
    }
}
