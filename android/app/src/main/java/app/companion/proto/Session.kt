package app.companion.proto

import app.companion.transport.Connection
import org.json.JSONObject

/** A feature module (SoundDeck now; Claude status, Spotify... later). Register in [Session.modules]. */
interface Module {
    val name: String
    fun onReady(ready: Ready, send: (JSONObject) -> Unit) {}
    fun onMessage(msg: JSONObject) {}
    fun onDisconnected() {}
}

/**
 * One authenticated connection. Blocking: run() reads frames until the stream ends.
 * Messages for unknown modules are ignored (protocol: future modules).
 */
class Session(private val conn: Connection, private val modules: Map<String, Module>) {
    private val lock = Any()

    fun send(module: String, payload: JSONObject) {
        payload.put("v", 1).put("module", module)
        synchronized(lock) { Framing.write(conn.output, payload) }
    }

    fun close() = conn.close()

    /** Handshake then pump. [onReady] runs after verification. Always returns via exception on end. */
    fun run(secret: ByteArray, onReady: (Ready) -> Unit) {
        try {
            val ready = Handshake.client(conn.input, conn.output, secret)
            onReady(ready)
            for ((n, m) in modules) if (n in ready.modules) m.onReady(ready) { send(n, it) }
            while (true) dispatch(Framing.read(conn.input))
        } finally {
            conn.close()
            modules.values.forEach { runCatching { it.onDisconnected() } }
        }
    }

    internal fun dispatch(msg: JSONObject) {
        val name = msg.optString("module")
        if (name == "core") return // update/other core messages: none handled in v1
        modules[name]?.onMessage(msg)
    }
}
