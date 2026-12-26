package app.companion.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.companion.R
import app.companion.media.MediaModule
import app.companion.media.MediaState
import app.companion.scenery.*
import app.companion.sounddeck.DeckState
import app.companion.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

class MediaActions(val toggle: () -> Unit = {}, val next: () -> Unit = {}, val prev: () -> Unit = {}, val volume: (Float) -> Unit = {}) {
    constructor(m: MediaModule) : this(m::toggle, m::next, m::prev, m::setVolume)
}

class GarageState(val pc: String?, val via: String?, val version: String, val upToDate: Boolean = false, val checking: Boolean = false, val disabled: Set<String> = emptySet())
class GarageActions(val forget: () -> Unit = {}, val pair: () -> Unit = {}, val guide: () -> Unit = {}, val check: () -> Unit = {}, val setPage: (id: String, on: Boolean) -> Unit = { _, _ -> })

// ---------- living room ----------

/** Spotify page: a moon window in the ruins. The stone screen shows cover, title, artist and transport; the ledge below is the PC volume; the backlight takes the cover colour. */
@Composable
fun LivingPage(m: MediaState, a: MediaActions, active: Boolean) {
    val reduced = rememberReducedMotion()
    val glow by animateColorAsState(m.glow?.let { Color(it) } ?: Tokens.Colors.accent, if (reduced) snap() else tween(Tokens.Motion.DurGlow, easing = Tokens.Motion.easeInOut), label = "glow")
    val glowOn by animateFloatAsState(if (m.supported && m.available) 1f else .35f, Motion.spec(reduced, Tokens.Motion.DurMed), label = "glowOn")
    KitScene(SceneData.spotify, active, lightTint = glow, lightAlpha = glowOn) { sc ->
        with(sc) {
            Box(Modifier.anchor("focal"), Alignment.Center) { TvScreen(m, a) }
            if (m.supported) SoundbarVolume(m.volume, a.volume, Modifier.anchor("volume", minH = 56.dp))
        }
    }
}

@Composable
private fun TvScreen(m: MediaState, a: MediaActions) = BoxWithConstraints(Modifier.fillMaxSize().padding(14.dp), Alignment.Center) {
    when {
        !m.supported -> Notice(R.drawable.ic_desktop, "Needs a Windows PC")
        !m.available -> Notice(R.drawable.ic_music, "Nothing playing")
        else -> {
          val cover = minOf(maxHeight * .44f, maxWidth * .34f, 132.dp)
          Column(Modifier.fillMaxSize().riseIn(), Arrangement.SpaceEvenly, Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(cover).clip(RoundedCornerShape(Tokens.Radius.md)).background(Deck.bezel)) {
                    m.cover?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }
                Column(Modifier.weight(1f)) {
                    Text(m.title, color = Deck.text, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 24.sp)
                    Text(m.artist, color = Deck.dim, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                IconBtn(R.drawable.ic_skip_back, "Previous", a.prev, ghost = true, size = 60.dp, tint = Deck.text)
                IconBtn(if (m.playing) R.drawable.ic_pause else R.drawable.ic_play, if (m.playing) "Pause" else "Play", a.toggle, primary = true, size = 68.dp)
                IconBtn(R.drawable.ic_skip_forward, "Next", a.next, ghost = true, size = 60.dp, tint = Deck.text)
            }
          }
        }
    }
}

@Composable
private fun Notice(icon: Int, text: String) = Column(Modifier.riseIn(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Ic(icon, tint = Deck.dim, size = 36.dp); Text(text, color = Deck.dim, fontSize = 15.sp)
}

/** LED segments on the soundbar; tap or drag anywhere along it (the touch area is taller than the bar). */
@Composable
private fun SoundbarVolume(value: Float, onChange: (Float) -> Unit, modifier: Modifier) {
    val cb = rememberUpdatedState(onChange)
    val v = rememberUpdatedState(value)
    var w by remember { mutableFloatStateOf(1f) }
    val pct = (value * 100).roundToInt()
    Canvas(modifier
        .semantics { contentDescription = "PC volume"; progressBarRangeInfo = ProgressBarRangeInfo(value, 0f..1f); stateDescription = "$pct%"
            setProgress { cb.value(it.coerceIn(0f, 1f)); true } }
        .onSizeChanged { w = it.width.toFloat().coerceAtLeast(1f) }
        .pointerInput(Unit) { detectTapGestures(onPress = { o -> cb.value((o.x / w).coerceIn(0f, 1f)) }) }
        .pointerInput(Unit) { detectHorizontalDragGestures { c, _ -> cb.value((c.position.x / w).coerceIn(0f, 1f)) } }) {
        val n = 20; val gap = 3.dp.toPx(); val sw = (size.width - 16.dp.toPx() - gap * (n - 1)) / n; val sh = 6.dp.toPx()
        val lit = (v.value * n).roundToInt()
        for (i in 0 until n) drawRoundRect(if (i < lit) Tokens.Colors.accentBright else Color.White.copy(alpha = .12f),
            Offset(8.dp.toPx() + i * (sw + gap), (size.height - sh) / 2), Size(sw, sh), CornerRadius(2.dp.toPx()))
    }
}

// ---------- garage ----------

/**
 * Settings page: a workshop corner of the ruins. Hero = the notice board listing every registry page with an on/off switch
 * (required pages show a lock). Everything else is a small object on the right: clipboard (guide),
 * plate (version, tap = check), knob (check for updates), monitor (paired PC / pair), pair box, e-stop (hold to forget).
 */
@Composable
fun GaragePage(g: GarageState, a: GarageActions, active: Boolean, pages: List<HomePage> = HomePages) {
    val reduced = rememberReducedMotion()
    val press = remember { Animatable(0f) } // hold progress = how far the e-stop cap is pushed in
    var gone by remember { mutableStateOf(false) }
    val fade by animateFloatAsState(if (gone) 0f else 1f, Motion.spec(reduced, Tokens.Motion.DurMed), finishedListener = { if (gone) { a.forget(); gone = false } }, label = "forget")
    var hint by remember { mutableStateOf(false) }
    LaunchedEffect(hint) { if (hint) { delay(2500); hint = false } }
    KitScene(SceneData.garage, active) { sc ->
        with(sc) {
            PageBoard(pages, g.disabled, a.setPage, Modifier.anchor("board"))
            val dark = Color(0xFF1B1C20)
            Column(Modifier.anchor("guide", 48.dp).semantics(mergeDescendants = true) { contentDescription = "Guide"; role = Role.Button }.pressable(onTap = a.guide),
                Arrangement.Center, Alignment.CenterHorizontally) {
                Ic(R.drawable.ic_play, tint = dark, size = 18.dp); Text("Guide", color = dark, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
            Box(Modifier.anchor("plate", minH = 48.dp).semantics { contentDescription = "Version ${g.version}, check for updates"; role = Role.Button }.pressable(onTap = { if (!g.checking) a.check() }), Alignment.Center) {
                Text("v${g.version}", color = dark, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
            }
            Box(Modifier.anchor("check", 48.dp).semantics { contentDescription = "Check for updates"; role = Role.Button }.pressable(onTap = { if (!g.checking) a.check() }), Alignment.Center) {
                val spin = if (g.checking) infinite(1100) else null
                val ok by animateFloatAsState(if (g.upToDate) 1f else 0f, Motion.spec(reduced, Tokens.Motion.DurMed), label = "ok")
                Ic(R.drawable.ic_refresh, Modifier.graphicsLayer { rotationZ = (spin?.value ?: 0f) * 360f; alpha = 1f - ok }, Deck.text, 18.dp)
                Ic(R.drawable.ic_check, Modifier.graphicsLayer { alpha = ok; scaleX = .6f + .4f * ok; scaleY = scaleX }, Tokens.Colors.accentBright, 18.dp)
            }
            Column(Modifier.anchor("monitor").graphicsLayer { alpha = fade }.then(if (g.pc == null) Modifier.semantics { contentDescription = "Pair a computer"; role = Role.Button }.pressable(onTap = a.pair) else Modifier),
                Arrangement.Center, Alignment.CenterHorizontally) {
                if (g.pc != null) {
                    Text(g.pc, color = Deck.text, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 6.dp))
                    Ic(if (g.via?.contains("USB", true) == true) R.drawable.ic_usb else R.drawable.ic_bluetooth, tint = Tokens.Colors.accentBright, size = 14.dp)
                } else Ic(R.drawable.ic_plus, tint = Deck.dim, size = 18.dp)
            }
            Box(Modifier.anchor("pair", 48.dp).semantics { contentDescription = "Pair a computer"; role = Role.Button }.pressable(onTap = a.pair), Alignment.Center) {
                Ic(R.drawable.ic_pair, tint = Deck.text, size = 18.dp)
            }
            if (g.pc != null) {
                val r = rect("forget")
                EStopCap(press, fade, Modifier.anchor("forget"))
                HoldButton(null, "Forget this computer", { gone = true }, Modifier.anchor("forget", 56.dp), onTap = { hint = true }, bg = Color.Transparent,
                    fill = press, showFill = false, onCancel = { hint = true })
                if (hint && r != null) {
                    val d = LocalDensity.current
                    Text("Hold to forget this computer", Modifier.offset { androidx.compose.ui.unit.IntOffset(0, (r.top - with(d) { 40.dp.toPx() }).roundToInt()) }
                        .fillMaxWidth().wrapContentWidth(Alignment.End).padding(end = 12.dp).riseIn().clip(RoundedCornerShape(Tokens.Radius.md)).background(Color.Black.copy(alpha = .7f)).padding(horizontal = 12.dp, vertical = 6.dp),
                        color = Deck.text, fontSize = 13.sp)
                }
            }
        }
    }
}

/**
 * The e-stop's red cap, flat like the scene: a red disc with a hard darker lower half. Held, it sinks into the gold box
 * (shrinks and drops, transform only) while a dark socket ring shows around it (opacity only).
 */
@Composable
private fun EStopCap(press: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>, fade: Float, modifier: Modifier) = Canvas(modifier.graphicsLayer {
    val p = press.value; scaleX = 1f - .2f * p; scaleY = scaleX; translationY = p * size.height * .06f; alpha = fade
}) {
    val r = size.minDimension * .44f
    drawCircle(Color(0xFF7A231C), r * 1.08f, alpha = press.value) // socket
    drawCircle(Color(0xFFC8463A), r)
    drawArc(Color(0xFF9C3027), 0f, 180f, true, topLeft = center - Offset(r, r), size = Size(r * 2, r * 2))
    drawCircle(Color(0xFFC8463A), r * .62f)
}

/** The notice board: one pinned paper card per page; tap a card to switch it. Cards grow to fill the board (2 rows past 4 pages). */
@Composable
private fun PageBoard(pages: List<HomePage>, disabled: Set<String>, setPage: (String, Boolean) -> Unit, modifier: Modifier) = BoxWithConstraints(modifier.padding(6.dp)) {
    val cols = if (pages.size <= 4) pages.size.coerceAtLeast(1) else (pages.size + 1) / 2
    val rows = (pages.size + cols - 1) / cols
    val gap = if (cols > 3) 6.dp else 12.dp
    val w = minOf((maxWidth - gap * (cols - 1)) / cols, 190.dp)
    val h = minOf((maxHeight - gap * (rows - 1)) / rows, 132.dp)
    Column(Modifier.fillMaxSize(), Arrangement.spacedBy(gap, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        pages.chunked(cols).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) { row.forEach { p -> PageCard(p, p.required || p.id !in disabled, setPage, Modifier.size(w, h)) } }
        }
    }
}

@Composable
private fun PageCard(p: HomePage, on: Boolean, setPage: (String, Boolean) -> Unit, modifier: Modifier) {
    val reduced = rememberReducedMotion()
    val dim by animateFloatAsState(if (on) 1f else .55f, Motion.spec(reduced, Tokens.Motion.DurMed), label = "card")
    val ink = Color(0xFF1B1C20)
    Box(modifier
        .semantics(mergeDescendants = true) { contentDescription = p.title; role = Role.Switch; stateDescription = if (p.required) "Always on" else if (on) "On" else "Off"
            if (!p.required) onClick { setPage(p.id, !on); true } }
        .then(if (p.required) Modifier else Modifier.pressable(onTap = { setPage(p.id, !on) }))
        .graphicsLayer { alpha = dim }) {
        Column(Modifier.fillMaxSize().padding(top = 6.dp).clip(RoundedCornerShape(Tokens.Radius.md)).background(Color(0xFFEDE9E0)).padding(start = 6.dp, end = 0.dp, bottom = 6.dp), Arrangement.SpaceBetween) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { // icon + switch on top, title below: fits 8 pages on the board
                Ic(p.icon, tint = ink, size = 22.dp)
                if (p.required) Box(Modifier.size(48.dp), Alignment.Center) { Ic(R.drawable.ic_lock, tint = ink.copy(alpha = .6f), size = 18.dp) } else Toggle(on, null, p.title)
            }
            Text(p.title, Modifier.padding(end = 4.dp), color = ink, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, letterSpacing = 0.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 16.sp)
        }
        Box(Modifier.align(Alignment.TopCenter).size(12.dp).background(Tokens.Colors.error, CircleShape)) // pin
    }
}
