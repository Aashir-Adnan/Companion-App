package app.companion.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.companion.R
import app.companion.claude.*
import app.companion.scenery.BubbleShape
import app.companion.scenery.ClaudeArt
import app.companion.scenery.KitScene
import app.companion.scenery.rememberSceneClock
import app.companion.scenery.SceneData
import app.companion.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlin.math.abs

/** Statue / glow colour for a session state. */
@androidx.annotation.StringRes
fun claudeLabelRes(k: ClaudeKind): Int = when (k) {
    ClaudeKind.Idle -> R.string.claude_idle; ClaudeKind.Working -> R.string.claude_working; ClaudeKind.Waiting -> R.string.claude_waiting
    ClaudeKind.Finished -> R.string.claude_finished; ClaudeKind.Error -> R.string.claude_error
}

/** Darker shade of the state colour for text on the cream plaque. */
private fun claudeInk(k: ClaudeKind): Color = when (k) {
    ClaudeKind.Working -> Color(0xFF0F7A6E); ClaudeKind.Waiting -> Color(0xFF9A5F0B); ClaudeKind.Finished -> Color(0xFF1B7A4B); ClaudeKind.Error -> Color(0xFFA32B27)
    else -> ParchmentInk
}

fun claudeColor(k: ClaudeKind?): Color = when (k) {
    ClaudeKind.Working -> Tokens.Colors.accent
    ClaudeKind.Waiting -> Tokens.Colors.warn
    ClaudeKind.Finished -> Tokens.Colors.success
    ClaudeKind.Error -> Tokens.Colors.error
    else -> Tokens.Colors.dim
}

private const val STATUE_STEP = .27f // neighbour spacing, fraction of the stage width
private const val PEDESTAL_W = .22f   // pedestal width, fraction of the stage width (centre statue; neighbours scale down)
private val ParchmentInk = Color(0xFF3A2E28)

/**
 * The Claude Code page: statues on pedestals (one per session, the one that needs you in the centre) and a small Greek
 * avatar who strolls the ground line and says a quote when tapped. Everything lives inside the kit's `focal` rect.
 * Sprites come from [ClaudeArt] (scenery-ui); the stage's bottom edge is the ground line the pedestals and the avatar stand on.
 */
@Composable
fun ClaudePage(c: ClaudeState, active: Boolean) {
    val reduced = rememberReducedMotion()
    val ctx = LocalContext.current
    val quotes = remember { runCatching { parseQuotes(ctx.resources.openRawResource(R.raw.claude_quotes).bufferedReader().readText()) }.getOrDefault(emptyList()) }
    val carousel = remember { StatueCarousel() }
    val avatar = remember { ClaudeAvatar(quotes, Rand { Math.random().toFloat() }) }
    avatar.still = reduced
    var second by remember { mutableIntStateOf(0) } // wall-clock tick: pin expiry and the "for 3m 05s" text
    LaunchedEffect(active) { while (active) { delay(1000); second++ } }
    var pick by remember { mutableIntStateOf(0) }   // bumped by swipes
    @Suppress("UNUSED_EXPRESSION") second; @Suppress("UNUSED_EXPRESSION") pick
    val view = carousel.view(c.sessions)
    val focus = view.centreSession
    val st = remember { mutableStateOf(avatar.state()) }
    val clock = rememberSceneClock(active) // walk-frame clock: pauses off-screen, frozen under reduced motion

    LaunchedEffect(focus?.kind) { avatar.attention(focus?.kind) }
    LaunchedEffect(c.finishedTick) { if (c.finishedTick > 0) avatar.celebrate(System.currentTimeMillis()) }
    LaunchedEffect(c.urgentTick) { if (c.urgentTick > 0) { carousel.release(); pick++ } }
    LaunchedEffect(active) { if (active) while (true) withFrameMillis { st.value = avatar.step(it) } }

    val tint by animateColorAsState(claudeColor(focus?.kind), if (reduced) snap() else tween(Tokens.Motion.DurGlow, easing = Tokens.Motion.easeInOut), label = "tint")
    val lit by animateFloatAsState(if (focus == null) .3f else 1f, Motion.spec(reduced, Tokens.Motion.DurMed), label = "lit")
    KitScene(SceneData.claude, active, lightTint = tint, lightAlpha = lit) { sc ->
        with(sc) {
            Stage(view, st, clock, avatar, reduced, c.supported, Modifier.anchor("focal"), second, onSwipe = { d -> carousel.swipe(c.sessions, d); pick++ })
        }
    }
}

@Composable
private fun Stage(view: CarouselView, st: State<AvatarState>, clock: State<Long>, avatar: ClaudeAvatar, reduced: Boolean, supported: Boolean, modifier: Modifier, second: Int, onSwipe: (Int) -> Unit) {
    var drag by remember { mutableFloatStateOf(0f) }
    val thresholdPx = with(LocalDensity.current) { 56.dp.toPx() }
    // draggable (not a raw pointer handler) so this stage wins horizontal drags over the page pager, like a nested LazyRow
    BoxWithConstraints(modifier.draggable(rememberDraggableState { dx ->
        drag += dx
        if (abs(drag) > thresholdPx) { onSwipe(if (drag < 0) 1 else -1); drag = 0f }
    }, Orientation.Horizontal, onDragStopped = { drag = 0f })) {
        val w = maxWidth; val h = maxHeight
        val d = LocalDensity.current
        val slide = remember { Animatable(0f) }
        var prevCentre by remember { mutableIntStateOf(view.centre) }
        LaunchedEffect(view.centre) {
            val diff = (prevCentre - view.centre).toFloat(); prevCentre = view.centre
            if (!reduced && diff != 0f && view.centre >= 0) { slide.snapTo(diff.coerceIn(-1f, 1f)); slide.animateTo(0f, tween(Tokens.Motion.DurMed, easing = Tokens.Motion.easeOut)) } else slide.snapTo(0f)
        }
        val offsets = if (view.centre < 0) listOf(null to 0) else (-2..2).mapNotNull { o -> view.ordered.getOrNull(view.centre + o)?.let { it to o } }
        if (view.centre < 0) Statue(null, 0, w, h, slide, false, second, stringResource(if (supported) R.string.claude_none else R.string.claude_unavailable))
        else offsets.forEach { (s, o) -> Statue(s, o, w, h, slide, true, second) }

        // avatar on the ground line, in front of the pedestals (feet 6dp below the edge like the sprite's own padding)
        val aH = h * .26f; val aW = aH * ClaudeArt.AvatarAspect
        val avatarDesc = stringResource(R.string.claude_avatar_desc)
        Box(Modifier.offset(y = h - aH + 6.dp).size(aW, aH).graphicsLayer { translationX = st.value.x * with(d) { w.toPx() } - with(d) { aW.toPx() } / 2 }
            .semantics { contentDescription = avatarDesc }
            .clickable(remember { MutableInteractionSource() }, null) { avatar.tap(System.currentTimeMillis()) }) {
            Avatar(st, clock)
        }
        Bubble(st, w, h, aH, d)
    }
}

/** One pedestal + statue. [o] is the slot relative to the centre (-2..2); the empty pedestal is o = 0 with no session. */
@Composable
private fun BoxWithConstraintsScope.Statue(s: ClaudeSession?, o: Int, w: androidx.compose.ui.unit.Dp, h: androidx.compose.ui.unit.Dp, slide: Animatable<Float, *>, real: Boolean, second: Int, emptyText: String = "") {
    val d = LocalDensity.current
    val scale = when (abs(o)) { 0 -> 1f; 1 -> .7f; else -> .5f }
    val pw = w * PEDESTAL_W * scale; val ph = pw / ClaudeArt.PedestalAspect
    val sw = pw * ClaudeArt.StatueOnPedestal; val sh = sw / ClaudeArt.StatueAspect
    val color by animateColorAsState(claudeColor(s?.kind), tween(Tokens.Motion.DurGlow, easing = Tokens.Motion.easeInOut), label = "statue")
    val a = when (abs(o)) { 0 -> 1f; 1 -> .75f; else -> .45f }
    val pose = when (s?.kind) { ClaudeKind.Working -> ClaudeArt.statueChisel; ClaudeKind.Waiting -> ClaudeArt.statueRaised; else -> ClaudeArt.statue }
    val idle = s == null || s.kind == ClaudeKind.Idle
    val label = s?.let { stringResource(claudeLabelRes(it.kind)) }
    val desc = if (s == null) stringResource(R.string.claude_empty_pedestal) else stringResource(R.string.claude_state_desc, s.name, label!!)
    Box(Modifier.offset(x = w * (.5f + o * STATUE_STEP) - pw / 2, y = h - ph - sh * 1.05f).size(pw, ph + sh * 1.05f)
        .graphicsLayer { translationX = slide.value * STATUE_STEP * with(d) { w.toPx() }; alpha = a }
        .semantics { contentDescription = desc }) {
        // glow behind the statue: tinted by state, plain dim marble for idle / empty
        Image(painterResource(ClaudeArt.glow), null, Modifier.align(Alignment.TopCenter).offset(y = -sh * .02f).size(sh * 1.1f),
            colorFilter = if (idle) null else ColorFilter.tint(color, BlendMode.Modulate), alpha = if (idle) .22f else 1f)
        Image(painterResource(pose), null, Modifier.align(Alignment.TopCenter).offset(y = sh * .05f).size(sw, sh))
        if (s?.kind == ClaudeKind.Error) Image(painterResource(ClaudeArt.statueCrack), null, Modifier.align(Alignment.TopCenter).offset(y = sh * .05f).size(sw, sh))
        Image(painterResource(ClaudeArt.pedestal), null, Modifier.align(Alignment.BottomCenter).size(pw, ph))
        Box(Modifier.align(Alignment.BottomCenter).offset(y = -ph * (1f - ClaudeArt.Plaque.bottom)).size(pw * ClaudeArt.Plaque.width, ph * ClaudeArt.Plaque.height), Alignment.Center) {
            // the plaque holds all text: folder name, and for the centre statue the state line (no bars behind text)
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text(s?.name ?: emptyText, color = ParchmentInk, fontSize = (9 * scale + 1).sp, maxLines = if (s == null) 2 else 1, overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center, lineHeight = (10 * scale + 1).sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 3.dp))
                if (s != null && o == 0) Text(
                    label + (s.tool?.let { " · $it" } ?: "") + " · " + ClaudePageModel.elapsed(s.since, System.currentTimeMillis().also { @Suppress("UNUSED_EXPRESSION") second }),
                    color = claudeInk(s.kind), fontSize = 9.sp, maxLines = 1, softWrap = false, textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** Walk cycle from the scene clock; talk / wave / celebrate frames for those states; mirrored by facing. */
@Composable
private fun Avatar(st: State<AvatarState>, clock: State<Long>) {
    val frame by remember { derivedStateOf {
        val s = st.value
        when {
            s.reaction == Reaction.Celebrate -> ClaudeArt.celebrate
            s.reaction == Reaction.Wave -> ClaudeArt.wave
            s.speech != null -> ClaudeArt.talk
            s.mode == AvatarMode.Walking -> ClaudeArt.walk[((clock.value / ClaudeArt.WalkFrameMs) % 4).toInt()]
            else -> ClaudeArt.idle
        }
    } }
    Image(painterResource(frame), "Claude", Modifier.fillMaxSize().graphicsLayer { scaleX = st.value.facing.toFloat() })
}

@Composable
private fun BoxWithConstraintsScope.Bubble(st: State<AvatarState>, w: androidx.compose.ui.unit.Dp, h: androidx.compose.ui.unit.Dp, aH: androidx.compose.ui.unit.Dp, d: androidx.compose.ui.unit.Density) {
    val sp by remember { derivedStateOf { st.value.speech } }
    var shown by remember { mutableStateOf<Speech?>(null) }
    if (sp != null) shown = sp
    val alpha by animateFloatAsState(if (sp != null) 1f else 0f, tween(Tokens.Motion.DurMed, easing = Tokens.Motion.easeOut), label = "bubble")
    val s = shown ?: return
    val bw = minOf(w * .6f, 240.dp)
    val shape = remember { BubbleShape() }
    Column(Modifier.align(Alignment.TopStart).offset(y = h - aH - 54.dp).width(bw)
        .graphicsLayer { this.alpha = alpha; translationX = (st.value.x * with(d) { w.toPx() } - with(d) { bw.toPx() } / 2).coerceIn(0f, with(d) { (w - bw).toPx() }); translationY = (1f - alpha) * 6.dp.toPx() }
        .background(Color(0xFFEFE6D2), shape).padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 6.dp + shape.tail)) {
        Text(s.quote.text, color = ParchmentInk, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
        s.quote.by?.let { Text("— $it", color = Color(0xFF6B5E50), fontSize = 10.sp) }
    }
}
