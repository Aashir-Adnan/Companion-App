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
import androidx.compose.ui.res.stringResource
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
@Composable private fun Stage.label() = stringResource(when (this) { Stage.Bluetooth -> R.string.stage_bluetooth; Stage.Permission -> R.string.stage_permission; Stage.Network -> R.string.stage_wifi; Stage.Computer -> R.string.stage_computer; Stage.SecureLink -> R.string.stage_secure_link; Stage.SoundDeck -> R.string.stage_sounddeck })
private fun Fix.icon() = when (this) { Fix.TurnOnBluetooth -> R.drawable.ic_power; Fix.GrantPermission -> R.drawable.ic_check; Fix.Retry -> R.drawable.ic_refresh; Fix.PairAgain -> R.drawable.ic_pair }
@Composable fun Fix.label() = stringResource(when (this) { Fix.TurnOnBluetooth -> R.string.fix_turn_on; Fix.GrantPermission -> R.string.fix_grant; Fix.Retry -> R.string.fix_retry; Fix.PairAgain -> R.string.fix_pair_again })

/** 1-2 plain sentences for the tap-to-explain popover. */
@Composable
fun explain(r: StageRow, pc: String): String = when (r.status) {
    StageStatus.Ok -> when (r.stage) { Stage.Bluetooth -> stringResource(R.string.ok_bluetooth); Stage.Permission -> stringResource(R.string.ok_permission); Stage.Network -> stringResource(R.string.ok_wifi, pc); Stage.Computer -> stringResource(R.string.ok_computer, pc); Stage.SecureLink -> stringResource(R.string.ok_secure_link); Stage.SoundDeck -> stringResource(R.string.ok_sounddeck) }
    StageStatus.Now -> when (r.stage) { Stage.Bluetooth -> stringResource(R.string.now_bluetooth); Stage.Permission -> stringResource(R.string.now_permission); Stage.Network -> stringResource(R.string.now_wifi, pc); Stage.Computer -> stringResource(R.string.now_computer, pc); Stage.SecureLink -> stringResource(R.string.now_secure_link); Stage.SoundDeck -> stringResource(R.string.now_sounddeck) }
    StageStatus.Dim -> stringResource(R.string.waiting_above)
    StageStatus.Bad -> (when (r.stage) {
        Stage.Bluetooth -> stringResource(R.string.bad_bluetooth)
        Stage.Permission -> stringResource(R.string.bad_permission)
        Stage.Network -> if (r.reason == "Not on Wi-Fi") stringResource(R.string.bad_not_on_wifi, pc) else stringResource(R.string.bad_wifi_not_found, pc)
        Stage.Computer -> if (r.reason?.contains("firewall") == true) stringResource(R.string.bad_firewall, pc) else stringResource(R.string.bad_computer, pc)
        Stage.SecureLink -> if (r.fix == Fix.PairAgain) stringResource(R.string.bad_pair_again) else stringResource(R.string.bad_handshake, pc)
        Stage.SoundDeck -> if (r.reason?.contains("External") == true) stringResource(R.string.bad_external) else stringResource(R.string.bad_sounddeck)
    } + (r.detail?.let { " ($it)" } ?: ""))
}

/** Tap [content] to show a persistent M3 rich tooltip (closes on outside tap) with [text] and an optional fix button. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Explain(text: String, fixIcon: Int? = null, fixDesc: String = "", onFix: () -> Unit = {}, content: @Composable (open: () -> Unit) -> Unit) {
    val state = rememberTooltipState(isPersistent = true)
    val scope = rememberCoroutineScope()
    TooltipBox(TooltipDefaults.rememberRichTooltipPositionProvider(), tooltip = {
        RichTooltip(colors = TooltipDefaults.richTooltipColors(containerColor = Tokens.Greek.paper, contentColor = Deck.text, actionContentColor = Deck.hi),
            action = fixIcon?.let { ic -> { StoneButton(fixDesc, { state.dismiss(); onFix() }, face = Face.Bronze, icon = ic) } }) { Prose(text, size = 15.sp, align = androidx.compose.ui.text.style.TextAlign.Start) }
    }, state = state) { content { scope.launch { state.show() } } }
}

@Composable
fun ChecklistScreen(pc: String, rows: List<StageRow>, onFix: (Fix) -> Unit, onSettings: () -> Unit, wifiNote: String? = null) {
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(52.dp).padding(start = Tokens.Space.lg, end = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.md)) {
                Engraved(pc, size = 18.sp)
                // Bluetooth path shown: say why Wi-Fi isn't carrying the link (it keeps being retried)
                wifiNote?.let { EngIc(R.drawable.ic_wifi_off, size = 18.dp, ink = Deck.dim); Prose(it, color = Deck.dim, size = 14.sp, maxLines = 1) }
            }
            IconBtn(R.drawable.ic_settings, stringResource(R.string.settings), onSettings, ghost = true, size = 48.dp)
        }
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = Tokens.Space.xl), Arrangement.spacedBy(RowGap, Alignment.CenterVertically)) {
            rows.forEachIndexed { i, r -> ChecklistRow(r, pc, last = i == rows.lastIndex, onFix) }
        }
    }
}

// Landscape: five 52dp rows + gaps fit the ~310dp left under the header.
private val RowH = 52.dp
private val RowGap = 8.dp

@Composable
private fun ChecklistRow(r: StageRow, pc: String, last: Boolean, onFix: (Fix) -> Unit) {
    val reduced = rememberReducedMotion()
    val line = remember { Animatable(0f) }
    LaunchedEffect(r.status) { val t = if (r.status == StageStatus.Ok) 1f else 0f; if (reduced) line.snapTo(t) else line.animateTo(t, tween(Tokens.Motion.DurMed, easing = Tokens.Motion.easeOut)) }
    val bad = r.status == StageStatus.Bad
    val tint = when (r.status) { StageStatus.Ok -> Deck.ok; StageStatus.Now -> Deck.hi; StageStatus.Bad -> Deck.danger; StageStatus.Dim -> Deck.dim }
    val pulse = infinite(1800, easing = Tokens.Motion.easeOut)
    val label = r.stage.label()
    val desc = when (r.status) { StageStatus.Ok -> stringResource(R.string.row_done, label); StageStatus.Now -> stringResource(R.string.row_now, label)
        StageStatus.Bad -> stringResource(R.string.row_bad, label, r.reason ?: ""); StageStatus.Dim -> stringResource(R.string.row_waiting, label) }
    Row(Modifier.fillMaxWidth().height(RowH).graphicsLayer { alpha = if (r.status == StageStatus.Dim) .35f else 1f }
        .drawBehind { if (!last) { val x = (RowH / 2).toPx(); val y0 = RowH.toPx(); val h = RowGap.toPx()
            drawLine(Deck.bezel, Offset(x, y0), Offset(x, y0 + h), 2.dp.toPx()); drawLine(Deck.ok, Offset(x, y0), Offset(x, y0 + h * line.value), 2.dp.toPx()) } },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.md)) {
        val fix = r.fix
        Explain(explain(r, pc), fix?.icon(), fix?.label() ?: "", { fix?.let(onFix) }) { open ->
            Box(Modifier.size(RowH).semantics { contentDescription = desc }.pressable(onTap = open), Alignment.Center) { // coin: olive done, terracotta failed, marble otherwise
                if (r.status == StageStatus.Now) Box(Modifier.fillMaxSize().graphicsLayer { scaleX = 1f + .6f * pulse.value; scaleY = scaleX; alpha = .45f * (1f - pulse.value) }.border(2.dp, tint, CircleShape))
                Coin(r.stage.icon(bad), when (r.status) { StageStatus.Ok -> Face.Olive; StageStatus.Bad -> Face.Terra; else -> Face.Marble }, Modifier.fillMaxSize())
            }
        }
        Column(Modifier.weight(1f)) {
            Engraved(label, Face.Marble, size = 14.sp, align = androidx.compose.ui.text.style.TextAlign.Start)
            if (bad) Prose(r.reason ?: "", color = Deck.danger, size = 14.sp, align = androidx.compose.ui.text.style.TextAlign.Start, maxLines = 1)
        }
        Box(Modifier.widthIn(min = 44.dp), Alignment.Center) {
            when (r.status) {
                StageStatus.Ok -> DrawnCheck(color = Deck.ok, size = 24.dp)
                StageStatus.Now -> Spinner(Modifier.size(22.dp))
                StageStatus.Bad -> r.fix?.let { StoneButton(it.label(), { onFix(it) }, face = Face.Bronze, icon = it.icon(), size = 13.sp) }
                StageStatus.Dim -> {}
            }
        }
    }
}
