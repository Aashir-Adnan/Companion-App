package app.companion.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.rememberPagerState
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

class GarageState(val pc: String?, val via: String?, val keepAwake: Boolean, val version: String, val upToDate: Boolean = false, val checking: Boolean = false)
class GarageActions(val keep: (Boolean) -> Unit = {}, val forget: () -> Unit = {}, val pair: () -> Unit = {}, val guide: () -> Unit = {}, val check: () -> Unit = {})

private val HomeNav = listOf(NavItem(R.drawable.ic_soundboard, "Soundboard"), NavItem(R.drawable.ic_music, "Spotify"), NavItem(R.drawable.ic_settings, "Settings"))

/** Connected home: club (soundboard), living room (what the PC plays), garage (settings, all the way right). */
@Composable
fun HomeScreen(deck: DeckState, da: DeckActions, media: MediaState, ma: MediaActions, g: GarageState, ga: GarageActions, initialPage: Int = 0) {
    val pager = rememberPagerState(initialPage) { HomeNav.size }
    HomePager(HomeNav, pager) { i, active ->
        when (i) {
            0 -> ClubPage(deck, da, active)
            1 -> LivingPage(media, ma, active)
            else -> GaragePage(g, ga, active)
        }
    }
}

// ---------- living room ----------

/** Spotify page: the TV shows cover, title, artist and transport; the soundbar is the PC volume; the backlight takes the cover colour. */
@Composable
fun LivingPage(m: MediaState, a: MediaActions, active: Boolean) {
    val t = rememberSceneClock(active)
    val reduced = rememberReducedMotion()
    val glow by animateColorAsState(m.glow?.let { Color(it) } ?: Tokens.Colors.accent, if (reduced) snap() else tween(Tokens.Motion.DurGlow, easing = Tokens.Motion.easeInOut), label = "glow")
    val glowOn by animateFloatAsState(if (m.supported && m.available) 1f else .35f, Motion.spec(reduced, Tokens.Motion.DurMed), label = "glowOn")
    SceneView(SceneData.living, fx = { l, s ->
        when (l.name) {
            "glow" -> { filter = ColorFilter.tint(glow, BlendMode.Modulate); alpha = glowOn }
            "plant" -> { rot = (wave(t.value, Tokens.Motion.LoopSway) - .5f) * 1.2f; pivot = s.at(l.rect[0] + (l.rect[2] - l.rect[0]) * .3f, l.rect[1] + (l.rect[3] - l.rect[1]) * .6f) }
        }
    }) { sc ->
        with(sc) {
            Box(Modifier.anchor("screen"), Alignment.Center) { TvScreen(m, a) }
            if (m.supported) SoundbarVolume(m.volume, a.volume, Modifier.anchor("volume", minH = 64.dp))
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

/** Settings page: a garage. Every setting is an object on the bench (each a 56dp+ target). */
@Composable
fun GaragePage(g: GarageState, a: GarageActions, active: Boolean) {
    val t = rememberSceneClock(active)
    val reduced = rememberReducedMotion()
    val lamp by animateFloatAsState(if (g.keepAwake) 1f else 0f, Motion.spec(reduced, Tokens.Motion.DurMed), label = "lamp")
    var gone by remember { mutableStateOf(false) }
    val fade by animateFloatAsState(if (gone) 0f else 1f, Motion.spec(reduced, Tokens.Motion.DurMed), finishedListener = { if (gone) { a.forget(); gone = false } }, label = "forget")
    var hint by remember { mutableStateOf(false) }
    LaunchedEffect(hint) { if (hint) { delay(2500); hint = false } }
    SceneView(SceneData.garage, fx = { l, s ->
        when (l.name) {
            "gear" -> { rot = (t.value % Tokens.Motion.LoopGear) * 360f / Tokens.Motion.LoopGear; pivot = s.center("gear") }
            "lampon" -> alpha = lamp
        }
    }) { sc ->
        with(sc) {
            val dark = Color(0xFF1B1C20)
            Column(Modifier.anchor("guide", 56.dp).semantics(mergeDescendants = true) { contentDescription = "Guide"; role = Role.Button }.pressable(onTap = a.guide),
                Arrangement.Center, Alignment.CenterHorizontally) {
                Ic(R.drawable.ic_play, tint = dark, size = 30.dp); Text("Guide", color = dark, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
            Box(Modifier.anchor("plate", minH = 56.dp).semantics { contentDescription = "Version ${g.version}, check for updates"; role = Role.Button }.pressable(onTap = { if (!g.checking) a.check() }), Alignment.Center) {
                Text("v${g.version}", color = dark, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 20.sp, maxLines = 1)
            }
            Box(Modifier.anchor("check", 56.dp).semantics { contentDescription = "Check for updates"; role = Role.Button }.pressable(onTap = { if (!g.checking) a.check() }), Alignment.Center) {
                val spin = if (g.checking) infinite(1100) else null
                val ok by animateFloatAsState(if (g.upToDate) 1f else 0f, Motion.spec(reduced, Tokens.Motion.DurMed), label = "ok")
                Ic(R.drawable.ic_refresh, Modifier.graphicsLayer { rotationZ = (spin?.value ?: 0f) * 360f; alpha = 1f - ok }, Deck.text, 30.dp)
                Ic(R.drawable.ic_check, Modifier.graphicsLayer { alpha = ok; scaleX = .6f + .4f * ok; scaleY = scaleX }, Tokens.Colors.accentBright, 30.dp)
            }
            Column(Modifier.anchor("monitor").graphicsLayer { alpha = fade }.then(if (g.pc == null) Modifier.semantics { contentDescription = "Pair a computer"; role = Role.Button }.pressable(onTap = a.pair) else Modifier),
                Arrangement.Center, Alignment.CenterHorizontally) {
                if (g.pc != null) {
                    Ic(R.drawable.ic_desktop, tint = Deck.text, size = 30.dp)
                    Text(g.pc, color = Deck.text, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 8.dp))
                    Ic(when { g.via?.contains("USB", true) == true -> R.drawable.ic_usb; g.via == "wifi" -> R.drawable.ic_wifi; else -> R.drawable.ic_bluetooth }, tint = Tokens.Colors.accentBright, size = 18.dp)
                } else { Ic(R.drawable.ic_desktop, tint = Deck.dim, size = 30.dp); Ic(R.drawable.ic_plus, tint = Deck.dim, size = 20.dp) }
            }
            Box(Modifier.anchor("pair", 56.dp).semantics { contentDescription = "Pair a computer"; role = Role.Button }.pressable(onTap = a.pair), Alignment.Center) {
                Ic(R.drawable.ic_pair, tint = Deck.text, size = 30.dp)
            }
            Row(Modifier.anchor("keep", 56.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                Ic(R.drawable.ic_eye, tint = Deck.dim, size = 20.dp); Toggle(g.keepAwake, a.keep, "Keep screen on")
            }
            if (g.pc != null) {
                val r = rect("forget")
                HoldButton(R.drawable.ic_trash, "Forget this computer", { gone = true }, Modifier.anchor("forget", 64.dp).graphicsLayer { alpha = fade },
                    onTap = { hint = true }, bg = Color.Transparent, iconSize = 28.dp)
                if (hint && r != null) {
                    val d = LocalDensity.current
                    Text("Hold to forget this computer", Modifier.offset { androidx.compose.ui.unit.IntOffset(0, (r.top - with(d) { 44.dp.toPx() }).roundToInt()) }
                        .fillMaxWidth().wrapContentWidth().riseIn().clip(RoundedCornerShape(Tokens.Radius.md)).background(Color.Black.copy(alpha = .7f)).padding(horizontal = 12.dp, vertical = 6.dp),
                        color = Deck.text, fontSize = 13.sp)
                }
            }
        }
    }
}
