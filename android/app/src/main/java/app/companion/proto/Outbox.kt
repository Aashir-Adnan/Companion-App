package app.companion.proto

import org.json.JSONObject
import java.io.IOException
import java.security.SecureRandom

/**
 * Phone -> PC commands across transport switches (Wi-Fi <-> Bluetooth). With a PC that acks
 * (`ready.ack`, v2 desktops) every command gets a `mid`; the PC acks on receipt and runs each mid
 * once (desktop session.rs). Unacked commands are replayed on the next link, oldest first, so a
 * switch neither drops nor duplicates them. A command sent while no link is up waits up to
 * [ttlMs]; older ones are dropped and counted rather than fired late (a stale "accept" must not
 * fire seconds after the user gave up). With older desktops commands go out once, untracked, as before.
 */
class Outbox(private val ttlMs: Long = 10_000, private val now: () -> Long = System::currentTimeMillis) {
    private class Item(val module: String, val payload: JSONObject, val at: Long, var mid: String? = null)

    private val epoch = B64.enc(ByteArray(6).also { SecureRandom().nextBytes(it) }) // mids stay unique across app restarts
    private var seq = 0L
    private var session: Session? = null
    private var acks = false
    private val waiting = ArrayList<Item>() // oldest first: sent-but-unacked, then not yet sent
    /** Commands given up on (expired without a link). */
    var dropped = 0; private set

    @Synchronized fun send(module: String, payload: JSONObject) {
        if (payload.optString("type") != "command") { session?.let { s -> runCatching { s.send(module, payload) } }; return } // only commands are tracked
        expire()
        val item = Item(module, payload, now())
        waiting += item
        transmit(item)
    }

    /** A new authenticated link: replay what is waiting. */
    @Synchronized fun attach(s: Session, acks: Boolean) {
        session = s; this.acks = acks
        expire()
        if (!acks) waiting.removeAll { (it.mid != null).also { d -> if (d) dropped++ } } // no dedupe on this PC: a replay could run twice
        waiting.toList().forEach(::transmit)
    }

    @Synchronized fun detach(s: Session) { if (session === s) session = null }

    @Synchronized fun acked(mid: String) { waiting.removeAll { it.mid == mid } }

    /** The link is really down (not a switch): give up on everything waiting. Returns how many. */
    @Synchronized fun clear(): Int { val n = waiting.size; dropped += n; waiting.clear(); return n }

    @Synchronized fun pending(): Int = waiting.size

    private fun expire() {
        val t = now()
        waiting.removeAll { (t - it.at > ttlMs).also { d -> if (d) dropped++ } }
    }

    private fun transmit(item: Item) {
        val s = session ?: return
        if (acks) {
            val mid = item.mid ?: "$epoch-${++seq}".also { item.mid = it }
            item.payload.put("mid", mid)
        }
        try {
            s.send(item.module, item.payload)
            if (!acks) waiting.remove(item) // untracked: sent once
        } catch (_: IOException) {} // link dying: stays waiting for the next one
    }
}
