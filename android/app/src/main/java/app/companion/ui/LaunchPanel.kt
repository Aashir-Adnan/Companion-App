package app.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.companion.R
import app.companion.launch.ItemState
import app.companion.launch.LaunchState
import app.companion.ui.theme.Tokens
import kotlinx.coroutines.launch
import kotlin.math.abs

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

/** Slot in the carousel after the last entry is the "add" gateway. */
fun addSlot(st: LaunchState) = st.launchers.size

/**
 * Centre component of the launch page (scenery comes from the shared scene kit): a carousel of gateways, selected one in the centre.
 * Tap the centred gateway to launch it, tap a neighbour to bring it to the centre. The last slot adds a gateway; hold the bin to remove.
 */
@Composable
fun LaunchPanel(st: LaunchState, a: LaunchActions, connected: Boolean = true, modifier: Modifier = Modifier) {
    val slots = st.launchers.size + 1
    val pager = rememberPagerState { slots }
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    val busy = st.running != null || !connected
    val sel = st.launchers.getOrNull(pager.currentPage)
    Box(modifier) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val item = 112.dp
                HorizontalPager(pager, contentPadding = PaddingValues(horizontal = (maxWidth - item) / 2), pageSize = androidx.compose.foundation.pager.PageSize.Fixed(item), pageSpacing = Tokens.Space.md,
                    modifier = Modifier.fillMaxWidth()) { i ->
                    val l = st.launchers.getOrNull(i)
                    val centred = i == pager.currentPage
                    val dist = abs(pager.currentPage - i + pager.currentPageOffsetFraction).coerceAtMost(2f)
                    Column(Modifier.graphicsLayer { val k = 1f - .22f * dist; scaleX = k; scaleY = k; alpha = 1f - .3f * dist }.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        val s = l?.let { st.progress[it.id] }
                        Box(Modifier.size(item).clip(CircleShape).background(Deck.panel).semantics { contentDescription = l?.name ?: "Add a gateway" }
                            .clickable(enabled = connected) {
                                when {
                                    !centred -> scope.launch { pager.animateScrollToPage(i) }
                                    l == null -> { a.offers(); adding = true }
                                    !busy -> a.run(l.id)
                                }
                            }, Alignment.Center) {
                            when {
                                l == null -> Ic(R.drawable.ic_plus, tint = Tokens.Colors.accentBright, size = 40.dp)
                                s == ItemState.Launching -> Spinner(Modifier.size(40.dp))
                                else -> Ic(launchIcon(l.icon), size = 44.dp, tint = when (s) { ItemState.Failed -> Deck.danger; ItemState.Launched, ItemState.AlreadyRunning -> Tokens.Colors.success; else -> Tokens.Colors.accentBright })
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(Tokens.Space.md))
            Text(sel?.name ?: "Add", color = Deck.text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val line = when {
                !connected -> "PC not connected"
                sel != null && st.progress[sel.id] != null -> launchStatus(st.progress[sel.id], st.errors[sel.id])
                st.result?.code == "too-fast" -> "One moment…"
                sel == null -> "Add an app or a link"
                else -> "Tap to open"
            }
            Text(line, color = if (sel != null && st.progress[sel.id] == ItemState.Failed) Deck.danger else Deck.dim, fontSize = 12.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(Tokens.Space.sm))
            if (sel != null) Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.lg), verticalAlignment = Alignment.CenterVertically) {
                val i = pager.currentPage
                IconBtn(R.drawable.ic_skip_back, "Move earlier", { a.move(sel.id, -1); scope.launch { pager.animateScrollToPage((i - 1).coerceAtLeast(0)) } }, ghost = true, size = 48.dp)
                HoldButton(R.drawable.ic_trash, "Remove ${sel.name}", { a.remove(sel.id) })
                IconBtn(R.drawable.ic_skip_forward, "Move later", { a.move(sel.id, 1); scope.launch { pager.animateScrollToPage((i + 1).coerceAtMost(st.launchers.size - 1)) } }, ghost = true, size = 48.dp)
            }
            if (st.lastOp?.ok == false) Text(st.lastOp.error ?: "That didn't work", color = Deck.danger, fontSize = 12.sp, modifier = Modifier.clickable { a.clearOp() })
        }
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
