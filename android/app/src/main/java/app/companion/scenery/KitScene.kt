package app.companion.scenery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import app.companion.ui.rememberReducedMotion
import app.companion.ui.theme.Tokens

/**
 * This page's distance from the settled pager position, in pages: 0 = on screen, +1 = one page to the right.
 * HomeScreen provides it per page; read it in draw lambdas only (it changes every frame of a swipe).
 */
val LocalPageOffset = staticCompositionLocalOf<() -> Float> { { 0f } }

/** True inside HomeScreen, which draws the shared world once behind the pager. Elsewhere (previews, demos) each scene draws its own. */
val LocalWorldBehind = staticCompositionLocalOf { false }

private val worldComp = Comp(1800, 900, SceneData.world, emptyMap())

/**
 * The shared sky (L0) and far ruins (L1): one panorama behind every page, panned [Kit.WorldPan] frame widths per page.
 * [scroll] = pager position in pages (read in draw only). Static under reduced motion.
 */
@Composable
fun KitWorld(scroll: () -> Float, modifier: Modifier = Modifier) {
    val reduced = rememberReducedMotion()
    SceneView(worldComp, modifier, fx = { l, s ->
        if (!reduced) dx = -scroll().coerceIn(0f, Kit.Pages - 1f) * (Kit.WorldPan[l.name] ?: 0f) * s.frameW
    })
}

/**
 * A page scene from the kit (SceneData.<id>): the page slots (L2, light, L3, L4) drawn with depth parallax while the
 * pager moves (L2 lags, L4 leads, L3 is locked so controls never drift), near leaves sway and the light breathes while
 * [active]. [lightTint] recolours the (white or warm) light layer, e.g. the cover colour. [fx] runs after the kit's
 * effects for extra per-layer touches (add to dx/dy, don't overwrite them). Controls go in [overlay], placed with
 * `Modifier.anchor("focal")` etc. Under reduced motion: no parallax, no idle motion.
 */
@Composable
fun KitScene(comp: Comp, active: Boolean, modifier: Modifier = Modifier, lightTint: Color? = null, lightAlpha: Float = 1f,
             fx: LayerFx.(layer: Layer, s: SceneScope) -> Unit = { _, _ -> }, overlay: @Composable BoxScope.(SceneScope) -> Unit = {}) {
    val t = rememberSceneClock(active)
    val reduced = rememberReducedMotion()
    val offset = LocalPageOffset.current
    val tint = remember(lightTint) { lightTint?.let { ColorFilter.tint(it, BlendMode.Modulate) } }
    Box(modifier.fillMaxSize()) {
    if (!LocalWorldBehind.current) KitWorld({ 0f })
    SceneView(comp, fx = { l, s ->
        if (!reduced) dx = offset() * (Kit.PageLag[l.name] ?: 0f) * s.w
        when (l.name) {
            "L4" -> { // the near leaves breathe outward from the bottom centre
                scale = 1f + .006f * wave(t.value, Tokens.Motion.LoopSway)
                pivot = Offset(s.w / 2, s.h)
            }
            "light" -> { alpha = lightAlpha * (.8f + .2f * wave(t.value, Tokens.Motion.LoopBreathe)); filter = tint }
        }
        fx(l, s)
    }, overlay = overlay)
    }
}
