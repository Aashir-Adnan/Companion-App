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
import androidx.compose.ui.res.stringResource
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
class GarageActions(val forget: () -> Unit = {}, val pair: () -> Unit = {}, val guide: () -> Unit = {}, val check: () -> Unit = {}, val setPage: (id: String, on: Boolean) -> Unit = { _, _ -> },
                    val credits: () -> Unit = {})

// ---------- living room ----------

/** Spotify page: a moon window in the ruins. The stone screen shows cover, title, artist and transport; the ledge below is the PC volume; the backlight takes the cover colour. */
@Composable
fun LivingPage(m: MediaState, a: MediaActions, active: Boolean) {
    val reduced = rememberReducedMotion()
    val glow by animateColorAsState(m.glow?.let { Color(it) } ?: Deck.accent, if (reduced) snap() else tween(Tokens.Motion.DurGlow, easing = Tokens.Motion.easeInOut), label = "glow")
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
        !m.supported -> Notice(R.drawable.ic_desktop, stringResource(R.string.media_needs_windows))
        !m.available -> Notice(R.drawable.ic_music, stringResource(R.string.media_nothing))
        else -> {
          val cover = minOf(maxHeight * .44f, maxWidth * .34f, 132.dp)
          Column(Modifier.fillMaxSize().riseIn(), Arrangement.SpaceEvenly, Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(cover).stone(Face.Bronze, 3)) {
                    m.cover?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }
                Column(Modifier.weight(1f)) {
                    Engraved(m.title, Face.Slate, size = 19.sp, maxLines = 2, align = androidx.compose.ui.text.style.TextAlign.Start)
                    Prose(m.artist, color = Face.Slate.ink.copy(alpha = .8f), size = 15.sp, align = androidx.compose.ui.text.style.TextAlign.Start, maxLines = 1)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                IconBtn(R.drawable.ic_skip_back, stringResource(R.string.media_previous), a.prev, ghost = true, size = 60.dp, tint = Face.Slate.ink)
                IconBtn(if (m.playing) R.drawable.ic_pause else R.drawable.ic_play, stringResource(if (m.playing) R.string.media_pause else R.string.media_play), a.toggle, primary = true, size = 68.dp)
                IconBtn(R.drawable.ic_skip_forward, stringResource(R.string.media_next), a.next, ghost = true, size = 60.dp, tint = Face.Slate.ink)
            }
          }
        }
    }
}

@Composable
private fun Notice(icon: Int, text: String) = Column(Modifier.riseIn(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
    EngIc(icon, Face.Slate, size = 36.dp); Engraved(text, Face.Slate, size = 15.sp)
}

/** LED segments on the soundbar; tap or drag anywhere along it (the touch area is taller than the bar). */
@Composable
private fun SoundbarVolume(value: Float, onChange: (Float) -> Unit, modifier: Modifier) {
    val cb = rememberUpdatedState(onChange)
    val v = rememberUpdatedState(value)
    var w by remember { mutableFloatStateOf(1f) }
    val pct = (value * 100).roundToInt()
    val label = stringResource(R.string.pc_volume)
    Canvas(modifier
        .semantics { contentDescription = label; progressBarRangeInfo = ProgressBarRangeInfo(value, 0f..1f); stateDescription = "$pct%"
            setProgress { cb.value(it.coerceIn(0f, 1f)); true } }
        .onSizeChanged { w = it.width.toFloat().coerceAtLeast(1f) }
        .pointerInput(Unit) { detectTapGestures(onPress = { o -> cb.value((o.x / w).coerceIn(0f, 1f)) }) }
        .pointerInput(Unit) { detectHorizontalDragGestures { c, _ -> cb.value((c.position.x / w).coerceIn(0f, 1f)) } }) {
        val n = 20; val gap = 3.dp.toPx(); val sw = (size.width - 16.dp.toPx() - gap * (n - 1)) / n; val sh = 6.dp.toPx()
        val lit = (v.value * n).roundToInt()
        for (i in 0 until n) drawRoundRect(if (i < lit) Tokens.Greek.flame else Color.Black.copy(alpha = .28f), // lit = fire-bowl amber, unlit = carved notch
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
fun GaragePage(g: GarageState, a: GarageActions, active: Boolean, pages: List<HomePage> = HomePages) = Box(Modifier.fillMaxSize()) {
    GarageScene(g, a, active, pages)
    StoneButton(stringResource(R.string.credits), a.credits, Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(10.dp), size = 11.sp)
}

@Composable
private fun GarageScene(g: GarageState, a: GarageActions, active: Boolean, pages: List<HomePage>) {
    val reduced = rememberReducedMotion()
    val press = remember { Animatable(0f) } // hold progress = how far the e-stop cap is pushed in
    var gone by remember { mutableStateOf(false) }
    val fade by animateFloatAsState(if (gone) 0f else 1f, Motion.spec(reduced, Tokens.Motion.DurMed), finishedListener = { if (gone) { a.forget(); gone = false } }, label = "forget")
    var hint by remember { mutableStateOf(false) }
    LaunchedEffect(hint) { if (hint) { delay(2500); hint = false } }
    KitScene(SceneData.garage, active) { sc ->
        with(sc) {
            PageBoard(pages, g.disabled, a.setPage, Modifier.anchor("board"))
            val guideLabel = stringResource(R.string.guide)
            Column(Modifier.anchor("guide", 48.dp).semantics(mergeDescendants = true) { contentDescription = guideLabel; role = Role.Button }.pressable(onTap = a.guide),
                Arrangement.Center, Alignment.CenterHorizontally) {
                EngIc(R.drawable.ic_play, size = 18.dp); Engraved(guideLabel, size = 11.sp)
            }
            val versionLabel = stringResource(R.string.version_check, g.version)
            Box(Modifier.anchor("plate", minH = 48.dp).semantics { contentDescription = versionLabel; role = Role.Button }.pressable(onTap = { if (!g.checking) a.check() }), Alignment.Center) {
                Engraved("v${g.version}", size = 12.sp)
            }
            val checkLabel = stringResource(R.string.check_updates)
            Box(Modifier.anchor("check", 48.dp).semantics { contentDescription = checkLabel; role = Role.Button }.pressable(onTap = { if (!g.checking) a.check() }), Alignment.Center) {
                val spin = if (g.checking) infinite(1100) else null
                val ok by animateFloatAsState(if (g.upToDate) 1f else 0f, Motion.spec(reduced, Tokens.Motion.DurMed), label = "ok")
                Ic(R.drawable.ic_refresh, Modifier.graphicsLayer { rotationZ = (spin?.value ?: 0f) * 360f; alpha = 1f - ok }, Deck.text, 18.dp)
                Ic(R.drawable.ic_check, Modifier.graphicsLayer { alpha = ok; scaleX = .6f + .4f * ok; scaleY = scaleX }, Deck.hi, 18.dp)
            }
            val pairLabel = stringResource(R.string.pair_computer)
            Column(Modifier.anchor("monitor").graphicsLayer { alpha = fade }.then(if (g.pc == null) Modifier.semantics { contentDescription = pairLabel; role = Role.Button }.pressable(onTap = a.pair) else Modifier),
                Arrangement.Center, Alignment.CenterHorizontally) {
                if (g.pc != null) {
                    Engraved(g.pc, Face.Slate, Modifier.padding(horizontal = 6.dp), size = 11.sp)
                    EngIc(when { g.via?.contains("USB", true) == true -> R.drawable.ic_usb; g.via == "wifi" -> R.drawable.ic_wifi; else -> R.drawable.ic_bluetooth }, Face.Slate, size = 14.dp)
                } else EngIc(R.drawable.ic_plus, Face.Slate, size = 18.dp)
            }
            Box(Modifier.anchor("pair", 48.dp).semantics { contentDescription = pairLabel; role = Role.Button }.pressable(onTap = a.pair), Alignment.Center) {
                EngIc(R.drawable.ic_pair, Face.Terra, size = 18.dp)
            }
            if (g.pc != null) {
                val r = rect("forget")
                EStopCap(press, fade, Modifier.anchor("forget"))
                HoldButton(null, stringResource(R.string.forget_computer), { gone = true }, Modifier.anchor("forget", 56.dp), onTap = { hint = true }, bg = Color.Transparent,
                    fill = press, showFill = false, onCancel = { hint = true })
                if (hint && r != null) {
                    val d = LocalDensity.current
                    Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(0, (r.top - with(d) { 48.dp.toPx() }).roundToInt()) }.fillMaxWidth().wrapContentWidth(Alignment.End).padding(end = 12.dp).riseIn()) {
                        Tabula { Engraved(stringResource(R.string.forget_hint), size = 13.sp) } }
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
    val title = stringResource(p.title)
    val state = stringResource(if (p.required) R.string.state_always_on else if (on) R.string.state_on else R.string.state_off)
    Box(modifier
        .semantics(mergeDescendants = true) { contentDescription = title; role = Role.Switch; stateDescription = state
            if (!p.required) onClick { setPage(p.id, !on); true } }
        .then(if (p.required) Modifier else Modifier.pressable(onTap = { setPage(p.id, !on) }))
        .graphicsLayer { alpha = dim }) {
        Column(Modifier.fillMaxSize().padding(top = 6.dp).stone(Face.Marble, p.id.hashCode()).padding(start = 6.dp, end = 0.dp, bottom = 8.dp), Arrangement.SpaceBetween) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { // icon + switch on top, title below: fits 8 pages on the board
                EngIc(p.icon, size = 22.dp)
                if (p.required) Box(Modifier.size(48.dp), Alignment.Center) { EngIc(R.drawable.ic_lock, size = 18.dp, ink = Deck.dim) } else Toggle(on, null, title)
            }
            Engraved(title, Face.Marble, Modifier.padding(end = 4.dp), size = 11.sp, maxLines = 2, align = androidx.compose.ui.text.style.TextAlign.Start)
        }
        Box(Modifier.align(Alignment.TopCenter).size(12.dp).clip(CircleShape).background(Tokens.Greek.bronzeDk).padding(2.dp).clip(CircleShape).background(Tokens.Greek.bronzeHi)) // bronze pin
    }
}
