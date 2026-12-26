package app.companion.scenery

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.companion.ui.rememberReducedMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Ambient scene clock in ms. Ticks only while [running] (page on screen) and never under reduced
 * motion, so the scenery freezes. Read it inside draw lambdas only: then a tick redraws, it never recomposes.
 */
@Composable
fun rememberSceneClock(running: Boolean): State<Long> {
    val t = remember { mutableLongStateOf(0L) }
    val reduced = rememberReducedMotion()
    LaunchedEffect(running && !reduced) {
        if (!running || reduced) return@LaunchedEffect
        val base = withFrameMillis { it } - t.longValue // resume where it paused, no jump
        while (true) withFrameMillis { t.longValue = it - base }
    }
    return t
}

/** Per-layer draw-phase effects (transform, opacity, colour filter), reset before each layer. */
class LayerFx {
    var dx = 0f; var dy = 0f; var rot = 0f; var scale = 1f; var pivot = Offset.Unspecified
    var alpha = 1f; var filter: ColorFilter? = null
    internal fun reset() { dx = 0f; dy = 0f; rot = 0f; scale = 1f; pivot = Offset.Unspecified; alpha = 1f; filter = null }
}

/** Where the scene's image sits in the container (ContentScale.Crop) and how to map anchors into it. */
class SceneScope(val comp: Comp, val w: Float, val h: Float, private val density: Float) {
    private val k = maxOf(w / comp.w, h / comp.h)
    /** Width of the base frame in container px (>= w: the crop only ever cuts the sides or the top and bottom). */
    val frameW get() = comp.w * k
    /** Point (fractions of the render) in container px. */
    fun at(fx: Float, fy: Float) = Offset((w - comp.w * k) / 2 + fx * comp.w * k, (h - comp.h * k) / 2 + fy * comp.h * k)
    fun rect(name: String): Box? = comp.anchors[name]?.let { cropAnchor(it, comp.w.toFloat(), comp.h.toFloat(), w, h) }
    fun center(name: String): Offset = rect(name)?.let { Offset((it.left + it.right) / 2, (it.top + it.bottom) / 2) } ?: Offset(w / 2, h / 2)
    /** Places a control on anchor [name]; grows it (centred) to at least [min] so it stays easy to hit. */
    fun Modifier.anchor(name: String, min: Dp = 0.dp, minH: Dp = min, maxBottom: Float = Float.MAX_VALUE): Modifier {
        val r = rect(name)?.let { it.copy(bottom = minOf(it.bottom, maxBottom)) } ?: return this // maxBottom: keep clear of the nav on short screens
        val mw = maxOf(r.width, min.value * density); val mh = maxOf(r.height, minH.value * density)
        val l = r.left - (mw - r.width) / 2; val t = r.top - (mh - r.height) / 2
        return this.offset { IntOffset(l.roundToInt(), t.roundToInt()) }.size((mw / density).dp, (mh / density).dp)
    }
}

/**
 * A Blender-rendered scene: layers drawn back to front with ContentScale.Crop, light layers added
 * (BlendMode.Plus), every effect applied in the draw phase. [overlay] places the live controls.
 */
@Composable
fun SceneView(comp: Comp, modifier: Modifier = Modifier, fx: LayerFx.(layer: Layer, s: SceneScope) -> Unit = { _, _ -> },
              overlay: @Composable BoxScope.(SceneScope) -> Unit = {}) {
    BoxWithConstraints(modifier.fillMaxSize().clipToBounds()) { // Crop overflows the box; without the clip it paints over the neighbouring page
        val d = LocalDensity.current
        val wpx = constraints.maxWidth.toFloat(); val hpx = constraints.maxHeight.toFloat()
        val scope = remember(comp, wpx, hpx) { SceneScope(comp, wpx, hpx, d.density) }
        val ctx = LocalContext.current
        // decoded off the main thread; the pager composes the next page early, so it is ready before it shows
        val loaded by produceState<Pair<Comp, List<ImageBitmap>>?>(null, comp) {
            value = comp to withContext(Dispatchers.IO) { comp.layers.map { BitmapFactory.decodeResource(ctx.resources, it.res, BitmapFactory.Options().apply { inScaled = false }).asImageBitmap() } }
        }
        val e = remember { LayerFx() }
        Canvas(Modifier.fillMaxSize()) {
            val imgs = imagesFor(comp, loaded) ?: return@Canvas
            val s = maxOf(size.width / comp.w, size.height / comp.h)
            val ox = (size.width - comp.w * s) / 2; val oy = (size.height - comp.h * s) / 2
            comp.layers.forEachIndexed { i, l ->
                e.reset(); e.fx(l, scope)
                val left = ox + l.rect[0] * comp.w * s; val top = oy + l.rect[1] * comp.h * s
                val dst = IntSize(((l.rect[2] - l.rect[0]) * comp.w * s).roundToInt(), ((l.rect[3] - l.rect[1]) * comp.h * s).roundToInt())
                val pivot = if (e.pivot != Offset.Unspecified) e.pivot else center
                withTransform({ translate(e.dx, e.dy); rotate(e.rot, pivot); scale(e.scale, e.scale, pivot) }) {
                    drawImage(imgs[i], dstOffset = IntOffset(left.roundToInt(), top.roundToInt()), dstSize = dst, alpha = e.alpha,
                        colorFilter = e.filter, blendMode = if (l.additive) BlendMode.Plus else BlendMode.SrcOver, filterQuality = FilterQuality.Low)
                }
            }
        }
        overlay(scope)
    }
}

/**
 * The decoded layers, only if they belong to [comp]. produceState keeps the previous value until the new
 * decode finishes; drawing another comp's bitmaps against this comp's layer list crashed on rotation
 * (IndexOutOfBounds when the layer counts differ).
 */
fun <T> imagesFor(comp: Comp, loaded: Pair<Comp, List<T>>?): List<T>? = loaded?.takeIf { it.first === comp && it.second.size == comp.layers.size }?.second

/** Hue rotation as a colour matrix (the standard luminance-preserving one); [deg] in degrees. */
fun hueRotate(deg: Float): ColorFilter {
    val a = Math.toRadians(deg.toDouble()); val c = cos(a).toFloat(); val s = sin(a).toFloat()
    return ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
        .213f + c * .787f - s * .213f, .715f - c * .715f - s * .715f, .072f - c * .072f + s * .928f, 0f, 0f,
        .213f - c * .213f + s * .143f, .715f + c * .285f + s * .140f, .072f - c * .072f - s * .283f, 0f, 0f,
        .213f - c * .213f - s * .787f, .715f - c * .715f + s * .715f, .072f + c * .928f + s * .072f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f)))
}

/** 0..1..0 ease-in-out wave with period [ms], shifted by [phase] (0..1). */
fun wave(t: Long, ms: Int, phase: Float = 0f): Float = ((1 - cos(((t.toFloat() / ms + phase) * 2 * Math.PI))) / 2).toFloat()
