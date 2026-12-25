package app.companion.sounddeck

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.companion.proto.Module
import app.companion.proto.Ready
import app.companion.proto.B64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

data class Sound(val id: String, val title: String, val color: String, val hasImage: Boolean)
data class Board(val id: String, val name: String, val color: String, val sounds: List<Sound>)
/** One playing voice. [localStart] is phone-clock epoch ms (see [SoundDeckModule.localStart]). */
data class Voice(val soundId: String, val localStart: Long, val durationMs: Long, val loop: Boolean)

data class DeckState(
    val status: String = "connected", // connected | disabled | not-running
    val boards: List<Board> = emptyList(),
    val activeBoardId: String? = null,
    val voices: List<Voice> = emptyList(),
    val volume: Float = 1f,
    val muted: Boolean = false,
    val images: Map<String, Bitmap> = emptyMap(),
) { val active get() = boards.firstOrNull { it.id == activeBoardId } ?: boards.firstOrNull() }

/** SoundDeck module: a thin client of the Sound Deck Studio External control API v1, passed through the companion. */
class SoundDeckModule : Module {
    override val name = "sounddeck"
    private val _state = MutableStateFlow(DeckState())
    val state: StateFlow<DeckState> = _state

    @Volatile private var send: ((JSONObject) -> Unit)? = null
    private val rng = SecureRandom()
    private var seq = 0
    private val presses = ConcurrentHashMap<String, MutableList<String>>() // soundId -> open pressIds
    private val pending = ConcurrentHashMap<String, (JSONObject) -> Unit>()
    private val imageRequested = HashSet<String>()

    override fun onReady(ready: Ready, send: (JSONObject) -> Unit) {
        this.send = send
        _state.update { it.copy(status = ready.sounddeckStatus ?: "connected") }
    }

    override fun onDisconnected() {
        send = null; presses.clear(); pending.clear(); imageRequested.clear()
        _state.update { it.copy(voices = emptyList()) }
    }

    override fun onMessage(msg: JSONObject) {
        when (msg.optString("type")) {
            "welcome" -> msg.optJSONObject("state")?.let { st ->
                st.optJSONObject("library")?.let(::applyLibrary)
                st.optString("activeBoardId").takeIf { it.isNotEmpty() }?.let { id -> _state.update { it.copy(activeBoardId = id) } }
                st.optJSONArray("playback")?.let(::applyPlayback)
                st.optJSONObject("volumes")?.let(::applyVolumes)
            }
            "status" -> _state.update { it.copy(status = msg.optString("status", it.status)) }
            "result" -> pending.remove(msg.optString("id"))?.invoke(msg)
            "event" -> {
                val d = msg.opt("data")
                when (msg.optString("event")) {
                    "library.changed" -> { imageRequested.clear(); _state.update { it.copy(images = emptyMap()) }; (d as? JSONObject)?.let(::applyLibrary) }
                    "board.changed" -> (d as? JSONObject)?.let { j -> _state.update { it.copy(activeBoardId = j.optString("activeBoardId")) }; requestImages() }
                    "playback.changed" -> (d as? JSONArray)?.let(::applyPlayback)
                    "volumes.changed" -> (d as? JSONObject)?.let(::applyVolumes)
                }
            }
        }
    }

    private fun applyLibrary(lib: JSONObject) {
        val boards = lib.optJSONArray("boards")?.let { a -> (0 until a.length()).map { parseBoard(a.getJSONObject(it)) } } ?: emptyList()
        _state.update { it.copy(boards = boards, activeBoardId = lib.optString("activeBoardId").ifEmpty { it.activeBoardId }) }
        requestImages()
    }

    private fun applyPlayback(a: JSONArray) {
        val now = System.currentTimeMillis()
        val v = (0 until a.length()).map { a.getJSONObject(it) }.map {
            Voice(it.optString("soundId"), localStart(it.optLong("startedAt"), now), (it.optDouble("duration") * 1000).toLong(), it.optBoolean("loop"))
        }
        _state.update { it.copy(voices = v) }
    }

    private fun applyVolumes(j: JSONObject) {
        j.optJSONObject("soundboardVirtual")?.let { b -> _state.update { it.copy(volume = b.optDouble("value", 1.0).toFloat(), muted = b.optBoolean("muted")) } }
    }

    private fun requestImages() {
        val b = _state.value.active ?: return
        for (s in b.sounds) if (s.hasImage && imageRequested.add(s.id)) {
            command("sound.image", JSONObject().put("soundId", s.id)) { r ->
                val data = r.optJSONObject("data")?.optString("image", "").orEmpty().substringAfter("base64,", "")
                if (data.isNotEmpty()) runCatching {
                    val bytes = android.util.Base64.decode(data, android.util.Base64.DEFAULT)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }.getOrNull()?.let { bmp -> _state.update { it.copy(images = it.images + (s.id to bmp)) } }
            }
        }
    }

    private fun command(cmd: String, args: JSONObject = JSONObject(), onResult: ((JSONObject) -> Unit)? = null) {
        val s = send ?: return
        val id = "c${++seq}"
        if (onResult != null) pending[id] = onResult
        runCatching { s(JSONObject().put("type", "command").put("id", id).put("command", cmd).put("args", args)) }
    }

    // --- UI actions ---
    fun press(soundId: String, boardId: String?) {
        val pid = "p${++seq}-" + B64.enc(ByteArray(6).also(rng::nextBytes))
        presses.getOrPut(soundId) { mutableListOf() }.add(pid)
        command("sound.press", JSONObject().put("soundId", soundId).put("pressId", pid).apply { boardId?.let { put("boardId", it) } })
    }

    fun release(soundId: String) {
        val pid = presses[soundId]?.removeLastOrNull() ?: return
        command("sound.release", JSONObject().put("pressId", pid))
    }

    fun stopAll() = command("playback.stopAll")
    fun activateBoard(id: String) { _state.update { it.copy(activeBoardId = id) }; command("board.activate", JSONObject().put("boardId", id)); requestImages() }
    fun setVolume(v: Float) { _state.update { it.copy(volume = v) }; command("volume.set", JSONObject().put("bus", "soundboardVirtual").put("value", v.toDouble())) }

    companion object {
        fun parseBoard(j: JSONObject) = Board(j.optString("id"), j.optString("name"), j.optString("color"),
            j.optJSONArray("sounds")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.map { s ->
                Sound(s.optString("id"), s.optString("title"), s.optString("color"), s.optBoolean("hasImage")) } } ?: emptyList())

        /** Desktop clocks can differ from the phone's: trust startedAt only if it is within 5s of our clock, else assume it just started. */
        fun localStart(startedAt: Long, now: Long): Long = if (kotlin.math.abs(now - startedAt) < 5000) startedAt else now
    }
}
