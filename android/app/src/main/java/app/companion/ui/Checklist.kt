package app.companion.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.companion.*
import app.companion.R
import app.companion.ui.theme.Tokens
import kotlinx.coroutines.launch

private fun Stage.icon(bad: Boolean) = when (this) {
    Stage.Bluetooth -> if (bad) R.drawable.ic_bluetooth_off else R.drawable.ic_bluetooth
    Stage.Permission -> R.drawable.ic_lock
    Stage.Network -> if (bad) R.drawable.ic_wifi_off else R.drawable.ic_wifi
    Stage.Computer -> R.drawable.ic_desktop
    Stage.SecureLink -> R.drawable.ic_link
    Stage.SoundDeck -> R.drawable.ic_soundboard
}
private fun Stage.label() = when (this) { Stage.Bluetooth -> "Bluetooth"; Stage.Permission -> "Permission"; Stage.Network -> "Wi-Fi"; Stage.Computer -> "Computer"; Stage.SecureLink -> "Secure link"; Stage.SoundDeck -> "SoundDeck" }
private fun Fix.icon() = when (this) { Fix.TurnOnBluetooth -> R.drawable.ic_power; Fix.GrantPermission -> R.drawable.ic_check; Fix.Retry -> R.drawable.ic_refresh; Fix.PairAgain -> R.drawable.ic_pair }
fun Fix.label() = when (this) { Fix.TurnOnBluetooth -> "Turn on"; Fix.GrantPermission -> "Grant"; Fix.Retry -> "Retry"; Fix.PairAgain -> "Pair again" }

/** 1-2 plain sentences for the tap-to-explain popover. */
fun explain(r: StageRow, pc: String): String = when (r.status) {
    StageStatus.Ok -> when (r.stage) { Stage.Bluetooth -> "Bluetooth is on."; Stage.Permission -> "Kön may find nearby devices."; Stage.Network -> "Found $pc on Wi-Fi."; Stage.Computer -> "Found $pc."; Stage.SecureLink -> "Secure link established."; Stage.SoundDeck -> "SoundDeck is ready." }
    StageStatus.Now -> when (r.stage) { Stage.Bluetooth -> "Checking Bluetooth…"; Stage.Permission -> "Checking permission…"; Stage.Network -> "Looking for $pc on Wi-Fi…"; Stage.Computer -> "Looking for $pc…"; Stage.SecureLink -> "Verifying the secure link…"; Stage.SoundDeck -> "Waiting for SoundDeck…" }
    StageStatus.Dim -> "Waiting for the steps above."
    StageStatus.Bad -> (when (r.stage) {
        Stage.Bluetooth -> "Bluetooth is off, so your phone can't reach the PC."
        Stage.Permission -> "Kön isn't allowed to use nearby devices. Allow it to connect."
        Stage.Network -> if (r.reason == "Not on Wi-Fi") "Your phone isn't on Wi-Fi. Join the same network as $pc, or stay in Bluetooth range."
            else "$pc isn't visible on this Wi-Fi. Is Kön open on it, and are both on the same network?"
        Stage.Computer -> if (r.reason?.contains("firewall") == true) "$pc's firewall blocks Kön on this network. Open Kön on the PC and allow it there."
            else "$pc isn't answering. Is Kön open on it and in range?"
        Stage.SecureLink -> if (r.fix == Fix.PairAgain) "The saved pairing no longer matches this PC. Pair again." else "The secure handshake with $pc failed. Try again."
        Stage.SoundDeck -> if (r.reason?.contains("External") == true) "External control is off. Turn it on in SoundDeck › Settings." else "SoundDeck isn't running on your PC. Start it and this continues by itself."
    } + (r.detail?.let { " ($it)" } ?: ""))
}

/** Tap [content] to show a persistent M3 rich tooltip (closes on outside tap) with [text] and an optional fix button. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Explain(text: String, fixIcon: Int? = null, fixDesc: String = "", onFix: () -> Unit = {}, content: @Composable (open: () -> Unit) -> Unit) {
    val state = rememberTooltipState(isPersistent = true)
    val scope = rememberCoroutineScope()
    TooltipBox(TooltipDefaults.rememberRichTooltipPositionProvider(), tooltip = {
        RichTooltip(colors = TooltipDefaults.richTooltipColors(containerColor = Deck.bezel, contentColor = Deck.text, actionContentColor = Deck.accent),
            action = fixIcon?.let { ic -> { IconBtn(ic, fixDesc, { state.dismiss(); onFix() }, primary = true, size = 44.dp) } }) { Text(text, fontSize = 13.sp, color = Deck.text) }
    }, state = state) { content { scope.launch { state.show() } } }
}

@Composable
fun ChecklistScreen(pc: String, rows: List<StageRow>, onFix: (Fix) -> Unit, onSettings: () -> Unit, wifiNote: String? = null) {
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(52.dp).padding(start = Tokens.Space.lg, end = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.md)) {
                Text(pc, color = Deck.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                // Bluetooth path shown: say why Wi-Fi isn't carrying the link (it keeps being retried)
                wifiNote?.let { Ic(R.drawable.ic_wifi_off, tint = Deck.dim, size = 18.dp); Text(it, color = Deck.dim, fontSize = 13.sp, maxLines = 1) }
            }
            IconBtn(R.drawable.ic_settings, "Settings", onSettings, ghost = true, size = 48.dp)
        }
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = Tokens.Space.xl), Arrangement.spacedBy(24.dp, Alignment.CenterVertically)) {
            rows.forEachIndexed { i, r -> ChecklistRow(r, pc, last = i == rows.lastIndex, onFix) }
        }
    }
}

@Composable
private fun ChecklistRow(r: StageRow, pc: String, last: Boolean, onFix: (Fix) -> Unit) {
    val reduced = rememberReducedMotion()
    val line = remember { Animatable(0f) }
    LaunchedEffect(r.status) { val t = if (r.status == StageStatus.Ok) 1f else 0f; if (reduced) line.snapTo(t) else line.animateTo(t, tween(Tokens.Motion.DurMed, easing = Tokens.Motion.easeOut)) }
    val bad = r.status == StageStatus.Bad
    val tint = when (r.status) { StageStatus.Ok -> Tokens.Colors.success; StageStatus.Now -> Tokens.Colors.accentBright; StageStatus.Bad -> Tokens.Colors.error; StageStatus.Dim -> Deck.dim }
    val pulse = infinite(1800, easing = Tokens.Motion.easeOut)
    val desc = "${r.stage.label()}: " + when (r.status) { StageStatus.Ok -> "done"; StageStatus.Now -> "in progress"; StageStatus.Bad -> "failed, ${r.reason}"; StageStatus.Dim -> "waiting" }
    Row(Modifier.fillMaxWidth().height(56.dp).graphicsLayer { alpha = if (r.status == StageStatus.Dim) .35f else 1f }
        .drawBehind { if (!last) { val x = 28.dp.toPx(); val y0 = 56.dp.toPx(); val h = 24.dp.toPx()
            drawLine(Deck.bezel, Offset(x, y0), Offset(x, y0 + h), 2.dp.toPx()); drawLine(Tokens.Colors.accent, Offset(x, y0), Offset(x, y0 + h * line.value), 2.dp.toPx()) } },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.md)) {
        val fix = r.fix
        Explain(explain(r, pc), fix?.icon(), fix?.label() ?: "", { fix?.let(onFix) }) { open ->
            Box(Modifier.size(56.dp).semantics { contentDescription = desc }.pressable(onTap = open).clip(CircleShape).background(Deck.panel)
                .then(if (bad) Modifier.border(2.dp, tint, CircleShape) else Modifier), Alignment.Center) {
                if (r.status == StageStatus.Now) Box(Modifier.fillMaxSize().graphicsLayer { scaleX = 1f + .6f * pulse.value; scaleY = scaleX; alpha = .45f * (1f - pulse.value) }.border(2.dp, tint, CircleShape))
                Ic(r.stage.icon(bad), tint = tint)
            }
        }
        Box(Modifier.weight(1f)) { if (bad) Text(r.reason ?: "", color = Tokens.Colors.error, fontSize = 13.sp, lineHeight = 17.sp) }
        Box(Modifier.widthIn(min = 44.dp), Alignment.Center) {
            when (r.status) {
                StageStatus.Ok -> DrawnCheck(color = Tokens.Colors.success, size = 24.dp)
                StageStatus.Now -> Spinner(Modifier.size(22.dp))
                StageStatus.Bad -> r.fix?.let { IconBtn(it.icon(), it.label(), { onFix(it) }, primary = true, size = 44.dp) }
                StageStatus.Dim -> {}
            }
        }
    }
}
