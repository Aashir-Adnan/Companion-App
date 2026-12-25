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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.companion.sounddeck.DeckState
import app.companion.sounddeck.Sound
import app.companion.sounddeck.SoundDeckModule

fun parseColor(s: String, fallback: Color = Deck.bezel): Color =
    runCatching { Color(android.graphics.Color.parseColor(s)) }.getOrDefault(fallback)

@Composable
fun DeckScreen(m: SoundDeckModule, onMenu: @Composable () -> Unit) {
    val st by m.state.collectAsState()
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(st.boards, key = { it.id }) { b ->
                    val on = b.id == st.activeBoard()?.id
                    Box(Modifier.pressable(onTap = { m.activateBoard(b.id) }).clip(RoundedCornerShape(12.dp))
                        .background(if (on) parseColor(b.color, Deck.accent) else Deck.panel).padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text(b.name, color = if (on) Deck.bg else Deck.text, maxLines = 1)
                    }
                }
            }
            onMenu()
        }
        Spacer(Modifier.height(12.dp))
        val b = st.active
        if (b == null || b.sounds.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { Text("No sounds on this board", color = Deck.dim) }
        else LazyVerticalGrid(GridCells.Adaptive(96.dp), Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(b.sounds, key = { it.id }) { Pad(it, st, m, b.id) }
        }
        Spacer(Modifier.height(12.dp))
        BottomBar(st, m)
    }
}

private fun DeckState.activeBoard() = active

@Composable
private fun Pad(s: Sound, st: DeckState, m: SoundDeckModule, boardId: String) {
    val color = parseColor(s.color)
    val img = st.images[s.id]
    Box(Modifier.aspectRatio(1f).pressable(onDown = { m.press(s.id, boardId) }, onUp = { m.release(s.id) })
        .clip(RoundedCornerShape(14.dp)).background(Deck.panel).border(2.dp, color.copy(alpha = 0.8f), RoundedCornerShape(14.dp))) {
        if (img != null) Image(img.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Box(Modifier.fillMaxSize().background(color.copy(alpha = 0.25f)))
        Text(s.title, Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color(0x99000000)).padding(6.dp),
            color = Deck.text, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
        val voices = st.voices.filter { it.soundId == s.id }
        if (voices.isNotEmpty()) {
            val progress = rememberProgress(voices.first().localStart, voices.first().durationMs, voices.first().loop)
            // transform-only progress strip
            Box(Modifier.align(Alignment.TopStart).fillMaxWidth().height(5.dp)
                .graphicsLayer { scaleX = progress(); transformOrigin = TransformOrigin(0f, 0f) }.background(Deck.accent))
        }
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
private fun BottomBar(st: DeckState, m: SoundDeckModule) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Deck.panel).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.pressable(onTap = { m.stopAll() }).clip(RoundedCornerShape(12.dp)).background(Deck.danger).padding(horizontal = 16.dp, vertical = 12.dp)) { Text("Stop all", color = Color.White) }
        Spacer(Modifier.width(12.dp))
        var local by remember { mutableStateOf<Float?>(null) }
        var lastSent by remember { mutableLongStateOf(0L) }
        Slider(local ?: st.volume, { v -> local = v; val t = System.currentTimeMillis(); if (t - lastSent > 60) { lastSent = t; m.setVolume(v) } },
            Modifier.weight(1f), onValueChangeFinished = { local?.let(m::setVolume); local = null })
    }
}
