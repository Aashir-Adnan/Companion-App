package app.companion

import app.companion.scenery.SceneData
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards the generated scene data: every control the pages place has an anchor, inside the render. */
class SceneDataTest {
    private val needs = mapOf(
        SceneData.club to listOf("pads"),
        SceneData.living to listOf("screen", "volume"),
        SceneData.garage to listOf("guide", "plate", "check", "monitor", "pair", "keep", "forget"),
    )

    @Test fun controlsHaveAnchorsInsideTheFrame() {
        for ((scene, keys) in needs) for (c in listOf(scene.portrait, scene.landscape)) for (k in keys) {
            val a = c.anchors[k]
            assertTrue("missing $k", a != null)
            a!!
            assertTrue("$k out of frame: ${a.toList()}", a[0] >= 0f && a[1] >= 0f && a[2] <= 1f && a[3] <= 1f && a[0] < a[2] && a[1] < a[3])
        }
    }

    @Test fun layersStartWithAnOpaqueBackground() {
        for (scene in needs.keys) for (c in listOf(scene.portrait, scene.landscape)) {
            assertTrue(c.layers.first().name == "bg" && c.layers.first().rect.toList() == listOf(0f, 0f, 1f, 1f))
            assertTrue(c.layers.all { it.rect[0] < it.rect[2] && it.rect[1] < it.rect[3] })
        }
    }
}
