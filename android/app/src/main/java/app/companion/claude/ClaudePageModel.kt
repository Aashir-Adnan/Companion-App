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
