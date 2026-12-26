package app.companion.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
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
import app.companion.scenery.KitScene
import app.companion.scenery.SceneData
import app.companion.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.sin

/** Statue / glow colour for a session state. */
fun claudeColor(k: ClaudeKind?): Color = when (k) {
    ClaudeKind.Working -> Tokens.Colors.accent
    ClaudeKind.Waiting -> Tokens.Colors.warn
    ClaudeKind.Finished -> Tokens.Colors.success
    ClaudeKind.Error -> Tokens.Colors.error
    else -> Tokens.Colors.dim
}

private const val STATUE_STEP = .27f // neighbour spacing, fraction of the stage width
private const val GROUND = .97f      // ground line (avatar feet), fraction of the stage height
private const val PEDESTAL_BOTTOM = .70f // pedestal plaques end here, so the avatar walks below them
private val ParchmentInk = Color(0xFF2B2622)

/**
 * The Claude Code page: statues on pedestals (one per session, the one that needs you in the centre) and a small Greek
 * avatar who strolls the ground line and says a quote when tapped. Everything lives inside the kit's `focal` rect.
 * The shapes are flat placeholders drawn in code; the scenery-ui sprites replace [Statue] and [Avatar] drawing only.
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

    LaunchedEffect(focus?.kind) { avatar.attention(focus?.kind) }
    LaunchedEffect(c.finishedTick) { if (c.finishedTick > 0) avatar.celebrate(System.currentTimeMillis()) }
    LaunchedEffect(c.urgentTick) { if (c.urgentTick > 0) { carousel.release(); pick++ } }
    LaunchedEffect(active) { if (active) while (true) withFrameMillis { st.value = avatar.step(it) } }

    val tint by animateColorAsState(claudeColor(focus?.kind), if (reduced) snap() else tween(Tokens.Motion.DurGlow, easing = Tokens.Motion.easeInOut), label = "tint")
    val lit by animateFloatAsState(if (focus == null) .3f else 1f, Motion.spec(reduced, Tokens.Motion.DurMed), label = "lit")
    KitScene(SceneData.claude, active, lightTint = tint, lightAlpha = lit) { sc ->
        with(sc) {
            Stage(view, st, avatar, reduced, c.supported, Modifier.anchor("focal"), second, onSwipe = { d -> carousel.swipe(c.sessions, d); pick++ })
        }
    }
}

@Composable
private fun Stage(view: CarouselView, st: State<AvatarState>, avatar: ClaudeAvatar, reduced: Boolean, supported: Boolean, modifier: Modifier, second: Int, onSwipe: (Int) -> Unit) {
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
        if (view.centre < 0) Statue(null, 0, w, h, slide, false, second, if (supported) "No Claude Code running" else "Not available on this PC")
        else offsets.forEach { (s, o) -> Statue(s, o, w, h, slide, true, second) }

        // avatar on the ground line, in front of the pedestals
        val aH = h * .26f; val aW = aH * .62f
        Box(Modifier.offset(y = h * GROUND - aH).size(aW, aH).graphicsLayer { translationX = st.value.x * with(d) { w.toPx() } - with(d) { aW.toPx() } / 2 }
            .semantics { contentDescription = "Claude. Tap to hear a quote" }
            .clickable(remember { MutableInteractionSource() }, null) { avatar.tap(System.currentTimeMillis()) }) {
            Avatar(st)
        }
        Bubble(st, w, h, aH, d)
    }
}

/** One pedestal + statue. [o] is the slot relative to the centre (-2..2); the empty pedestal is o = 0 with no session. */
@Composable
private fun BoxWithConstraintsScope.Statue(s: ClaudeSession?, o: Int, w: androidx.compose.ui.unit.Dp, h: androidx.compose.ui.unit.Dp, slide: Animatable<Float, *>, real: Boolean, second: Int, emptyText: String = "") {
    val d = LocalDensity.current
    val scale = when (abs(o)) { 0 -> 1f; 1 -> .7f; else -> .5f }
    val sw = w * .2f * scale; val sh = h * .62f * scale
    val color by animateColorAsState(claudeColor(s?.kind), tween(Tokens.Motion.DurGlow, easing = Tokens.Motion.easeInOut), label = "statue")
    val a = if (abs(o) == 0) 1f else if (abs(o) == 1) .7f else .4f
    Column(Modifier.offset(x = w * (.5f + o * STATUE_STEP) - sw / 2, y = h * PEDESTAL_BOTTOM - sh).size(sw, sh)
        .graphicsLayer { translationX = slide.value * STATUE_STEP * with(d) { w.toPx() }; alpha = a }
        .semantics { contentDescription = if (s == null) "Empty pedestal" else "${s.name}: ${ClaudePageModel.label(s.kind)}" },
        horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.weight(1f).fillMaxWidth()) { drawStatue(color, s?.kind, real) }
        Box(Modifier.then(if (abs(o) == 0) Modifier.requiredWidth(w * .38f) else Modifier.fillMaxWidth()).clip(RoundedCornerShape(3.dp)).background(Color(0xFF4A423B)).padding(horizontal = 4.dp, vertical = 2.dp), Alignment.Center) {
            if (s != null) Text(if (abs(o) == 0) "${s.name}" else s.name, color = Deck.text, fontSize = (11 * scale + 2).sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            else Text(emptyText, color = Deck.text, fontSize = 11.sp, maxLines = 2, textAlign = TextAlign.Center, lineHeight = 13.sp)
        }
        if (s != null && abs(o) == 0) Text(
            ClaudePageModel.label(s.kind) + (s.tool?.let { " · $it" } ?: "") + " · " + ClaudePageModel.elapsed(s.since, System.currentTimeMillis().also { @Suppress("UNUSED_EXPRESSION") second }),
            color = claudeColor(s.kind), fontSize = 11.sp, maxLines = 1, softWrap = false, textAlign = TextAlign.Center, modifier = Modifier.requiredWidth(w * .5f).padding(top = 2.dp))
    }
}

/** Flat placeholder: marble figure on a stone pedestal; the glow ring carries the state colour. */
private fun DrawScope.drawStatue(c: Color, k: ClaudeKind?, real: Boolean) {
    val w = size.width; val h = size.height
    val ped = h * .34f
    drawRoundRect(Color(0xFF5A5148), Offset(w * .08f, h - ped), Size(w * .84f, ped), CornerRadius(4f))
    drawRect(Color(0xFF6B6157), Offset(w * .02f, h - ped - h * .04f), Size(w * .96f, h * .05f))
    val base = h - ped - h * .04f
    if (real) drawCircle(c.copy(alpha = .22f), w * .62f, Offset(w / 2, base - h * .28f))
    val marble = if (real) Color(0xFFD9D2C4) else Color(0xFF8C857A)
    val body = Path().apply { moveTo(w * .28f, base); lineTo(w * .36f, base - h * .34f); lineTo(w * .64f, base - h * .34f); lineTo(w * .72f, base); close() }
    drawPath(body, marble)
    drawCircle(marble, w * .13f, Offset(w / 2, base - h * .44f))
    if (k == ClaudeKind.Waiting) drawLine(marble, Offset(w * .64f, base - h * .32f), Offset(w * .8f, base - h * .54f), w * .06f) // raised hand
    if (k == ClaudeKind.Error) drawLine(Color(0xFF3B3530), Offset(w * .44f, base - h * .32f), Offset(w * .56f, base - h * .06f), 3f) // crack
    if (real) drawCircle(c, w * .035f, Offset(w / 2, base - h * .44f)) // state lamp on the forehead
}

/** Placeholder avatar: chibi with laurel and chiton; legs swing while walking. Mirrored by facing. */
@Composable
private fun Avatar(st: State<AvatarState>) {
    Canvas(Modifier.fillMaxSize().graphicsLayer { scaleX = st.value.facing.toFloat() }) {
        val s = st.value; val w = size.width; val h = size.height
        val phase = if (s.mode == AvatarMode.Walking) sin(s.x * 90f) else 0f
        val bounce = if (s.reaction == Reaction.Celebrate) -abs(sin(System.currentTimeMillis() / 160.0)).toFloat() * h * .08f else 0f
        val skin = Color(0xFFF1CFA8); val robe = Color(0xFFF4EFE4)
        drawLine(skin, Offset(w * .4f, h * .72f), Offset(w * (.4f + .1f * phase), h * .97f + bounce), w * .09f)
        drawLine(skin, Offset(w * .6f, h * .72f), Offset(w * (.6f - .1f * phase), h * .97f + bounce), w * .09f)
        val tunic = Path().apply { moveTo(w * .26f, h * .74f + bounce); lineTo(w * .36f, h * .42f + bounce); lineTo(w * .64f, h * .42f + bounce); lineTo(w * .74f, h * .74f + bounce); close() }
        drawPath(tunic, robe)
        drawLine(Color(0xFFD9C9A8), Offset(w * .36f, h * .42f + bounce), Offset(w * .66f, h * .6f + bounce), w * .05f) // toga sash
        val armUp = s.reaction != Reaction.None
        drawLine(skin, Offset(w * .66f, h * .46f + bounce), Offset(w * .8f, (if (armUp) h * .24f else h * .6f) + bounce), w * .07f)
        drawCircle(skin, w * .26f, Offset(w * .5f, h * .26f + bounce))
        drawCircle(Color(0xFFD9805F), w * .27f, Offset(w * .5f, h * .22f + bounce), style = androidx.compose.ui.graphics.drawscope.Stroke(w * .07f)) // wreath ring (upper arc visible over the face)
        drawCircle(ParchmentInk, w * .035f, Offset(w * .6f, h * .27f + bounce))
    }
}

@Composable
private fun Bubble(st: State<AvatarState>, w: androidx.compose.ui.unit.Dp, h: androidx.compose.ui.unit.Dp, aH: androidx.compose.ui.unit.Dp, d: androidx.compose.ui.unit.Density) {
    val sp by remember { derivedStateOf { st.value.speech } }
    var shown by remember { mutableStateOf<Speech?>(null) }
    if (sp != null) shown = sp
    val alpha by animateFloatAsState(if (sp != null) 1f else 0f, tween(Tokens.Motion.DurMed, easing = Tokens.Motion.easeOut), label = "bubble")
    val s = shown ?: return
    val bw = minOf(w * .78f, 230.dp)
    Column(Modifier.offset(y = h * GROUND - aH - 62.dp).width(bw)
        .graphicsLayer { this.alpha = alpha; translationX = (st.value.x * with(d) { w.toPx() } - with(d) { bw.toPx() } / 2).coerceIn(0f, with(d) { (w - bw).toPx() }); translationY = (1f - alpha) * 6.dp.toPx() }
        .clip(RoundedCornerShape(12.dp)).background(Color(0xFFF4EFE4)).padding(horizontal = 10.dp, vertical = 6.dp)) {
        Text(s.quote.text, color = ParchmentInk, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
        s.quote.by?.let { Text("— $it", color = Color(0xFF6B5E50), fontSize = 10.sp) }
    }
}
