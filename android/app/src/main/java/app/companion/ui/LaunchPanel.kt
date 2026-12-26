package app.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.companion.R
import app.companion.launch.ItemState
import app.companion.launch.LaunchState
import app.companion.scenery.GatewayCarousel
import app.companion.scenery.KitScene
import app.companion.scenery.SceneData
import app.companion.ui.theme.Tokens
import kotlinx.coroutines.launch

/** Everything the launch page can do. Each maps to a protocol message that carries ids or a link, never a path. */
class LaunchActions(
    val run: (String) -> Unit = {}, val dismiss: () -> Unit = {}, val offers: () -> Unit = {}, val add: (String) -> Unit = {},
    val addLink: (String) -> Unit = {}, val remove: (String) -> Unit = {}, val move: (String, Int) -> Unit = { _, _ -> }, val clearOp: () -> Unit = {},
)

/** Icon key from the PC catalog -> drawable. Unknown keys draw as a generic app. Only ever a lookup: nothing is executed from it. */
fun launchIcon(key: String): Int = when (key) {
    "spotify", "jam" -> R.drawable.ic_music
    "browser", "link" -> R.drawable.ic_link
    "discord" -> R.drawable.ic_soundboard
    "rocket" -> R.drawable.ic_play
    else -> R.drawable.ic_desktop
}

/** One short line for the status under a gateway. */
fun launchStatus(s: ItemState?, error: String?): String = when (s) {
    ItemState.Launching -> "Starting…"
    ItemState.Launched -> "Opened"
    ItemState.AlreadyRunning -> "Already open"
    ItemState.Failed -> error ?: "Couldn't start"
    null -> ""
}

/**
 * The launch page: the shared launcher scene with the gateway carousel on its focal terrace. Tap the centred gateway to
 * launch it, tap a neighbour to bring it to the centre, the ghost gateway at the end adds one. Hold the bin to remove.
 * Taps send an id from the PC's catalog, nothing else.
 */
@Composable
fun LaunchPage(st: LaunchState, a: LaunchActions, active: Boolean, connected: Boolean = true) {
    val list = rememberLazyListState()
    var sel by remember { mutableIntStateOf(0) }
    var adding by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val busy = st.running != null || !connected
    val cur = st.launchers.getOrNull(sel)
    Box(Modifier.fillMaxSize()) {
        KitScene(SceneData.launcher, active) { sc ->
            with(sc) {
                Box(Modifier.anchor("focal", minH = 236.dp)) {
                    GatewayCarousel(st.launchers.size, Modifier.fillMaxSize(), list, onSelect = { sel = it },
                        onActivate = { if (!busy) a.run(st.launchers[it].id) }, desc = { st.launchers[it].name }, key = { st.launchers[it].id },
                        onAdd = if (connected) ({ a.offers(); adding = true }) else null,
                        addContent = { Ic(R.drawable.ic_plus, tint = Deck.dim, size = 32.dp) }) { i ->
                        val l = st.launchers[i]
                        val s = st.progress[l.id]
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            if (s == ItemState.Launching) Spinner(Modifier.size(28.dp))
                            else Ic(launchIcon(l.icon), size = 28.dp, tint = when (s) { ItemState.Failed -> Deck.danger; ItemState.Launched, ItemState.AlreadyRunning -> Tokens.Colors.success; else -> Tokens.Colors.accentBright })
                            Text(l.name, color = Deck.text, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val line = launchStatus(s, st.errors[l.id])
                            if (line.isNotEmpty()) Text(line, color = if (s == ItemState.Failed) Deck.danger else Deck.dim, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (cur != null) Row(Modifier.align(Alignment.BottomCenter), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.md), verticalAlignment = Alignment.CenterVertically) {
                        IconBtn(R.drawable.ic_skip_back, "Move earlier", { a.move(cur.id, -1); scope.launch { list.animateScrollToItem((sel - 1).coerceAtLeast(0)) } }, ghost = true, size = 48.dp)
                        HoldButton(R.drawable.ic_trash, "Remove ${cur.name}", { a.remove(cur.id) })
                        IconBtn(R.drawable.ic_skip_forward, "Move later", { a.move(cur.id, 1); scope.launch { list.animateScrollToItem((sel + 1).coerceAtMost(st.launchers.size - 1)) } }, ghost = true, size = 48.dp)
                    }
                }
            }
        }
        val note = when {
            !connected -> "PC not connected"
            st.result?.code == "too-fast" -> "One moment…"
            st.lastOp?.ok == false -> st.lastOp.error ?: "That didn't work"
            st.launchers.isEmpty() -> "Add an app or a link"
            else -> null
        }
        if (note != null && !adding) Text(note, color = Deck.dim, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = Tokens.Space.lg).clickable { a.clearOp() })
        if (adding) AddGateway(st, a) { adding = false; a.clearOp() }
    }
}

/** Offer list from the PC plus a link field. Tapping an offer sends its id; the field sends a link the PC validates. */
@Composable
private fun AddGateway(st: LaunchState, a: LaunchActions, close: () -> Unit) {
    var link by remember { mutableStateOf("") }
    val before = remember { st.launchers.size }
    LaunchedEffect(st.launchers.size) { if (st.launchers.size > before) close() } // the PC accepted: its new catalog arrived
    Column(Modifier.fillMaxSize().background(Tokens.Colors.bg.copy(alpha = .94f)).padding(Tokens.Space.lg), verticalArrangement = Arrangement.spacedBy(Tokens.Space.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Add a gateway", color = Deck.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
            IconBtn(R.drawable.ic_close, "Close", close, ghost = true, size = 48.dp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.sm), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(link, { link = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("https:// link or Spotify Jam invite", fontSize = 12.sp) })
            IconBtn(R.drawable.ic_check, "Add link", { a.addLink(link.trim()) }, primary = true, size = 48.dp)
        }
        if (st.lastOp?.ok == false) Text(st.lastOp.error ?: "That didn't work", color = Deck.danger, fontSize = 12.sp)
        val offers = st.offers
        if (offers == null) Text("Asking the PC…", color = Deck.dim, fontSize = 12.sp)
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(Tokens.Space.xs)) {
            items(offers, key = { it.id }) { o ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(Tokens.Radius.md)).background(Deck.panel).clickable { a.add(o.id) }.padding(Tokens.Space.md), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.md)) {
                    Ic(launchIcon(o.icon), tint = Tokens.Colors.accentBright, size = 24.dp)
                    Text(o.name, color = Deck.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
