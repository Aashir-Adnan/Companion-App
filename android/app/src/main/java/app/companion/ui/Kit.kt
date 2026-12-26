package app.companion.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.companion.R
import app.companion.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Shared UI kit for the Kön screens. Motion here is transform/opacity only and honours [rememberReducedMotion]. */
private val Ease = Tokens.Motion.easeOut

@Composable
fun Ic(id: Int, modifier: Modifier = Modifier, tint: Color = Deck.text, size: Dp = 24.dp) =
    Icon(painterResource(id), null, modifier.size(size), tint)

/** Round icon button: a cast coin (primary = bronze, else marble; ghost = the icon engraved on whatever is behind). [desc] is the accessibility label. */
@Composable
fun IconBtn(icon: Int, desc: String, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false,
            ghost: Boolean = false, size: Dp = 56.dp, tint: Color? = null) {
    val size = maxOf(size, 48.dp) // touch target floor
    val face = if (primary) Face.Bronze else Face.Marble
    Box(modifier.size(size).semantics { contentDescription = desc; role = Role.Button }.pressable(onTap = onClick)
        .then(if (ghost) Modifier else Modifier.clip(CircleShape).background(face.edge).padding(3.dp).clip(CircleShape).stone(face, icon, chipped = false)),
        Alignment.Center) { if (ghost && tint != null) Ic(icon, tint = tint, size = if (size > 60.dp) 32.dp else 24.dp) else EngIc(icon, face, size = if (size > 60.dp) 32.dp else 24.dp) }
}

@Composable
fun Modifier.riseIn(n: Int = 0): Modifier {
    val reduced = rememberReducedMotion()
    val a = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) { if (!reduced) { delay(n * 60L); a.animateTo(1f, tween(Tokens.Motion.DurMed, easing = Ease)) } }
    return graphicsLayer { alpha = a.value; translationY = (1f - a.value) * 8.dp.toPx() }
}

@Composable
fun infinite(ms: Int, from: Float = 0f, to: Float = 1f, easing: Easing = LinearEasing, reverse: Boolean = false): State<Float> {
    if (rememberReducedMotion()) return remember { mutableFloatStateOf(to) }
    return rememberInfiniteTransition(label = "inf").animateFloat(from, to,
        infiniteRepeatable(tween(ms, easing = easing), if (reverse) RepeatMode.Reverse else RepeatMode.Restart), label = "f")
}

/** Round icon plate with an optional calm ring pulse (scale+alpha) and corner badge. */
@Composable
fun Orb(icon: Int, modifier: Modifier = Modifier, tint: Color = Deck.dim, ring: Boolean = false, badge: Int? = null, size: Dp = 120.dp,
        content: (@Composable BoxScope.() -> Unit)? = null) {
    val t = infinite(1800, easing = Ease)
    Box(modifier.size(size), Alignment.Center) {
        if (ring) Box(Modifier.fillMaxSize().graphicsLayer { val p = t.value; scaleX = 0.85f + 0.85f * p; scaleY = scaleX; alpha = 0.45f * (1f - p) }
            .border(2.dp, tint, CircleShape))
        Box(Modifier.fillMaxSize().clip(CircleShape).background(Face.Marble.edge).padding(4.dp).clip(CircleShape).stone(Face.Marble, icon, chipped = false), Alignment.Center) {
            if (content != null) content() else EngIc(icon, Face.Marble, size = 48.dp, ink = if (tint == Deck.dim) Face.Marble.ink else tint) }
        badge?.let { Coin(it, Face.Bronze, Modifier.align(Alignment.BottomEnd).size(40.dp), 20.dp) }
    }
}


/** phone ——— desktop wire: three dots travel along it; [cut] = dashed, no dots (unreachable). */
@Composable
fun Wire(modifier: Modifier = Modifier, cut: Boolean = false) {
    val t = infinite(1500, easing = Tokens.Motion.easeInOut)
    Canvas(modifier.width(86.dp).height(8.dp)) {
        val y = size.height / 2
        drawLine(Deck.dim, Offset(0f, y), Offset(size.width, y), 2.dp.toPx(), cap = StrokeCap.Round,
            pathEffect = if (cut) androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 8.dp.toPx())) else null)
        if (!cut) for (i in 0..2) {
            val p = (t.value + i / 3f) % 1f
            val a = if (p < .2f) p / .2f else if (p > .8f) (1f - p) / .2f else 1f
            drawCircle(Deck.hi.copy(alpha = a), 4.dp.toPx(), Offset(p * (size.width - 8.dp.toPx()) + 4.dp.toPx(), y))
        }
    }
}

@Composable
fun Chain(a: Int, b: Int, cut: Boolean = false, tint: Color = Deck.dim) =
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Ic(a, tint = tint, size = 32.dp); Wire(cut = cut); Ic(b, tint = tint, size = 32.dp)
    }

enum class TxState { Idle, Live, Bad }

/** USB + Bluetooth chips with a status dot. */
@Composable
fun Transports(usb: TxState, bt: TxState) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    for ((ic, s) in listOf(R.drawable.ic_usb to usb, R.drawable.ic_bluetooth to bt)) Box(Modifier.size(40.dp).stone(Face.Marble, ic), Alignment.Center) {
        EngIc(ic, Face.Marble, size = 20.dp, ink = if (s == TxState.Live) Deck.hi else Deck.dim)
        Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(7.dp).background(when (s) { TxState.Live -> Deck.ok; TxState.Bad -> Deck.danger; else -> Deck.dim }, CircleShape))
    }
}

/** Check mark that strokes itself in (the one allowed non-transform animation: small check icons). */
@Composable
fun DrawnCheck(modifier: Modifier = Modifier, color: Color = Deck.bg, size: Dp = 56.dp) {
    val reduced = rememberReducedMotion()
    val p = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) { if (!reduced) { delay(120); p.animateTo(1f, tween(360, easing = Ease)) } }
    Canvas(modifier.size(size)) {
        val s = this.size.width / 24f
        val path = Path().apply { moveTo(5f * s, 12.5f * s); lineTo(9.5f * s, 17f * s); lineTo(19f * s, 7.5f * s) }
        val seg = Path(); PathMeasure().apply { setPath(path, false); getSegment(0f, length * p.value, seg, true) }
        drawPath(seg, color, style = Stroke(2.dp.toPx() * (size.value / 24f).coerceAtLeast(1f), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun Spinner(modifier: Modifier = Modifier, color: Color = Deck.hi) {
    val t = infinite(1100)
    Canvas(modifier.graphicsLayer { rotationZ = t.value * 360f }) {
        drawArc(color, 0f, 180f, false, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
    }
}

/** Switch: track tint crossfades by alpha, knob moves by translationX. [onChange] null = display only (the parent handles taps). */
@Composable
fun Toggle(on: Boolean, onChange: ((Boolean) -> Unit)?, desc: String, modifier: Modifier = Modifier) {
    val reduced = rememberReducedMotion()
    val x by animateFloatAsState(if (on) 1f else 0f, Motion.spec(reduced, Tokens.Motion.DurMed), label = "tg")
    Box(modifier.size(48.dp).then(if (onChange == null) Modifier else Modifier.semantics { contentDescription = desc; role = Role.Switch }.pressable(onTap = { onChange(!on) })), Alignment.Center) { // 48dp touch box around the 48x28 track
        Box(Modifier.size(48.dp, 28.dp).clip(RoundedCornerShape(14.dp)).background(Tokens.Greek.groove)) { // carved groove; olive inlay fades in when on
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = x }.background(Deck.ok))
            Box(Modifier.padding(3.dp).size(22.dp).graphicsLayer { translationX = x * 20.dp.toPx() }.clip(CircleShape).background(Tokens.Greek.bronzeDk).padding(2.dp)
                .clip(CircleShape).background(Tokens.Greek.bronzeFace)) // bronze coin
        }
    }
}

/**
 * Hold [Tokens.Motion.DurHold] ms to confirm; fill scales up while held, cancels (and shrinks back) on release.
 * Pass [fill] to drive your own visual from the hold progress (e.g. a button that presses in); [onCancel] = released early.
 */
@Composable
fun HoldButton(icon: Int?, desc: String, onConfirm: () -> Unit, modifier: Modifier = Modifier, onTap: () -> Unit = {}, bg: Color = Deck.bezel, iconSize: Dp = 24.dp,
               fill: Animatable<Float, AnimationVector1D> = remember { Animatable(0f) }, showFill: Boolean = true, onCancel: () -> Unit = {}) {
    val cancel = rememberUpdatedState(onCancel)
    val scope = rememberCoroutineScope()
    val reduced = rememberReducedMotion()
    val cb = rememberUpdatedState(onConfirm)
    val cb2 = rememberUpdatedState(onTap)
    val held = stringResource(R.string.hold_suffix, desc)
    // TalkBack activate (no hold possible) confirms via the semantics onClick below.
    Box(modifier.size(48.dp).semantics { contentDescription = held; role = Role.Button; onClick(label = desc) { onConfirm(); true } }.clip(CircleShape).background(bg)
        .pointerInput(Unit) {
            detectTapGestures(onTap = { cb2.value() }, onPress = {
                val job = scope.launch {
                    if (reduced) delay(Tokens.Motion.DurHold.toLong()) else fill.animateTo(1f, tween(Tokens.Motion.DurHold, easing = LinearEasing))
                    cb.value()
                }
                val released = try { tryAwaitRelease() } finally { if (job.isActive) { job.cancel(); scope.launch { fill.animateTo(0f, tween(Tokens.Motion.DurFast, easing = Ease)) } } }
                if (released && fill.value < 1f && fill.value > 0f) cancel.value()
            })
        }, Alignment.Center) {
        if (showFill) Box(Modifier.fillMaxSize().graphicsLayer { scaleX = fill.value; scaleY = fill.value }.background(Deck.danger, CircleShape))
        if (icon != null) Ic(icon, tint = Deck.text, size = iconSize)
    }
}

/** Custom volume track: fill = scaleX, knob = translationX (Material Slider animates non-transform properties). */
@Composable
fun VolumeTrack(value: Float, onChange: (Float) -> Unit, modifier: Modifier = Modifier) {
    val cb = rememberUpdatedState(onChange)
    var w by remember { mutableFloatStateOf(1f) }
    val label = stringResource(R.string.volume)
    Box(modifier.height(48.dp).semantics { contentDescription = label }.pointerInput(Unit) {
        detectTapGestures(onPress = { o -> cb.value((o.x / w).coerceIn(0f, 1f)) })
    }.pointerInput(Unit) {
        detectHorizontalDragGestures { c, _ -> cb.value((c.position.x / w).coerceIn(0f, 1f)) }
    }.onSizeChanged { w = it.width.toFloat().coerceAtLeast(1f) }, Alignment.CenterStart) {
        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Deck.bezel))
        Box(Modifier.fillMaxWidth().height(6.dp).graphicsLayer { scaleX = value; transformOrigin = TransformOrigin(0f, .5f) }.clip(CircleShape).background(Deck.accent))
        Box(Modifier.size(20.dp).graphicsLayer { translationX = value * w - 10.dp.toPx() }.background(Deck.text, CircleShape))
    }
}

/** Four rounded corner brackets of a square [s] (viewfinder look). */
fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBrackets(color: Color, s: Float, r: Float, l: Float, w: Float) {
    val p = Path().apply {
        moveTo(0f, l); lineTo(0f, r); arcTo(androidx.compose.ui.geometry.Rect(0f, 0f, 2 * r, 2 * r), 180f, 90f, false); lineTo(l, 0f)
        moveTo(s - l, 0f); lineTo(s - r, 0f); arcTo(androidx.compose.ui.geometry.Rect(s - 2 * r, 0f, s, 2 * r), 270f, 90f, false); lineTo(s, l)
        moveTo(s, s - l); lineTo(s, s - r); arcTo(androidx.compose.ui.geometry.Rect(s - 2 * r, s - 2 * r, s, s), 0f, 90f, false); lineTo(s - l, s)
        moveTo(l, s); lineTo(r, s); arcTo(androidx.compose.ui.geometry.Rect(0f, s - 2 * r, 2 * r, s), 90f, 90f, false); lineTo(0f, s - l)
    }
    drawPath(p, color, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round))
}
