package app.companion.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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

/** Looping illustration of the switch flipping on (static when reduced motion). */
@Composable fun DemoToggle() {
    val t = infinite(3000, easing = Tokens.Motion.easeInOut)
    val on = remember { derivedStateOf { t.value in 0.35f..0.9f } }
    Toggle(on.value, {}, "External control")
}

@Composable fun CameraPermScreen(onAllow: () -> Unit, onAppSettings: () -> Unit) = StatusScreen("Camera access needed",
    hero = { Orb(R.drawable.ic_camera, tint = Tokens.Colors.warn, badge = R.drawable.ic_lock) },
    actions = { IconBtn(R.drawable.ic_check, "Allow", onAllow, primary = true); IconBtn(R.drawable.ic_settings, "App settings", onAppSettings) })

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

@Composable fun UpdateBanner(version: String, onInstall: () -> Unit, onLater: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.widthIn(max = 400.dp).fillMaxWidth().riseIn().clip(RoundedCornerShape(Tokens.Radius.lg)).background(Deck.bezel).padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 8.dp),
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

