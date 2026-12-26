package app.companion.claude

/** Random source in [0,1). Injected so tests are deterministic. */
fun interface Rand { fun next(): Float }

data class Quote(val text: String, val by: String?)

/** `text | attribution` per line; blank lines and `#` comments skipped. The bank lives in res/raw/claude_quotes.txt so it can grow. */
fun parseQuotes(raw: String): List<Quote> = raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map {
    val i = it.lastIndexOf(" | ")
    if (i < 0) Quote(it, null) else Quote(it.substring(0, i).trim(), it.substring(i + 3).trim().ifEmpty { null })
}.toList()

enum class AvatarMode { Walking, Pausing, Turning }
enum class Reaction { None, Wave, Celebrate }
data class Speech(val quote: Quote, val until: Long)

/** What the page draws. [x] is the avatar's centre along the stage, 0..1 of its width. [facing] is +1 right / -1 left. */
data class AvatarState(val x: Float, val facing: Int, val mode: AvatarMode, val reaction: Reaction, val speech: Speech?)

/**
 * The Claude avatar: walks the ground line, pauses, turns, speaks when tapped.
 * Deterministic given [rand] and the `now` values passed in; drive it from one frame clock (call [step] each frame).
 * [lo]..[hi] is the walking range (stage fractions, keep the avatar's half width inside the stage).
 * [still] (reduced motion) = never moves, but tapping still shows a quote.
 */
class ClaudeAvatar(
    private val quotes: List<Quote>,
    private val rand: Rand,
    private val lo: Float = 0.08f,
    private val hi: Float = 0.92f,
    private val speed: Float = 0.06f, // stage widths per second
    var still: Boolean = false,
    private val centreX: Float = 0.5f, // the focused statue: Wave faces it
) {
    companion object {
        const val SPEECH_MS = 4500L
        const val TURN_MS = 350L
        const val CELEBRATE_MS = 2500L
        const val MIN_HOP = 0.15f
        const val PAUSE_MIN_MS = 1500L
        const val PAUSE_SPAN_MS = 2500L
        const val MAX_DT = 0.25f // a stalled frame clock must not teleport him
    }

    private var x = (lo + hi) / 2
    private var facing = 1
    private var mode = AvatarMode.Pausing
    private var until = 0L
    private var target = x
    private var last = -1L
    private var reaction = Reaction.None
    private var waiting = false
    private var celebrateUntil = 0L
    private var speech: Speech? = null
    private var lastQuote = -1

    fun state() = AvatarState(x, facing, mode, reaction, speech)

    /** Focus session's kind: waiting makes him wave toward the centre statue for as long as it lasts. */
    fun attention(kind: ClaudeKind?) {
        waiting = kind == ClaudeKind.Waiting
        if (reaction != Reaction.Celebrate) reaction = if (waiting) Reaction.Wave else Reaction.None
    }

    fun celebrate(now: Long) { reaction = Reaction.Celebrate; celebrateUntil = now + CELEBRATE_MS }

    /** Tap: say a random quote, never the one just said. */
    fun tap(now: Long) {
        val n = quotes.size
        if (n == 0) return
        var i = if (n == 1) 0 else (rand.next() * (n - 1)).toInt().coerceIn(0, n - 2)
        if (n > 1 && i >= lastQuote) i++ // skip over the previous index
        lastQuote = i
        speech = Speech(quotes[i], now + SPEECH_MS)
    }

    fun step(now: Long): AvatarState {
        val dt = if (last < 0) 0f else ((now - last) / 1000f).coerceIn(0f, MAX_DT)
        last = now
        if (speech?.let { now >= it.until } == true) speech = null
        if (reaction == Reaction.Celebrate && now >= celebrateUntil) reaction = if (waiting) Reaction.Wave else Reaction.None
        val hold = still || speech != null || reaction != Reaction.None // stands still while talking, waving or celebrating
        if (hold) {
            if (mode != AvatarMode.Pausing) { mode = AvatarMode.Pausing; target = x }
            if (reaction == Reaction.Wave && kotlin.math.abs(centreX - x) > 0.01f) facing = if (centreX > x) 1 else -1
            until = now + PAUSE_MIN_MS // pause restarts once he is free again
            return state()
        }
        when (mode) {
            AvatarMode.Walking -> {
                val d = target - x
                val stepLen = speed * dt
                if (kotlin.math.abs(d) <= stepLen) { x = target; mode = AvatarMode.Pausing; until = now + PAUSE_MIN_MS + (rand.next() * PAUSE_SPAN_MS).toLong() }
                else x += if (d > 0) stepLen else -stepLen
            }
            AvatarMode.Pausing -> if (now >= until) {
                target = pickTarget()
                if ((target > x) != (facing > 0)) { mode = AvatarMode.Turning; until = now + TURN_MS } else mode = AvatarMode.Walking
            }
            AvatarMode.Turning -> if (now >= until) { facing = if (target > x) 1 else -1; mode = AvatarMode.Walking }
        }
        x = x.coerceIn(lo, hi)
        return state()
    }

    /** A spot at least [MIN_HOP] away, inside the range. */
    private fun pickTarget(): Float {
        val t = lo + rand.next() * (hi - lo)
        if (kotlin.math.abs(t - x) >= MIN_HOP) return t
        return if (x - lo >= hi - x) (x - MIN_HOP).coerceAtLeast(lo) else (x + MIN_HOP).coerceAtMost(hi)
    }
}
