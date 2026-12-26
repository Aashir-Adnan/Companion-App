package app.companion.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.companion.R
import app.companion.ui.theme.Tokens
import kotlinx.coroutines.delay

private val Steps = listOf(R.drawable.ic_desktop, R.drawable.ic_soundboard, R.drawable.ic_pair, R.drawable.ic_lock, R.drawable.ic_camera)
private val StepTitle = listOf(R.string.guide_step_1, R.string.guide_step_2, R.string.guide_step_3, R.string.guide_step_4, R.string.guide_step_5)

/** Connected progress line between step nodes: nodes tick (check draws), lines fill by scaleX. */
@Composable
fun Stepper(done: List<Boolean>, current: Int, modifier: Modifier = Modifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    done.forEachIndexed { i, d ->
        if (i > 0) Box(Modifier.weight(1f).padding(horizontal = 4.dp).height(2.dp).clip(CircleShape).background(Deck.bezel)) {
            val f by androidx.compose.animation.core.animateFloatAsState(if (done[i - 1]) 1f else 0f, Motion.spec(rememberReducedMotion(), Tokens.Motion.DurMed), label = "seg")
            Box(Modifier.fillMaxSize().graphicsLayer { scaleX = f; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, .5f) }.background(Deck.ok))
        }
        val cur = i == current && !d
        val ring = infinite(1800, easing = Tokens.Motion.easeOut)
        val sd = stringResource(if (d) R.string.guide_step_done else if (cur) R.string.guide_step_current else R.string.guide_step_n, i + 1)
        Box(Modifier.size(28.dp).semantics { contentDescription = sd }
            .clip(CircleShape).background(if (d) Deck.ok else Deck.panel).then(if (cur) Modifier.border(2.dp, Deck.accent, CircleShape) else Modifier), Alignment.Center) {
            if (cur) Box(Modifier.fillMaxSize().graphicsLayer { scaleX = 1f + .6f * ring.value; scaleY = scaleX; alpha = .45f * (1f - ring.value) }.border(2.dp, Deck.hi, CircleShape))
            if (d) DrawnCheck(color = Face.Olive.ink, size = 16.dp) else Ic(Steps[i], tint = if (cur) Deck.hi else Deck.dim, size = 16.dp)
        }
    }
}

@Composable private fun PermTile(icon: Int, desc: String, granted: Boolean, onTap: () -> Unit) {
    val d = if (granted) stringResource(R.string.allowed_suffix, desc) else desc
    Box(Modifier.size(96.dp).semantics { contentDescription = d }.pressable(onTap = onTap).stone(Face.Marble, icon), Alignment.Center) {
        EngIc(icon, size = 36.dp)
        Box(Modifier.align(Alignment.BottomEnd).padding(6.dp).size(28.dp).clip(CircleShape).background(if (granted) Deck.ok else Deck.bezel), Alignment.Center) {
            if (granted) DrawnCheck(color = Face.Olive.ink, size = 18.dp) else Ic(R.drawable.ic_lock, tint = Deck.dim, size = 16.dp) }
    }
}

@Composable private fun ScanHero() {
    val t = infinite(1800, easing = Tokens.Motion.easeInOut, reverse = true)
    Box(Modifier.size(176.dp), Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) { drawBrackets(Deck.hi, size.width, 16.dp.toPx(), 40.dp.toPx(), 5.dp.toPx()) }
        Ic(R.drawable.ic_pair, tint = Deck.text, size = 72.dp)
        Box(Modifier.align(Alignment.TopCenter).padding(horizontal = 12.dp).fillMaxWidth().height(2.dp).graphicsLayer { translationY = t.value * 172.dp.toPx() }.background(Deck.hi, CircleShape))
    }
}

/**
 * First-run / replay walkthrough. Steps 1-3 are manual (the phone can't see them); step 4 ticks itself from the real permission
 * state and then advances; step 5 opens the scanner (the guide disappears once a pairing is saved). Skip is always there.
 */
@Composable
fun GuideScreen(btGranted: Boolean, camGranted: Boolean, onBt: () -> Unit, onCam: () -> Unit, onScan: () -> Unit, onSkip: () -> Unit) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    val permsOk = btGranted && camGranted
    LaunchedEffect(permsOk, step) { if (permsOk && step == 3) { delay(900); step = 4 } }
    val done = List(5) { i -> if (i == 3) permsOk && step >= 3 || step > 3 else i < step }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(52.dp).padding(start = Tokens.Space.lg, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Stepper(done, step, Modifier.weight(1f).padding(end = Tokens.Space.sm))
            IconBtn(R.drawable.ic_close, stringResource(R.string.skip_guide), onSkip, ghost = true, size = 48.dp)
        }
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = Tokens.Space.xl), Arrangement.Center, Alignment.CenterHorizontally) {
            key(step) {
                Column(Modifier.riseIn(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Tokens.Space.xl)) {
                    when (step) {
                        0 -> Orb(R.drawable.ic_desktop, tint = Deck.hi, ring = true, badge = R.drawable.ic_download)
                        1 -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.lg)) { Orb(R.drawable.ic_soundboard); DemoToggle() }
                        2 -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xl)) { Orb(R.drawable.ic_pair, tint = Deck.hi, ring = true); Chain(R.drawable.ic_desktop, R.drawable.ic_phone) } // side by side: landscape height
                        3 -> Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xl)) { PermTile(R.drawable.ic_bluetooth, stringResource(R.string.allow_bluetooth), btGranted, onBt); PermTile(R.drawable.ic_camera, stringResource(R.string.allow_camera), camGranted, onCam) }
                        else -> ScanHero()
                    }
                    Title(stringResource(StepTitle[step]))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = Tokens.Space.xl).padding(bottom = Tokens.Space.xl), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            if (step > 0) IconBtn(R.drawable.ic_arrow_right, stringResource(R.string.back), { step-- }, ghost = true, size = 48.dp, modifier = Modifier.graphicsLayer { scaleX = -1f }) else Spacer(Modifier.size(48.dp))
            when (step) {
                4 -> StoneButton(stringResource(R.string.open_scanner), onScan, face = Face.Bronze, icon = R.drawable.ic_camera)
                3 -> Box(Modifier.graphicsLayer { alpha = .45f }) { StoneButton(stringResource(R.string.next_waiting), {}, face = Face.Bronze) }
                else -> StoneButton(stringResource(R.string.next), { step++ }, face = Face.Bronze, icon = R.drawable.ic_arrow_right)
            }
        }
    }
}
