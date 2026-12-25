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
import androidx.compose.ui.unit.sp
import app.companion.R
import app.companion.sounddeck.DeckState
import app.companion.sounddeck.Sound
import app.companion.sounddeck.SoundDeckModule
import app.companion.ui.theme.Tokens

private val PadPalette = with(Tokens.Colors) { listOf(padCoral, padAmber, padLime, padSky, padViolet, padPink) }

fun parseColor(s: String, fallback: Color = Deck.bezel): Color =
    runCatching { Color(android.graphics.Color.parseColor(s)) }.getOrDefault(fallback)

class DeckActions(val press: (Sound, String) -> Unit = { _, _ -> }, val release: (String) -> Unit = {}, val board: (String) -> Unit = {},
                  val stopAll: () -> Unit = {}, val volume: (Float) -> Unit = {}, val settings: () -> Unit = {})

@Composable
fun DeckScreen(m: SoundDeckModule, onSettings: () -> Unit, pc: String = "PC", via: String = "bluetooth") {
    val st by m.state.collectAsState()
    DeckContent(st, DeckActions(m::press2, m::release, m::activateBoard, m::stopAll, m::setVolume, onSettings), pc = pc, via = via)
}
private fun SoundDeckModule.press2(s: Sound, board: String) = press(s.id, board)

@Composable
fun DeckContent(st: DeckState, a: DeckActions, connected: Boolean = true, pc: String = "PC", via: String = "bluetooth") {
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(52.dp).padding(start = Tokens.Space.lg, end = Tokens.Space.sm), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(32.dp)) {
                Ic(R.drawable.ic_mark_small, Modifier.align(Alignment.Center), Color.Unspecified, 26.dp)
                // the mark's lit dot already says "live"; a warn dot only when the link is down
                if (!connected) Box(Modifier.align(Alignment.BottomEnd).size(10.dp).border(2.dp, Deck.bg, CircleShape).padding(2.dp).background(Tokens.Colors.warn, CircleShape))
            }
            LazyRow(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = Tokens.Space.sm), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.sm)) {
                items(st.boards, key = { it.id }) { b ->
                    val on = b.id == st.active?.id
                    Box(Modifier.heightIn(min = 48.dp).pressable(onTap = { a.board(b.id) }), Alignment.Center) { // 48dp touch box, 40dp chip
                        Text(b.name, Modifier.clip(RoundedCornerShape(Tokens.Radius.md))
                            .background(if (on) parseColor(b.color, Deck.accent) else Deck.panel).padding(horizontal = 14.dp, vertical = 9.dp),
                            color = if (on) Deck.bg else Deck.text, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                    }
                }
            }
            val usb = via.contains("usb", true)
            Explain("Connected to $pc over ${if (usb) "USB" else "Bluetooth"}.") { open ->
                Box(Modifier.size(48.dp).semantics { contentDescription = "Connection: ${if (usb) "USB" else "Bluetooth"}, connected" }.pressable(onTap = open), Alignment.Center) {
                    Box(Modifier.size(36.dp).clip(RoundedCornerShape(Tokens.Radius.md)).background(Deck.panel), Alignment.Center) {
                        Ic(if (usb) R.drawable.ic_usb else R.drawable.ic_bluetooth, tint = Tokens.Colors.accentBright, size = 20.dp)
                        Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(7.dp).background(Tokens.Colors.success, CircleShape))
                    }
                }
            }
            IconBtn(R.drawable.ic_settings, "Settings", a.settings, ghost = true, size = 48.dp)
        }
        val b = st.active
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                st.boards.isEmpty() -> SkeletonGrid()
                b == null || b.sounds.isEmpty() -> EmptyBoard()
                else -> BoxWithConstraints(Modifier.fillMaxSize()) {
                    // Pads grow to fill the deck (capped); with many sounds fall back to 96dp pads that scroll.
                    val pad = Tokens.Space.lg; val gap = 10.dp
                    val fit = fitPads(b.sounds.size, (maxWidth - pad * 2).value, (maxHeight - Tokens.Space.sm * 2).value, gap.value)
                    LazyVerticalGrid(fit?.let { GridCells.FixedSize(it.second.dp) } ?: GridCells.Adaptive(96.dp), Modifier.fillMaxSize().riseInKey(b.id),
                        contentPadding = PaddingValues(start = pad, end = pad, top = Tokens.Space.sm, bottom = Tokens.Space.sm),
                        horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(gap, if (fit != null) Alignment.CenterVertically else Alignment.Top)) {
                        items(b.sounds, key = { it.id }) { Pad(it, st, a, b.id) }
                    }
                }
            }
        }
        BottomBar(st, a)
    }
}

@Composable private fun Modifier.riseInKey(key: Any): Modifier = key(key) { this.riseIn() }

@Composable private fun SkeletonGrid() {
    val t = infinite(1200, 0.5f, 1f, Tokens.Motion.easeInOut, reverse = true)
    LazyVerticalGrid(GridCells.Adaptive(96.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Tokens.Space.lg, end = Tokens.Space.lg, top = Tokens.Space.sm),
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
    Spacer(Modifier.height(Tokens.Space.xl)); Ic(R.drawable.ic_soundboard, tint = Deck.text, size = 40.dp)
}

@Composable
private fun Pad(s: Sound, st: DeckState, a: DeckActions, boardId: String) {
    val idx = (s.id.hashCode() and 0x7fffffff) % PadPalette.size
    val color = parseColor(s.color, PadPalette[idx])
    val img = st.images[s.id]
    val voice = st.voices.firstOrNull { it.soundId == s.id }
    val shape = RoundedCornerShape(14.dp)
    Box(Modifier.aspectRatio(1f).pressable(onDown = { a.press(s, boardId) }, onUp = { a.release(s.id) }).clip(shape)
        .background(Deck.panel).border(2.dp, color.copy(alpha = 0.55f), shape)) {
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

@Composable
private fun BottomBar(st: DeckState, a: DeckActions) {
    var last by remember { mutableFloatStateOf(1f) }
    val vol = if (st.muted) 0f else st.volume
    Row(Modifier.fillMaxWidth().padding(horizontal = Tokens.Space.lg).padding(top = Tokens.Space.md, bottom = Tokens.Space.sm).clip(RoundedCornerShape(Tokens.Radius.lg)).background(Deck.panel).padding(Tokens.Space.sm),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.sm)) {
        IconBtn(R.drawable.ic_stop_all, "Stop all", a.stopAll, size = 48.dp, tint = if (st.voices.isNotEmpty()) Deck.danger else Deck.dim)
        IconBtn(if (vol == 0f) R.drawable.ic_volume_muted else R.drawable.ic_volume, "Mute", { if (vol > 0f) { last = vol; a.volume(0f) } else a.volume(last) }, ghost = true, size = 48.dp, tint = Deck.text)
        VolumeTrack(vol, a.volume, Modifier.weight(1f).padding(end = Tokens.Space.md))
    }
}
