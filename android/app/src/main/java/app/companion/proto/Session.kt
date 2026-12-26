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
 * One authenticated connection. Blocking: [run] (or [handshake] then [pump]) reads frames until the stream ends.
 * Messages for unknown modules are ignored (protocol: future modules).
 * With an [outbox], module sends go through it (acked, replayed on the next link). With
 * [notifyDisconnect] false the owner decides when modules hear onDisconnected (a quick transport
 * switch keeps their state and sends instead of resetting them).
 */
class Session(private val conn: Connection, private val modules: Map<String, Module>,
              private val outbox: Outbox? = null, private val notifyDisconnect: Boolean = true) {
    private val lock = Any()
    @Volatile private var seal: Sealer? = null
    private var open: Opener? = null
    @Volatile var ready: Ready? = null; private set

    fun send(module: String, payload: JSONObject) {
        payload.put("v", if (seal != null) 2 else 1).put("module", module)
        synchronized(lock) { Framing.write(conn.output, payload, seal) }
    }

    fun close() = conn.close()

    /** Authenticate. [requireSecure]: refuse a PC without the v2 encrypted channel (every transport but Bluetooth). */
    fun handshake(secret: ByteArray, requireSecure: Boolean): Ready {
        val h = try { Handshake.connect(conn.input, conn.output, secret, requireSecure) } catch (e: Exception) { conn.close(); throw e }
        seal = h.seal; open = h.open; ready = h.ready
        return h.ready
    }

    /** After [handshake]: hand modules the link, then dispatch until the stream ends (always via exception). */
    fun pump(onReady: (Ready) -> Unit) {
        val ready = checkNotNull(ready) { "handshake first" }
        try {
            onReady(ready)
            outbox?.attach(this, ready.ack)
            for ((n, m) in modules) if (n in ready.modules) m.onReady(ready) { p -> outbox?.send(n, p) ?: send(n, p) }
            while (true) dispatch(Framing.read(conn.input, open))
        } finally {
            conn.close()
            outbox?.detach(this)
            if (notifyDisconnect) modules.values.forEach { runCatching { it.onDisconnected() } }
        }
    }

    /** Handshake then pump. [onReady] runs after verification. Always returns via exception on end. */
    fun run(secret: ByteArray, requireSecure: Boolean = false, onReady: (Ready) -> Unit) {
        try { handshake(secret, requireSecure) } catch (e: Exception) {
            if (notifyDisconnect) modules.values.forEach { runCatching { it.onDisconnected() } }
            throw e
        }
        pump(onReady)
    }

    internal fun dispatch(msg: JSONObject) {
        val name = msg.optString("module")
        if (name == "core") { if (msg.optString("type") == "ack") outbox?.acked(msg.optString("mid")); return }
        modules[name]?.onMessage(msg)
    }
}
