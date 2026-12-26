package app.companion.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import app.companion.R
import app.companion.sounddeck.DeckState
import app.companion.sounddeck.Sound
import app.companion.sounddeck.SoundDeckModule
import app.companion.scenery.SceneData
import app.companion.scenery.SceneView
import app.companion.scenery.hueRotate
import app.companion.scenery.rememberSceneClock
import app.companion.scenery.wave
import app.companion.ui.theme.Tokens

private val PadPalette = with(Tokens.Colors) { listOf(padCoral, padAmber, padLime, padSky, padViolet, padPink) }

fun parseColor(s: String, fallback: Color = Deck.bezel): Color =
    runCatching { Color(android.graphics.Color.parseColor(s)) }.getOrDefault(fallback)

class DeckActions(val press: (Sound, String) -> Unit = { _, _ -> }, val release: (String) -> Unit = {}, val board: (String) -> Unit = {}) {
    constructor(m: SoundDeckModule) : this({ s, b -> m.press(s.id, b) }, m::release, m::activateBoard)
}

/** Soundboard page: a club. The pads live on the DJ controller (anchor "pads"); boards switch from chips on top. */
@Composable
fun ClubPage(st: DeckState, a: DeckActions, active: Boolean) {
    val t = rememberSceneClock(active)
    SceneView(SceneData.club, fx = { l, s ->
        if (l.name.startsWith("crowd")) { // six crowd layers bob out of step
            val i = l.name.last() - '0'; val ms = Tokens.Motion.LoopBob + i * 80
            dy = -wave(t.value, ms, (i * 420 + if (l.name.contains("front")) 200 else 0) / ms.toFloat()) * 0.0055f * s.h
        } else if (l.name == "beams") {
            filter = hueRotate((t.value % Tokens.Motion.LoopHue) * 360f / Tokens.Motion.LoopHue)
            alpha = 1f - .3f * wave(t.value, Tokens.Motion.LoopBreathe)
        }
    }) { sc ->
        val navTop = sc.h - WindowInsets.navigationBars.getBottom(LocalDensity.current) - with(LocalDensity.current) { 52.dp.toPx() }
        with(sc) { Box(Modifier.anchor("pads", maxBottom = navTop)) { PadArea(st, a) } }
        if (st.boards.size > 1) BoardChips(st, a, Modifier.align(Alignment.TopStart).statusBarsPadding().padding(top = 6.dp))
    }
}

@Composable
private fun BoardChips(st: DeckState, a: DeckActions, modifier: Modifier) =
    LazyRow(modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = Tokens.Space.md), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.sm)) { // left-aligned: the update banner sits top-right
        items(st.boards, key = { it.id }) { b ->
            val on = b.id == st.active?.id
            Box(Modifier.heightIn(min = 48.dp).pressable(onTap = { a.board(b.id) }), Alignment.Center) { // 48dp touch box, 36dp chip
                Text(b.name, Modifier.clip(RoundedCornerShape(Tokens.Radius.md))
                    .background(if (on) parseColor(b.color, Deck.accent) else Color.Black.copy(alpha = .5f)).padding(horizontal = 14.dp, vertical = 8.dp),
                    color = if (on) Deck.bg else Deck.text, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            }
        }
    }

@Composable
private fun PadArea(st: DeckState, a: DeckActions) {
    val b = st.active
    val inset = 10.dp
    when {
        st.boards.isEmpty() -> SkeletonGrid()
        b == null || b.sounds.isEmpty() -> EmptyBoard()
        else -> BoxWithConstraints(Modifier.fillMaxSize()) {
            // Pads grow to fill the controller face (capped); with many sounds fall back to 88dp pads that scroll.
            val gap = 8.dp
            val fit = fitPads(b.sounds.size, (maxWidth - inset * 2).value - 1f, (maxHeight - inset * 2).value, gap.value, min = 64f) // -1dp: the grid rounds columns down // landscape face is short: 64dp pads beat scrolling
            LazyVerticalGrid(fit?.let { GridCells.FixedSize(it.second.dp) } ?: GridCells.Adaptive(88.dp), Modifier.fillMaxSize().riseInKey(b.id),
                contentPadding = PaddingValues(inset),
                horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(gap, if (fit != null) Alignment.CenterVertically else Alignment.Top)) {
                items(b.sounds, key = { it.id }) { Pad(it, st, a, b.id) }
            }
        }
    }
}

@Composable private fun Modifier.riseInKey(key: Any): Modifier = key(key) { this.riseIn() }

@Composable private fun SkeletonGrid() {
    val t = infinite(1200, 0.5f, 1f, Tokens.Motion.easeInOut, reverse = true)
    LazyVerticalGrid(GridCells.Adaptive(88.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), userScrollEnabled = false) {
        items(12) { Box(Modifier.aspectRatio(1f).graphicsLayer { alpha = t.value }.clip(RoundedCornerShape(14.dp)).background(Deck.panel).border(2.dp, Deck.bezel, RoundedCornerShape(14.dp))) }
    }
}

@Composable private fun EmptyBoard() = Column(Modifier.fillMaxSize().riseIn(), Arrangement.Center, Alignment.CenterHorizontally) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (r in 0..1) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { for (c in 0..2) {
            val lit = r == 1 && c == 1
            Box(Modifier.size(64.dp).clip(RoundedCornerShape(14.dp)).background(if (lit) Deck.accent.copy(alpha = .12f) else Color.Transparent)
                .border(2.dp, if (lit) Deck.accent else Deck.bezel, RoundedCornerShape(14.dp)), Alignment.Center) { if (lit) Ic(R.drawable.ic_plus, tint = Tokens.Colors.accentBright, size = 28.dp) } } }
    }
    Spacer(Modifier.height(Tokens.Space.md)); Ic(R.drawable.ic_soundboard, tint = Deck.text, size = 32.dp)
}

@Composable
private fun Pad(s: Sound, st: DeckState, a: DeckActions, boardId: String) {
    val idx = (s.id.hashCode() and 0x7fffffff) % PadPalette.size
    val color = parseColor(s.color, PadPalette[idx])
    val img = st.images[s.id]
    val voice = st.voices.firstOrNull { it.soundId == s.id }
    val shape = RoundedCornerShape(14.dp)
    Box(Modifier.aspectRatio(1f).pressable(onDown = { a.press(s, boardId) }, onUp = { a.release(s.id) }).clip(shape)
        .background(Deck.panel.copy(alpha = .6f)).border(2.dp, color.copy(alpha = 0.55f), shape)) { // glassy, so the controller shows through like the preview
        if (img != null) Image(img.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(color.copy(alpha = .4f), color.copy(alpha = .12f)))))
        if (voice != null) {
            val glow = infinite(900, .25f, .8f, Tokens.Motion.easeInOut, reverse = true)
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = glow.value }.border(3.dp, color, shape))
            val progress = rememberProgress(voice.localStart, voice.durationMs, voice.loop)
            Box(Modifier.align(Alignment.TopStart).fillMaxWidth().height(5.dp).graphicsLayer { scaleX = progress(); transformOrigin = TransformOrigin(0f, 0f) }.background(Tokens.Colors.accentBright))
            if (voice.loop) Ic(R.drawable.ic_refresh, Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 6.dp), Deck.text.copy(alpha = .7f), 14.dp)
        }
        Text(s.title, Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xBB000000)))).padding(start = 8.dp, end = 8.dp, top = 16.dp, bottom = 6.dp),
            color = Deck.text, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

/** Frame-driven progress 0..1 (read inside graphicsLayer so only the draw phase re-runs). */
@Composable
private fun rememberProgress(start: Long, durMs: Long, loop: Boolean): () -> Float {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(start) { while (true) { androidx.compose.runtime.withFrameNanos { now = System.currentTimeMillis() } } }
    return {
        val e = (now - start).coerceAtLeast(0)
        if (durMs <= 0) 0f else if (loop) (e % durMs).toFloat() / durMs else (e.toFloat() / durMs).coerceAtMost(1f)
    }
}
