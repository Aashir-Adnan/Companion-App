package app.companion.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.companion.R
import app.companion.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val Gap = Tokens.Space.xl

@Composable
fun Title(text: String, modifier: Modifier = Modifier) = Text(text, modifier, color = Deck.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
@Composable
fun Sub(text: String) = Text(text, color = Deck.dim, fontSize = 14.sp, textAlign = TextAlign.Center)

/** Logo mark (adaptive-icon foreground, drawn on the app background). */
@Composable
fun Logo(size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) = Ic(R.drawable.ic_launcher_foreground, modifier, Color.Unspecified, size)

/** Shared frame: optional gear top-right, centered hero + title/sub + icon actions. */
@Composable
fun StatusScreen(title: String, sub: String? = null, onSettings: (() -> Unit)? = null, hero: @Composable () -> Unit, actions: @Composable RowScope.() -> Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(52.dp).padding(end = 8.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            if (onSettings != null) IconBtn(R.drawable.ic_settings, "Settings", onSettings, ghost = true, size = 48.dp)
        }
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = Gap), Arrangement.Center, Alignment.CenterHorizontally) {
            hero()
            Spacer(Modifier.height(Gap))
            Column(Modifier.riseIn(1), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) { Title(title); sub?.let { Sub(it) } }
            Spacer(Modifier.height(Gap))
            Row(Modifier.riseIn(2), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.lg), verticalAlignment = Alignment.CenterVertically, content = actions)
            Spacer(Modifier.height(52.dp))
        }
    }
}

@Composable fun SdDisabledScreen(onRetry: () -> Unit, onSettings: () -> Unit) = StatusScreen("Turn on External control", "SoundDeck › Settings", onSettings,
    hero = { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.lg)) {
        Orb(R.drawable.ic_soundboard); DemoToggle() } },
    actions = { IconBtn(R.drawable.ic_refresh, "Check again", onRetry, primary = true) })

/** Looping illustration of the switch flipping on (static when reduced motion). */
@Composable private fun DemoToggle() {
    val t = infinite(3000, easing = Tokens.Motion.easeInOut)
    val on = remember { derivedStateOf { t.value in 0.35f..0.9f } }
    Toggle(on.value, {}, "External control")
}

@Composable fun SdDownScreen(onRetry: () -> Unit, onSettings: () -> Unit) = StatusScreen("SoundDeck isn't running", null, onSettings,
    hero = { Orb(R.drawable.ic_soundboard, ring = true, badge = R.drawable.ic_power) },
    actions = { IconBtn(R.drawable.ic_refresh, "Check again", onRetry) })

@Composable fun UnreachableScreen(pc: String, usbTried: Boolean, onRetry: () -> Unit, onSettings: () -> Unit, onRepair: (() -> Unit)? = null, detail: String? = null) = StatusScreen(if (onRepair != null) "$pc forgot this phone" else "Can't reach $pc", null, onSettings,
    hero = { Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Tokens.Space.lg)) {
        var show by remember { mutableStateOf(false) }
        val clip = androidx.compose.ui.platform.LocalClipboardManager.current
        Box(Modifier.pointerInput(detail) { detectTapGestures { show = !show } }) { Chain(R.drawable.ic_phone, R.drawable.ic_desktop, cut = true) } // tap the icon: reveal the real reason
        Transports(if (usbTried) TxState.Bad else TxState.Idle, TxState.Bad)
        if (show && detail != null) Text(detail, Modifier.pointerInput(detail) { detectTapGestures { clip.setText(androidx.compose.ui.text.AnnotatedString(detail)) } }, color = Tokens.Colors.warn, fontSize = 13.sp, textAlign = TextAlign.Center) } },
    actions = { IconBtn(R.drawable.ic_refresh, "Retry", onRetry, primary = onRepair == null); onRepair?.let { IconBtn(R.drawable.ic_pair, "Pair again", it, primary = true) } })

@Composable fun BtOffScreen(onEnable: () -> Unit, onSettings: () -> Unit) = StatusScreen("Bluetooth is off", null, onSettings,
    hero = { Orb(R.drawable.ic_bluetooth_off, tint = Tokens.Colors.warn) }, actions = { IconBtn(R.drawable.ic_power, "Turn on Bluetooth", onEnable, primary = true) })

@Composable fun BtPermScreen(onAllow: () -> Unit, onAppSettings: () -> Unit, onSettings: () -> Unit) = StatusScreen("Allow Nearby devices", null, onSettings,
    hero = { Orb(R.drawable.ic_bluetooth, tint = Tokens.Colors.warn, badge = R.drawable.ic_lock) },
    actions = { IconBtn(R.drawable.ic_check, "Allow", onAllow, primary = true); IconBtn(R.drawable.ic_settings, "App settings", onAppSettings) })

@Composable fun CameraPermScreen(onAllow: () -> Unit, onAppSettings: () -> Unit) = StatusScreen("Camera access needed",
    hero = { Orb(R.drawable.ic_camera, tint = Tokens.Colors.warn, badge = R.drawable.ic_lock) },
    actions = { IconBtn(R.drawable.ic_check, "Allow", onAllow, primary = true); IconBtn(R.drawable.ic_settings, "App settings", onAppSettings) })

@Composable fun ConnectingScreen(pc: String, via: String, onSettings: () -> Unit) = StatusScreen(pc, null, onSettings,
    hero = { Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Tokens.Space.lg)) {
        Orb(0, tint = Tokens.Colors.accentBright, ring = true) { Logo(88.dp) }
        Chain(R.drawable.ic_phone, R.drawable.ic_desktop)
        Transports(if (via.contains("USB", true)) TxState.Live else TxState.Idle, if (via.contains("Bluetooth", true)) TxState.Live else TxState.Idle) } },
    actions = {})

/** The single hero effect: check draws, ring bursts once, then the orb fades. Drawn OVER the live deck and takes no input. */
@Composable fun ConnectedFlash() {
    val reduced = rememberReducedMotion()
    val b = remember { Animatable(0f) }
    LaunchedEffect(Unit) { if (!reduced) b.animateTo(1f, tween(900, easing = Tokens.Motion.easeOut)) }
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Box(Modifier.size(120.dp).graphicsLayer { scaleX = 0.6f + 1.4f * b.value; scaleY = scaleX; alpha = 0.7f * (1f - b.value) }.background(Tokens.Colors.success, CircleShape))
        Box(Modifier.size(120.dp).graphicsLayer { alpha = if (reduced) 1f else ((1f - b.value) / .35f).coerceIn(0f, 1f) }.clip(CircleShape).background(Tokens.Colors.success), Alignment.Center) { DrawnCheck(size = 56.dp) }
    }
}

@Composable fun PairingWaitScreen(pc: String, onCancel: () -> Unit) = StatusScreen(pc,
    hero = { Box(Modifier.size(136.dp), Alignment.Center) { Orb(R.drawable.ic_link, tint = Tokens.Colors.accentBright); Spinner(Modifier.size(136.dp)) } },
    actions = { IconBtn(R.drawable.ic_close, "Cancel", onCancel) })

/** Not paired: big logo, one primary scan button. Long-press the logo for the dev (TCP) connect dialog. */
@Composable fun NotPairedScreen(onScan: () -> Unit, onDev: () -> Unit, error: String? = null) = StatusScreen("Pair your PC", error,
    hero = { Box(Modifier.riseIn(0).pointerLong(onDev)) { Logo(144.dp) } },
    actions = { IconBtn(R.drawable.ic_pair, "Scan code", onScan, primary = true, size = 72.dp) })

private fun Modifier.pointerLong(f: () -> Unit) = pointerInput(Unit) { detectTapGestures(onLongPress = { f() }) }

@OptIn(ExperimentalFoundationApi::class)
@Composable fun OnboardingScreen(onDone: () -> Unit) {
    val pager = rememberPagerState { 3 }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(52.dp).padding(end = 8.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) { IconBtn(R.drawable.ic_close, "Skip", onDone, ghost = true, size = 48.dp) }
        HorizontalPager(pager, Modifier.weight(1f)) { p ->
            Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
                when (p) {
                    0 -> { Logo(144.dp); Spacer(Modifier.height(Gap)); Chain(R.drawable.ic_phone, R.drawable.ic_desktop) }
                    1 -> { Orb(R.drawable.ic_pair, tint = Tokens.Colors.accentBright, ring = true); Spacer(Modifier.height(Gap))
                        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.lg)) { Ic(R.drawable.ic_desktop, tint = Deck.text); Ic(R.drawable.ic_arrow_right, tint = Deck.text); Ic(R.drawable.ic_camera, tint = Deck.text) } }
                    else -> { MiniGrid(); Spacer(Modifier.height(Gap)); Ic(R.drawable.ic_play, tint = Deck.text) }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = Gap).padding(bottom = Gap), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.sm)) {
                repeat(3) { i -> val on = pager.currentPage == i
                    Box(Modifier.size(8.dp).graphicsLayer { val s = if (on) 1.5f else 1f; scaleX = s; scaleY = s }.background(if (on) Deck.accent else Deck.bezel, CircleShape)) }
            }
            IconBtn(if (pager.currentPage == 2) R.drawable.ic_check else R.drawable.ic_arrow_right, if (pager.currentPage == 2) "Done" else "Next",
                { if (pager.currentPage == 2) onDone() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }, primary = true)
        }
    }
}

@Composable private fun MiniGrid() = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    repeat(3) { r -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { repeat(3) { c ->
        val lit = r == 1 && c == 1
        Box(Modifier.size(56.dp).clip(RoundedCornerShape(Tokens.Radius.md)).background(if (lit) Deck.accent.copy(alpha = .25f) else Deck.panel)
            .border(2.dp, if (lit) Deck.accent else Deck.bezel, RoundedCornerShape(Tokens.Radius.md))) } } }
}

@Composable fun UpdateBanner(version: String, onInstall: () -> Unit, onLater: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().riseIn().clip(RoundedCornerShape(Tokens.Radius.lg)).background(Deck.bezel).padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(Deck.accent.copy(alpha = .25f)), Alignment.Center) { Ic(R.drawable.ic_download, tint = Tokens.Colors.accentBright) }
        Text(version, Modifier.weight(1f), color = Deck.text, fontWeight = FontWeight.SemiBold)
        IconBtn(R.drawable.ic_download, "Update", onInstall, primary = true, size = 48.dp)
        IconBtn(R.drawable.ic_close, "Later", onLater, ghost = true, size = 48.dp)
    }
}

/** Modal over the deck: scrim fades, card rises. Download shows a scaleX bar until the system installer takes over. */
@Composable fun UpdateDialog(version: String, onInstall: () -> Unit, onLater: () -> Unit) {
    var busy by remember { mutableStateOf(false) }
    val bar = infinite(1200, easing = Tokens.Motion.easeInOut)
    Box(Modifier.fillMaxSize().background(Color(0xAA000000)).pointerInputConsume(), Alignment.Center) {
        Column(Modifier.width(290.dp).riseIn().clip(RoundedCornerShape(Tokens.Radius.lg)).background(Deck.panel).padding(Gap), Arrangement.spacedBy(Tokens.Space.lg), Alignment.CenterHorizontally) {
            Logo(80.dp); Title(version)
            if (!busy) Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.lg)) {
                IconBtn(R.drawable.ic_close, "Later", onLater); IconBtn(R.drawable.ic_download, "Update", { busy = true; onInstall() }, primary = true)
            } else Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Deck.bezel)) { // install starts at once; an honest "working" sweep, not fake progress
                Box(Modifier.width(96.dp).fillMaxHeight().graphicsLayer { translationX = (bar.value * 1.4f - 0.4f) * 242.dp.toPx() }.background(Deck.accent))
            }
        }
    }
}
private fun Modifier.pointerInputConsume() = pointerInput(Unit) { detectTapGestures {} }

@Composable fun SettingsScreen(pc: String?, via: String?, keepAwake: Boolean, version: String, onKeep: (Boolean) -> Unit, onBack: () -> Unit, onForget: () -> Unit, onPair: () -> Unit) {
    var gone by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf(false) }
    LaunchedEffect(hint) { if (hint) { delay(2500); hint = false } }
    val reduced = rememberReducedMotion()
    val a = remember { Animatable(1f) }
    LaunchedEffect(gone) { if (gone) { if (!reduced) a.animateTo(0f, tween(Tokens.Motion.DurMed, easing = Tokens.Motion.easeOut)); onForget() } }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().riseIn()) {
        Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            IconBtn(R.drawable.ic_arrow_right, "Back", onBack, ghost = true, size = 48.dp, modifier = Modifier.graphicsLayer { scaleX = -1f })
            IconBtn(R.drawable.ic_pair, "Pair a computer", onPair, ghost = true, size = 48.dp)
        }
        Column(Modifier.padding(horizontal = Tokens.Space.lg), verticalArrangement = Arrangement.spacedBy(Tokens.Space.sm)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(Tokens.Radius.md)).background(Deck.panel).padding(Tokens.Space.md), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Ic(R.drawable.ic_eye, tint = Deck.dim); Spacer(Modifier.weight(1f)); Toggle(keepAwake, onKeep, "Keep screen on")
            }
            Spacer(Modifier.height(Tokens.Space.sm))
            if (pc != null) Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).graphicsLayer { alpha = a.value; translationX = -(1f - a.value) * 24.dp.toPx() }
                .clip(RoundedCornerShape(Tokens.Radius.md)).background(Deck.panel).padding(Tokens.Space.md), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Ic(R.drawable.ic_desktop, tint = Deck.dim); Text(pc, Modifier.weight(1f), color = Deck.text, fontWeight = FontWeight.Medium)
                Box(Modifier.size(32.dp).clip(RoundedCornerShape(Tokens.Radius.sm)).background(Deck.bezel), Alignment.Center) {
                    Ic(if (via?.contains("USB", true) == true) R.drawable.ic_usb else R.drawable.ic_bluetooth, tint = Tokens.Colors.accentBright, size = 20.dp) }
                HoldButton(R.drawable.ic_trash, "Forget", { gone = true }, onTap = { hint = true })
            }
            if (hint) Text("Hold the bin to forget this computer", color = Deck.dim, modifier = Modifier.padding(start = 4.dp))
            if (pc == null) Box(Modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(Tokens.Radius.md)).background(Deck.panel).pressable(onTap = onPair), Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) { Ic(R.drawable.ic_desktop, tint = Deck.dim, size = 40.dp); Ic(R.drawable.ic_plus, tint = Deck.dim) } }
        }
        Spacer(Modifier.weight(1f))
        Row(Modifier.fillMaxWidth().padding(Tokens.Space.lg), Arrangement.Center, Alignment.CenterVertically) { Text("v$version", color = Deck.dim) }
    }
}
