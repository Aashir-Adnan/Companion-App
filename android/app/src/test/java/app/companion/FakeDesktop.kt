package app.companion

import app.companion.proto.*
import app.companion.transport.Connection
import app.companion.transport.NetFail
import app.companion.transport.StreamConnection
import app.companion.transport.Transport
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import kotlin.concurrent.thread

/**
 * In-JVM stand-in for the desktop companion's v2 server side (mirror of desktop session.rs): challenge with the
 * suite, verify auth, sealed ready with ack:true, then ack every `mid` and run each mid once across all its
 * connections. One listener per "transport" so tests can cut one link and keep the other.
 */
class FakeDesktop(private val secret: ByteArray) {
    /** mids run, in order (a duplicate here = a command ran twice). */
    val executed: MutableList<String> = Collections.synchronizedList(ArrayList())
    private val seen = Collections.synchronizedSet(HashSet<String>())
    enum class Cut { None, BeforeRun, AfterRunBeforeAck }
    /** Per received (transport, mid): cut the link before it runs (lost in flight) or after it ran but before the ack got out. */
    @Volatile var cut: (String, String) -> Cut = { _, _ -> Cut.None }
    private val socks = Collections.synchronizedList(ArrayList<Socket>())

    inner class Listener(val transport: String) {
        val server = ServerSocket(0, 8, java.net.InetAddress.getLoopbackAddress())
        @Volatile var up = true
        private val mine = Collections.synchronizedList(ArrayList<Socket>())
        init { thread(isDaemon = true) { while (!server.isClosed) { val s = runCatching { server.accept() }.getOrNull() ?: break; mine += s; socks += s; thread(isDaemon = true) { serve(s, transport) } } } }
        /** Cut this link: open connections die, new ones fail like the real transport would. */
        fun down() { up = false; synchronized(mine) { mine.forEach { runCatching { it.close() } }; mine.clear() } }
        fun up() { up = true }
        fun transport(): Transport = object : Transport {
            override val name = this@Listener.transport
            override val requireSecure = name != "bluetooth"
            override fun open(): Connection {
                if (!up) throw if (name == "wifi") NetFail(NetFail.Kind.PcNotFound, "gone") else IOException("connect timed out")
                val s = Socket(); s.connect(InetSocketAddress(server.inetAddress, server.localPort), 2000)
                return StreamConnection(s.getInputStream(), s.getOutputStream()) { s.close() }
            }
        }
    }

    private fun serve(s: Socket, transport: String) {
        try {
            val inp = s.getInputStream(); val out = s.getOutputStream()
            val cn = B64.enc(ByteArray(16).also { java.security.SecureRandom().nextBytes(it) })
            Framing.write(out, JSONObject().put("v", 2).put("module", "core").put("type", "challenge").put("nonce", cn).put("secure", JSONArray(listOf(Crypto.SUITE))))
            val auth = Framing.read(inp)
            val pn = auth.getString("nonce")
            if (auth.optString("secure") != Crypto.SUITE || auth.getString("mac") != Handshake.hmac(secret, Crypto.authMsg(cn, pn))) { s.close(); return }
            val (c2s, s2c) = Crypto.keys(secret, cn, pn)
            val seal = Sealer(s2c); val open = Opener(c2s)
            val lock = Any()
            fun send(m: JSONObject) = synchronized(lock) { Framing.write(out, m, seal) }
            send(JSONObject().put("v", 2).put("module", "core").put("type", "ready").put("modules", JSONArray(listOf("media"))).put("ack", true))
            send(JSONObject().put("module", "media").put("type", "state").put("available", true).put("title", "Neon Tides").put("coverId", JSONObject.NULL))
            while (true) {
                val m = Framing.read(inp, open)
                val mid = m.optString("mid").ifEmpty { null } ?: continue
                val c = cut(transport, mid)
                if (c == Cut.BeforeRun) { s.close(); return }
                if (seen.add(mid)) executed += mid
                if (c == Cut.AfterRunBeforeAck) { s.close(); return }
                send(JSONObject().put("module", "core").put("type", "ack").put("mid", mid))
            }
        } catch (_: IOException) { runCatching { s.close() } }
    }

    fun close() = synchronized(socks) { socks.forEach { runCatching { it.close() } } }
}
