package app.companion.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.companion.proto.B64
import app.companion.proto.Module
import app.companion.proto.Ready
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject

/** What the PC is playing (protocol module "media", docs/protocol.md). [supported] is false on non-Windows PCs. */
data class MediaState(
    val supported: Boolean = true,
    val available: Boolean = false,
    val playing: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val volume: Float = 0f,
    val coverId: String? = null,
    val cover: Bitmap? = null,
    /** Dominant cover colour (ARGB) for the TV backlight; null = no cover yet. */
    val glow: Int? = null,
)

class MediaModule(
    private val decode: (ByteArray) -> Pair<Bitmap, Int>? = ::decodeCover,
) : Module {
    override val name = "media"
    private val _state = MutableStateFlow(MediaState())
    val state: StateFlow<MediaState> = _state
    @Volatile private var send: ((JSONObject) -> Unit)? = null
    // covers arrive once per track; keep a few so prev/next don't need a resend
    private val covers = object : LinkedHashMap<String, Pair<Bitmap, Int>>(8, .75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Pair<Bitmap, Int>>?) = size > 6
    }

    override fun onReady(ready: Ready, send: (JSONObject) -> Unit) {
        this.send = send
        val st = ready.raw.optJSONObject("media")?.optString("status")
        _state.update { it.copy(supported = st == null || st == "connected") }
    }

    override fun onDisconnected() {
        send = null
        _state.update { it.copy(available = false, playing = false) }
    }

    override fun onMessage(msg: JSONObject) {
        when (msg.optString("type")) {
            "cover" -> {
                val id = msg.optString("coverId").ifEmpty { return }
                val c = runCatching { decode(B64.dec(msg.optString("data"))) }.getOrNull() ?: return
                synchronized(covers) { covers[id] = c }
                _state.update { if (it.coverId == id) it.copy(cover = c.first, glow = c.second) else it }
            }
            "state" -> {
                val id = msg.optString("coverId").takeIf { !msg.isNull("coverId") && it.isNotEmpty() }
                val c = id?.let { synchronized(covers) { covers[it] } }
                _state.update {
                    it.copy(available = msg.optBoolean("available"), playing = msg.optBoolean("playing"), title = msg.optString("title"),
                        artist = msg.optString("artist"), volume = msg.optDouble("volume", 0.0).toFloat().coerceIn(0f, 1f),
                        coverId = id, cover = c?.first ?: if (id == it.coverId) it.cover else null, glow = c?.second ?: if (id == it.coverId) it.glow else null)
                }
            }
        }
    }

    private fun command(cmd: String, value: Float? = null) {
        val s = send ?: return
        runCatching { s(JSONObject().put("type", "command").put("command", cmd).apply { value?.let { put("value", it.toDouble()) } }) }
    }

    fun toggle() { _state.update { it.copy(playing = !it.playing) }; command("media.toggle") } // optimistic; next state corrects it
    fun next() = command("media.next")
    fun prev() = command("media.prev")
    fun setVolume(v: Float) { val x = v.coerceIn(0f, 1f); _state.update { it.copy(volume = x) }; command("media.volume", x) }
}

private fun decodeCover(b: ByteArray): Pair<Bitmap, Int>? {
    val bmp = BitmapFactory.decodeByteArray(b, 0, b.size) ?: return null
    val small = Bitmap.createScaledBitmap(bmp, 16, 16, true)
    val px = IntArray(256).also { small.getPixels(it, 0, 16, 0, 0, 16, 16) }
    return bmp to dominantColor(px)
}

/**
 * Backlight colour of a cover: average of the pixels weighted by saturation x brightness, so a grey
 * frame around a vivid cover does not wash it out. Lifted to a minimum brightness so the glow shows.
 */
fun dominantColor(px: IntArray): Int {
    var r = 0.0; var g = 0.0; var b = 0.0; var w = 0.0
    for (p in px) {
        val pr = (p shr 16 and 255) / 255.0; val pg = (p shr 8 and 255) / 255.0; val pb = (p and 255) / 255.0
        val mx = maxOf(pr, pg, pb); val mn = minOf(pr, pg, pb)
        val sat = if (mx == 0.0) 0.0 else (mx - mn) / mx
        val k = sat * sat * mx + 1e-3
        r += pr * k; g += pg * k; b += pb * k; w += k
    }
    r /= w; g /= w; b /= w
    val mx = maxOf(r, g, b)
    if (mx > 0 && mx < 0.7) { val f = 0.7 / mx; r *= f; g *= f; b *= f }
    fun c(x: Double) = (x.coerceIn(0.0, 1.0) * 255).toInt()
    return (0xFF shl 24) or (c(r) shl 16) or (c(g) shl 8) or c(b)
}
