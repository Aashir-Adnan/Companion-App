package app.companion.launch

import app.companion.proto.Module
import app.companion.proto.Ready
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject

enum class ItemState { Launching, Launched, AlreadyRunning, Failed }

data class LaunchItem(val id: String, val name: String, val icon: String)
data class LaunchPreset(val id: String, val name: String, val icon: String, val items: List<String>)
/** Outcome of an add/remove/move: [op] is "add" | "addlink" | "remove" | "move". */
data class OpResult(val op: String, val ok: Boolean, val error: String?)

/** Outcome of the last run. [code]: null | "unknown-id" | "too-fast" | "failed". */
data class RunResult(val id: String, val ok: Boolean, val code: String?)

data class LaunchState(
    val presets: List<LaunchPreset> = emptyList(),
    val launchers: List<LaunchItem> = emptyList(),
    /** Id the phone last asked for while it is still running. */
    val running: String? = null,
    /** Per launcher id, for the run in flight or the one that just finished. */
    val progress: Map<String, ItemState> = emptyMap(),
    val result: RunResult? = null,
    /** Error text per launcher id from the PC, for failed items. */
    val errors: Map<String, String> = emptyMap(),
    /** What the PC offers to add (ids and names only); null until asked. */
    val offers: List<LaunchItem>? = null,
    val lastOp: OpResult? = null,
)

/**
 * One-tap launcher (protocol module "launch", docs/protocol.md). Security: this module sends only ids that the PC
 * listed in its catalog; paths, URLs and commands never exist on the phone.
 */
class LaunchModule : Module {
    override val name = "launch"
    private val _state = MutableStateFlow(LaunchState())
    val state: StateFlow<LaunchState> = _state
    @Volatile private var send: ((JSONObject) -> Unit)? = null
    private var req = 0

    override fun onReady(ready: Ready, send: (JSONObject) -> Unit) { this.send = send }

    override fun onDisconnected() {
        send = null
        _state.update { it.copy(running = null) }
    }

    override fun onMessage(msg: JSONObject) {
        when (msg.optString("type")) {
            "catalog" -> {
                val ls = msg.optJSONArray("launchers")
                val ps = msg.optJSONArray("presets")
                val launchers = (0 until (ls?.length() ?: 0)).mapNotNull { i -> ls!!.optJSONObject(i)?.let(::item) }
                val presets = (0 until (ps?.length() ?: 0)).mapNotNull { i ->
                    val p = ps!!.optJSONObject(i) ?: return@mapNotNull null
                    val id = p.optString("id").ifEmpty { return@mapNotNull null }
                    val its = p.optJSONArray("items")
                    LaunchPreset(id, p.optString("name", id), p.optString("icon", "app"), (0 until (its?.length() ?: 0)).map { its!!.optString(it) })
                }
                _state.update { it.copy(launchers = launchers, presets = presets) }
            }
            "offers" -> _state.update { it.copy(offers = (msg.optJSONArray("items")?.let { a -> (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let(::item) } }) ?: emptyList()) }
            "result" -> if (msg.has("op")) {
                val err = msg.optString("error").takeIf { !msg.isNull("error") && it.isNotEmpty() }
                _state.update { it.copy(lastOp = OpResult(msg.optString("op"), msg.optBoolean("ok"), err)) }
            } else if (msg.optString("req") == req.toString()) {
                val code = msg.optString("code").takeIf { !msg.isNull("code") && it.isNotEmpty() }
                _state.update { it.copy(running = null, result = RunResult(msg.optString("id"), msg.optBoolean("ok"), code)) }
            }
            "progress" -> if (msg.optString("req") == req.toString()) {
                val item = msg.optString("item").ifEmpty { return }
                val st = when (msg.optString("state")) {
                    "launching" -> ItemState.Launching
                    "launched" -> ItemState.Launched
                    "already-running" -> ItemState.AlreadyRunning
                    "failed" -> ItemState.Failed
                    else -> return
                }
                val err = msg.optString("error").takeIf { !msg.isNull("error") && it.isNotEmpty() }
                _state.update { it.copy(progress = it.progress + (item to st), errors = if (err != null) it.errors + (item to err) else it.errors - item) }
            }
        }
    }

    private fun item(o: JSONObject): LaunchItem? {
        val id = o.optString("id").ifEmpty { return null }
        return LaunchItem(id, o.optString("name", id), o.optString("icon", "app"))
    }

    /** Ask the PC to run a preset or launcher. Ignored while one is running or when [id] is not in the catalog. */
    fun run(id: String) {
        val s = send ?: return
        val st = _state.value
        if (st.running != null || (st.presets.none { it.id == id } && st.launchers.none { it.id == id })) return
        req++
        _state.update { it.copy(running = id, progress = emptyMap(), errors = emptyMap(), result = null) }
        runCatching { s(JSONObject().put("type", "command").put("command", "launch.run").put("id", id).put("req", req.toString())) }
            .onFailure { _state.update { it.copy(running = null, result = RunResult(id, false, "failed")) } }
    }

    private fun op(cmd: String, vararg kv: Pair<String, Any>) {
        val s = send ?: return
        opReq++
        runCatching { s(JSONObject().put("type", "command").put("command", cmd).put("req", "o$opReq").apply { kv.forEach { (k, v) -> put(k, v) } }) }
    }
    private var opReq = 0

    // Gateway editing. The phone sends an offer id the PC listed, or a link the PC validates; never a path or command.
    fun requestOffers() = op("launch.offers")
    fun add(offerId: String) { if (_state.value.offers?.any { it.id == offerId } == true) op("launch.add", "offer" to offerId) }
    fun addLink(url: String, name: String? = null) = op("launch.addlink", *listOfNotNull("url" to url, name?.takeIf { it.isNotBlank() }?.let { "name" to it }).toTypedArray())
    fun remove(id: String) { if (_state.value.launchers.any { it.id == id }) op("launch.remove", "id" to id) }
    fun move(id: String, dir: Int) { if (_state.value.launchers.any { it.id == id }) op("launch.move", "id" to id, "dir" to dir.coerceIn(-1, 1)) }
    fun clearOp() = _state.update { it.copy(lastOp = null) }

    /** Page calls this once it has shown the result. */
    fun dismissResult() = _state.update { it.copy(result = null) }
}
