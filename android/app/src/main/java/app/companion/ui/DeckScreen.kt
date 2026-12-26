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
import app.companion.scenery.*
import app.companion.ui.theme.Tokens

/** Pad glazes: terracotta, black-figure, olive, marble. A sound's desktop colour picks its glaze, so same colour = same glaze. */
private val Glazes = listOf(Face.Terra, Face.Figure, Face.Olive, Face.Marble)

fun parseColor(s: String, fallback: Color = Deck.bezel): Color =
    runCatching { Color(android.graphics.Color.parseColor(s)) }.getOrDefault(fallback)

class DeckActions(val press: (Sound, String) -> Unit = { _, _ -> }, val release: (String) -> Unit = {}, val board: (String) -> Unit = {}) {
    constructor(m: SoundDeckModule) : this({ s, b -> m.press(s.id, b) }, m::release, m::activateBoard)
}

/** Soundboard page: an amphitheatre in the ruins. The pads fill the stone tablet (kit anchor "focal"); boards switch from chips on top. */
@Composable
fun ClubPage(st: DeckState, a: DeckActions, active: Boolean) {
    KitScene(SceneData.soundboard, active, overlay = { sc ->
        with(sc) { Box(Modifier.anchor("focal")) { PadArea(st, a) } }
        if (st.boards.size > 1) BoardChips(st, a, Modifier.align(Alignment.TopStart).statusBarsPadding().padding(top = 6.dp))
    })
}

@Composable
private fun BoardChips(st: DeckState, a: DeckActions, modifier: Modifier) =
    LazyRow(modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = Tokens.Space.md), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.sm)) { // left-aligned: the update banner sits top-right
        items(st.boards, key = { it.id }) { b ->
            val on = b.id == st.active?.id
            Box(Modifier.heightIn(min = 48.dp).pressable(onTap = { a.board(b.id) }), Alignment.Center) { // 48dp touch box, marble tab; the active one has an olive underline
                Box(Modifier.graphicsLayer { alpha = if (on) 1f else .82f }.stone(Face.Marble, b.id.hashCode())) {
                    Engraved(b.name, Face.Marble, Modifier.padding(horizontal = 14.dp, vertical = 9.dp), size = 13.sp)
                    if (on) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp).background(Deck.ok))
                }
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
        items(12) { Box(Modifier.aspectRatio(1f).graphicsLayer { alpha = t.value * .6f }.stone(Face.Terra, it, weathered = false)) }
    }
}

@Composable private fun EmptyBoard() = Column(Modifier.fillMaxSize().riseIn(), Arrangement.Center, Alignment.CenterHorizontally) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (r in 0..1) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { for (c in 0..2) {
            val lit = r == 1 && c == 1
            Box(Modifier.size(56.dp).graphicsLayer { alpha = if (lit) 1f else .3f }.stone(Face.Terra, r * 3 + c), Alignment.Center) { if (lit) EngIc(R.drawable.ic_plus, Face.Terra, size = 26.dp) } } }
    }
    Spacer(Modifier.height(Tokens.Space.md)); Engraved(androidx.compose.ui.res.stringResource(R.string.board_empty), Face.Slate, size = 14.sp)
}

@Composable
private fun Pad(s: Sound, st: DeckState, a: DeckActions, boardId: String) {
    val face = Glazes[((s.color.ifBlank { s.id }).hashCode() and 0x7fffffff) % Glazes.size]
    val img = st.images[s.id]
    val voice = st.voices.firstOrNull { it.soundId == s.id }
    Box(Modifier.aspectRatio(1f).pressable(onDown = { a.press(s, boardId) }, onUp = { a.release(s.id) }).stone(face, s.id.hashCode())) { // glazed tile, the title engraved into it (no text bar)
        if (img != null) Image(img.asImageBitmap(), null, Modifier.fillMaxSize().padding(bottom = 24.dp), contentScale = ContentScale.Crop)
        if (voice != null) {
            val glow = infinite(900, .25f, .8f, Tokens.Motion.easeInOut, reverse = true)
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = glow.value }.border(3.dp, Tokens.Greek.flame, ChipShape))
            val progress = rememberProgress(voice.localStart, voice.durationMs, voice.loop)
            Box(Modifier.align(Alignment.TopStart).fillMaxWidth().height(5.dp).graphicsLayer { scaleX = progress(); transformOrigin = TransformOrigin(0f, 0f) }.background(Tokens.Greek.flame))
            if (voice.loop) EngIc(R.drawable.ic_refresh, face, Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 6.dp), 14.dp)
        }
        Engraved(s.title, face, Modifier.align(if (img != null) Alignment.BottomCenter else Alignment.Center).fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), size = 11.sp) // one line: a long single word would split mid-word on two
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
