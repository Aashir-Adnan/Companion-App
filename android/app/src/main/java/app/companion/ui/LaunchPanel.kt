package app.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.companion.R
import app.companion.launch.ItemState
import app.companion.launch.LaunchState
import app.companion.scenery.GatewayCarousel
import app.companion.scenery.KitScene
import app.companion.scenery.SceneData
import app.companion.ui.theme.Tokens
import app.companion.ui.theme.Tokens.Greek as G
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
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

/** Status string for a gateway, or null for none. A failure's own text (from the PC) is shown instead when there is one. */
@StringRes fun launchStatus(s: ItemState?): Int? = when (s) {
    ItemState.Launching -> R.string.launch_starting
    ItemState.Launched -> R.string.launch_opened
    ItemState.AlreadyRunning -> R.string.launch_already
    ItemState.Failed -> R.string.launch_failed
    null -> null
}

/**
 * The launch page: the shared launcher scene with the gateway carousel on its focal terrace. Tap the centred gateway to
 * launch it, tap a neighbour to bring it to the centre, the ghost gateway at the end adds one. Hold the bronze seal to remove.
 * Taps send an id from the PC's catalog, nothing else. Labels are engraved on the gateway's own face (no bars behind text).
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
                        addContent = { EngIc(R.drawable.ic_plus, Face.Slate, size = 32.dp) }) { i ->
                        val l = st.launchers[i]
                        val s = st.progress[l.id]
                        val f = Face.Slate
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            if (s == ItemState.Launching) Spinner(Modifier.size(28.dp))
                            else EngIc(launchIcon(l.icon), f, size = 28.dp, ink = when (s) { ItemState.Failed -> G.terra; ItemState.Launched, ItemState.AlreadyRunning -> G.onOlive; else -> f.ink })
                            Engraved(l.name, f, Modifier.padding(horizontal = 4.dp), size = 11.sp)
                            val line = launchStatus(s)?.let { if (s == ItemState.Failed) st.errors[l.id] ?: stringResource(it) else stringResource(it) }
                            if (line != null) Engraved(line, f, Modifier.padding(horizontal = 4.dp), size = 9.sp, ink = if (s == ItemState.Failed) G.terra else f.ink)
                        }
                    }
                    if (cur != null) Row(Modifier.align(Alignment.BottomCenter), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.md), verticalAlignment = Alignment.CenterVertically) {
                        val earlier = stringResource(R.string.launch_earlier); val later = stringResource(R.string.launch_later)
                        Coin(R.drawable.ic_skip_back, Face.Marble, Modifier.size(48.dp).pressable(onTap = { a.move(cur.id, -1); scope.launch { list.animateScrollToItem((sel - 1).coerceAtLeast(0)) } }), 20.dp, earlier)
                        Seal(stringResource(R.string.launch_remove, cur.name)) { a.remove(cur.id) }
                        Coin(R.drawable.ic_skip_forward, Face.Marble, Modifier.size(48.dp).pressable(onTap = { a.move(cur.id, 1); scope.launch { list.animateScrollToItem((sel + 1).coerceAtMost(st.launchers.size - 1)) } }), 20.dp, later)
                    }
                }
            }
        }
        val opErr = st.lastOp?.takeIf { !it.ok }
        val note: String? = when {
            !connected -> stringResource(R.string.launch_pc_off)
            st.result?.code == "too-fast" -> stringResource(R.string.launch_wait)
            opErr != null -> opErr.error ?: stringResource(R.string.launch_didnt_work)
            st.launchers.isEmpty() -> stringResource(R.string.launch_empty)
            else -> null
        }
        if (note != null && !adding) Tabula(Modifier.align(Alignment.BottomCenter).padding(bottom = Tokens.Space.lg).riseIn().pressable(onTap = a.clearOp)) { Engraved(note, size = 12.sp, maxLines = 2) }
        if (adding) AddGateway(st, a) { adding = false; a.clearOp() }
    }
}

/** Bronze hold-to-confirm seal (remove). The fill is the shared hold progress; the icon is cast into the bronze. */
@Composable
private fun Seal(desc: String, onConfirm: () -> Unit) = Box(Modifier.size(48.dp), Alignment.Center) {
    Box(Modifier.fillMaxSize().clip(CircleShape).stone(Face.Bronze, 3, chipped = false))
    HoldButton(null, desc, onConfirm, bg = Color.Transparent)
    EngIc(R.drawable.ic_trash, Face.Bronze, size = 22.dp)
}

/** Offer list from the PC plus a link field on a stele. Tapping an offer sends its id; the field sends a link the PC validates. */
@Composable
private fun AddGateway(st: LaunchState, a: LaunchActions, close: () -> Unit) {
    var link by remember { mutableStateOf("") }
    val before = remember { st.launchers.size }
    LaunchedEffect(st.launchers.size) { if (st.launchers.size > before) close() } // the PC accepted: its new catalog arrived
    Box(Modifier.fillMaxSize().background(Color(0xAA000000)).pointerInput(Unit) { detectTapGestures { close() } }, Alignment.Center) {
        Stele(Modifier.widthIn(max = 420.dp).fillMaxHeight(.9f).pointerInput(Unit) { detectTapGestures {} }.riseIn()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Engraved(stringResource(R.string.launch_add_title), size = 16.sp, align = TextAlign.Start, modifier = Modifier.weight(1f))
                Coin(R.drawable.ic_close, Face.Bronze, Modifier.size(48.dp).pressable(onTap = close), 18.dp, stringResource(R.string.close))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.sm), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).heightIn(min = 48.dp).stone(Face.Slate, 5).padding(horizontal = 12.dp), Alignment.CenterStart) {
                    BasicTextField(link, { link = it }, Modifier.fillMaxWidth(), singleLine = true, cursorBrush = SolidColor(Face.Slate.ink),
                        textStyle = TextStyle(color = Face.Slate.ink, fontFamily = Fonts.Body, fontSize = 15.sp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                    if (link.isEmpty()) Prose(stringResource(R.string.launch_link_hint), color = Face.Slate.ink.copy(alpha = .6f), size = 13.sp, align = TextAlign.Start, maxLines = 1)
                }
                StoneButton(stringResource(R.string.launch_link_add), { a.addLink(link.trim()) }, face = Face.Bronze, icon = R.drawable.ic_check)
            }
            st.lastOp?.takeIf { !it.ok }?.let { Prose(it.error ?: stringResource(R.string.launch_didnt_work), color = G.terraDk, size = 13.sp) }
            val offers = st.offers
            if (offers == null) Prose(stringResource(R.string.launch_asking), size = 13.sp)
            else LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(Tokens.Space.xs)) {
                items(offers, key = { it.id }) { o ->
                    StoneButton(o.name, { a.add(o.id) }, Modifier.fillMaxWidth(), Face.Terra, launchIcon(o.icon))
                }
            }
        }
    }
}
