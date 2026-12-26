package app.companion.match

import app.companion.proto.Module
import app.companion.proto.Ready
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject

/**
 * League queue/match state (protocol module "match", docs/protocol.md). Read-only: the phone alerts,
 * Accept stays on the PC. [running] false = League client closed, a normal state.
 */
data class MatchState(
    val supported: Boolean = true,
    val running: Boolean = false,
    /** League gameflow phase: None, Lobby, Matchmaking, ReadyCheck, ChampSelect, InProgress, EndOfGame... */
    val phase: String = "None",
    /** Seconds left of the ready check (ReadyCheck only). */
    val timer: Int? = null,
    /** What the PC player did: None | Accepted | Declined (ReadyCheck only). */
    val response: String? = null,
) {
    val matchFound get() = running && phase == "ReadyCheck"
}

class MatchModule(private val onFound: () -> Unit = {}, private val onFoundOver: () -> Unit = {}) : Module {
    override val name = "match"
    private val _state = MutableStateFlow(MatchState())
    val state: StateFlow<MatchState> = _state

    override fun onReady(ready: Ready, send: (JSONObject) -> Unit) {
        val st = ready.raw.optJSONObject("match")?.optString("status")
        _state.update { it.copy(supported = st != null) } // an older PC without the module: say so, don't fake "not running"
    }

    override fun onDisconnected() = apply(MatchState(supported = _state.value.supported))

    override fun onMessage(msg: JSONObject) {
        if (msg.optString("type") != "state") return
        val r = msg.optJSONObject("ready")
        apply(MatchState(true, msg.optBoolean("running"), msg.optString("phase", "None").ifEmpty { "None" },
            r?.let { Math.ceil(it.optDouble("timer", 0.0)).toInt() }, r?.optString("response")))
    }

    /** Alert once when a ready check starts, clear it when the ready check ends (any way). */
    private fun apply(n: MatchState) {
        val was = _state.value.matchFound
        _state.value = n
        if (n.matchFound && !was) onFound() else if (!n.matchFound && was) onFoundOver()
    }
}
