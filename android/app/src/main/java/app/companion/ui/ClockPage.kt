package app.companion.ui

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.companion.ui.theme.Tokens
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.util.Locale

private val Warm = Color(0xFFC9A46A)

/**
 * Always-on clock. Standalone: needs no link to the desktop. [focal] is the area (container px) the scene kit
 * keeps clear for the page's main component; null = the whole page. [backdrop] is where the scene goes.
 * Ticks only while [active] (once a second for analog, once a minute for digital); nothing runs per frame.
 * Tap flips analog/digital (remembered).
 */
@Composable
fun ClockPage(active: Boolean, modifier: Modifier = Modifier, focal: Rect? = null, backdrop: @Composable () -> Unit = {}) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("clock", 0) }
    var analog by remember { mutableStateOf(prefs.getBoolean("analog", false)) }
    val is24 = remember { DateFormat.is24HourFormat(ctx) }
    val locale = remember { Locale.getDefault() }
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(active, analog) {
        while (active) {
            now = LocalDateTime.now()
            delay(msUntilNextTick(System.currentTimeMillis(), perSecond = analog))
        }
    }
    val night = isNight(now.hour)
    val ink = if (night) Warm.copy(alpha = .8f) else Tokens.Colors.text
    val density = LocalDensity.current
    Box(modifier.fillMaxSize().background(Tokens.Colors.bg).pointerInput(Unit) {
        detectTapGestures { analog = !analog; prefs.edit().putBoolean("analog", analog).apply() }
    }) {
        backdrop()
        // the face drifts a few dp along a slow loop (transform only; steps once a minute)
        val (dx, dy) = driftOffset(now.hour * 60 + now.minute, with(density) { 6.dp.toPx() })
        val area = Modifier.fillMaxSize().graphicsLayer { translationX = dx; translationY = dy }
        Box(area.focalArea(focal), Alignment.Center) {
            if (analog) AnalogFace(now, ink, night, locale) else DigitalFace(now, is24, ink, locale)
        }
        if (night) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .35f))) // low-brightness night look
    }
}

private fun Modifier.focalArea(f: Rect?): Modifier = if (f == null) this else this.layout { m, c ->
    val p = m.measure(androidx.compose.ui.unit.Constraints.fixed(f.width.toInt(), f.height.toInt()))
    layout(c.maxWidth, c.maxHeight) { p.place(f.left.toInt(), f.top.toInt()) }
}

@Composable
private fun DigitalFace(t: LocalDateTime, is24: Boolean, ink: Color, locale: Locale) {
    val tx = timeText(t.hour, t.minute, is24)
    BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) {
        val size = with(LocalDensity.current) { minOf(maxWidth.toPx() * 0.3f, maxHeight.toPx() * 0.62f).toSp() }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(tx.time, color = ink, style = TextStyle(fontSize = size, fontWeight = FontWeight.ExtraLight, fontFeatureSettings = "tnum", letterSpacing = (-2).sp))
                if (tx.suffix.isNotEmpty()) Text(tx.suffix, Modifier.padding(start = 8.dp, bottom = 14.dp), Tokens.Colors.dim, 18.sp, letterSpacing = 2.sp)
            }
            Text(dateLine(t, weekday = true, locale = locale), color = Tokens.Colors.dim, fontSize = 18.sp, letterSpacing = 5.sp)
        }
    }
}

@Composable
private fun AnalogFace(t: LocalDateTime, ink: Color, night: Boolean, locale: Locale) {
    val a = handAngles(t.hour, t.minute, t.second)
    val accent = if (night) Warm else Tokens.Colors.accentBright
    Row(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterVertically) {
        Canvas(Modifier.fillMaxHeight(.88f).aspectRatio(1f)) {
            val c = center; val r = size.minDimension / 2
            for (i in 0 until 60) {
                val big = i % 5 == 0
                rotate(i * 6f, c) {
                    drawLine(if (big) ink else Tokens.Colors.dim.copy(alpha = .6f), Offset(c.x, c.y - r), Offset(c.x, c.y - r + (if (big) r * .1f else r * .045f)), if (big) r * .022f else r * .01f, StrokeCap.Round)
                }
            }
            fun hand(deg: Float, len: Float, w: Float, col: Color) = rotate(deg, c) { drawLine(col, c, Offset(c.x, c.y - r * len), w, StrokeCap.Round) }
            hand(a.hour, .5f, r * .05f, ink); hand(a.minute, .76f, r * .035f, ink); hand(a.second, .84f, r * .013f, accent)
            drawCircle(accent, r * .035f, c)
        }
        Spacer(Modifier.width(48.dp))
        Column {
            Text(t.dayOfMonth.toString(), color = ink, style = TextStyle(fontSize = 72.sp, fontWeight = FontWeight.ExtraLight))
            Text(monthText(t, locale).uppercase(locale), color = Tokens.Colors.dim, fontSize = 18.sp, letterSpacing = 5.sp)
            Text(weekdayText(t, locale).uppercase(locale), color = accent, fontSize = 18.sp, letterSpacing = 5.sp)
        }
    }
}
