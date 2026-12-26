package app.companion.ui

import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Pure clock maths: no Android, so it is unit-tested on the JVM. */

class HandAngles(val hour: Float, val minute: Float, val second: Float) // degrees, clockwise from 12

fun handAngles(h: Int, m: Int, s: Int) = HandAngles((h % 12) * 30f + m * 0.5f, m * 6f + s * 0.1f, s * 6f)

/** Digital text: "07:05" (24h) or "7:05" + "AM" (12h, no leading zero). */
class TimeText(val time: String, val suffix: String)

fun timeText(h: Int, m: Int, is24: Boolean): TimeText {
    val mm = m.toString().padStart(2, '0')
    return if (is24) TimeText("${h.toString().padStart(2, '0')}:$mm", "")
    else TimeText("${if (h % 12 == 0) 12 else h % 12}:$mm", if (h < 12) "AM" else "PM")
}

fun weekdayText(t: LocalDateTime, locale: Locale) = t.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
fun monthText(t: LocalDateTime, locale: Locale) = t.month.getDisplayName(TextStyle.FULL, locale)

/** "WEDNESDAY · 26 DECEMBER", weekday optional. */
fun dateLine(t: LocalDateTime, weekday: Boolean, locale: Locale): String =
    ((if (weekday) weekdayText(t, locale) + " · " else "") + t.dayOfMonth + " " + monthText(t, locale)).uppercase(locale)

/** Milliseconds until the face next needs a redraw: the next second (analog) or the next minute (digital). */
fun msUntilNextTick(nowMs: Long, perSecond: Boolean): Long {
    val step = if (perSecond) 1000L else 60_000L
    return step - Math.floorMod(nowMs, step)
}

/** Night look from 22:00 to 05:59. */
fun isNight(h: Int) = h >= 22 || h < 6

const val DriftPeriodMin = 60

/**
 * Burn-in drift: a slow figure-eight, one step per minute, so no pixel stays lit. Returns (x, y) in the unit
 * [radius]; it is a snap, not an animation, so reduced motion needs nothing special.
 */
fun driftOffset(minuteOfDay: Int, radius: Float): Pair<Float, Float> {
    val a = 2 * PI * (Math.floorMod(minuteOfDay, DriftPeriodMin)) / DriftPeriodMin
    return Pair((cos(a) * radius).toFloat(), (sin(2 * a) * radius * 0.6).toFloat())
}
