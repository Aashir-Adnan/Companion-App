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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.companion.scenery.KitScene
import app.companion.scenery.SceneData
import app.companion.ui.theme.Tokens
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.util.Locale

private val Warm = Color(0xFFC9A46A)

/**
 * Always-on clock page: the kit's clock scene with the face on its focal anchor (the lit desk). Standalone, needs no link
 * to the desktop. Ticks only while [active] (once a second for analog, once a minute for digital); nothing runs per frame.
 * Tap flips analog/digital (remembered). Night (22:00-06:00) dims the page and warms the ink.
 */
@Composable
fun ClockPage(active: Boolean) {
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
    val driftPx = with(LocalDensity.current) { 6.dp.toPx() }
    Box(Modifier.fillMaxSize().pointerInput(Unit) {
        detectTapGestures { analog = !analog; prefs.edit().putBoolean("analog", analog).apply() }
    }) {
        KitScene(SceneData.clock, active, overlay = { sc ->
            with(sc) {
                // the face drifts a few dp along a slow loop (transform only; steps once a minute) against OLED burn-in
                val (dx, dy) = driftOffset(now.hour * 60 + now.minute, driftPx)
                Box(Modifier.anchor("focal").graphicsLayer { translationX = dx; translationY = dy }, Alignment.Center) {
                    if (analog) AnalogFace(now, ink, night, locale) else DigitalFace(now, is24, ink, night, locale)
                }
            }
        })
        if (night) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .35f))) // low-brightness night look
    }
}

@Composable
private fun DateLines(t: LocalDateTime, accent: Color, locale: Locale) {
    Text(weekdayText(t, locale).uppercase(locale), color = accent, fontSize = 12.sp, letterSpacing = 3.sp, maxLines = 1)
    Text(t.dayOfMonth.toString() + " " + monthText(t, locale).uppercase(locale), color = Tokens.Colors.dim, fontSize = 12.sp, letterSpacing = 3.sp, maxLines = 1)
}

@Composable
private fun DigitalFace(t: LocalDateTime, is24: Boolean, ink: Color, night: Boolean, locale: Locale) {
    val tx = timeText(t.hour, t.minute, is24)
    BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) {
        val size = with(LocalDensity.current) { minOf(maxWidth.toPx() * 0.3f, maxHeight.toPx() * 0.5f).toSp() }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(tx.time, color = ink, maxLines = 1, softWrap = false, style = TextStyle(fontSize = size, fontWeight = FontWeight.ExtraLight, fontFeatureSettings = "tnum", letterSpacing = (-1).sp))
            if (tx.suffix.isNotEmpty()) Text(tx.suffix, color = Tokens.Colors.dim, fontSize = 11.sp, letterSpacing = 3.sp)
            Spacer(Modifier.height(6.dp))
            DateLines(t, if (night) Warm else Tokens.Colors.accentBright, locale)
        }
    }
}

@Composable
private fun AnalogFace(t: LocalDateTime, ink: Color, night: Boolean, locale: Locale) {
    val a = handAngles(t.hour, t.minute, t.second)
    val accent = if (night) Warm else Tokens.Colors.accentBright
    Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
        Canvas(Modifier.weight(1f, fill = false).fillMaxHeight(.7f).aspectRatio(1f)) {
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
        Spacer(Modifier.height(4.dp))
        DateLines(t, accent, locale)
    }
}
