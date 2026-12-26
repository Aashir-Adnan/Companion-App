package app.companion.claude

/** Non-visual model for the Claude page: which session is the centre focal one, labels, elapsed text. */
object ClaudePageModel {
    private val urgency = mapOf(ClaudeKind.Waiting to 4, ClaudeKind.Error to 3, ClaudeKind.Working to 2, ClaudeKind.Finished to 1, ClaudeKind.Idle to 0)

    /** The session the centre component shows: what needs the user first, then what is busy; newest wins a tie. Null = nothing running. */
    fun focus(s: List<ClaudeSession>): ClaudeSession? = s.maxWithOrNull(compareBy({ urgency[it.kind] }, { it.since }))

    /** Left-to-right order of the per-session lamps: stable (by name, then id) so lamps do not jump when states change. */
    fun lampOrder(s: List<ClaudeSession>): List<ClaudeSession> = s.sortedWith(compareBy({ it.name.lowercase() }, { it.id }))

    fun label(k: ClaudeKind) = when (k) {
        ClaudeKind.Idle -> "Idle"; ClaudeKind.Working -> "Working"; ClaudeKind.Waiting -> "Needs you"
        ClaudeKind.Finished -> "Finished"; ClaudeKind.Error -> "Error"
    }

    /** "45s", "3m 05s", "2h 10m". */
    fun elapsed(since: Long, now: Long): String {
        val s = ((now - since) / 1000).coerceAtLeast(0)
        return when { s < 60 -> "${s}s"; s < 3600 -> "${s / 60}m %02ds".format(s % 60); else -> "${s / 3600}h %02dm".format(s % 3600 / 60) }
    }

    /** Text for the empty page. */
    const val EMPTY = "No Claude Code running"
}

/** What the statue carousel draws: the focused statue in the centre, the rest either side in stable order. */
data class CarouselView(val ordered: List<ClaudeSession>, val centre: Int) {
    val centreSession get() = ordered.getOrNull(centre)
    /** Neighbours left / right of the centre, nearest first. */
    val left get() = ordered.subList(0, centre.coerceAtLeast(0)).asReversed()
    val right get() = if (centre < 0) emptyList() else ordered.subList(centre + 1, ordered.size)
}

/**
 * Statue carousel. Slots keep a stable order (by folder name) so statues never jump; the centre follows [ClaudePageModel.focus]
 * (waiting, error, working...) until the user swipes, then stays on their pick for [PIN_MS] and returns to following focus.
 * A pick whose session ended is dropped. No sessions = empty view (the empty pedestal).
 */
class StatueCarousel(private val clock: () -> Long = System::currentTimeMillis) {
    companion object { const val PIN_MS = 20_000L }
    private var pinned: String? = null
    private var pinnedAt = 0L

    fun view(sessions: List<ClaudeSession>): CarouselView {
        val order = ClaudePageModel.lampOrder(sessions)
        if (pinned != null && (order.none { it.id == pinned } || clock() - pinnedAt >= PIN_MS)) pinned = null
        val id = pinned ?: ClaudePageModel.focus(sessions)?.id
        return CarouselView(order, order.indexOfFirst { it.id == id })
    }

    /** Swipe one statue: +1 = next to the right, -1 = left. Stops at the ends. Returns the new view. */
    fun swipe(sessions: List<ClaudeSession>, delta: Int): CarouselView {
        val v = view(sessions)
        if (v.ordered.isEmpty()) return v
        pinned = v.ordered[(v.centre + delta).coerceIn(0, v.ordered.size - 1)].id
        pinnedAt = clock()
        return view(sessions)
    }

    /** A new waiting/error alert pulls the carousel back to what needs the user. */
    fun release() { pinned = null }
}
