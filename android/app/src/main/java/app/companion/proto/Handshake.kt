package app.companion.proto

import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream

object B64 {
    fun enc(b: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(b)
    fun dec(s: String): ByteArray = Base64.getUrlDecoder().decode(s)
}

class AuthFailed(msg: String) : IOException(msg)

/** Parsed `core.ready`. [ack]: the companion acks commands with a `mid` and drops duplicates (v2 desktops). */
data class Ready(val modules: List<String>, val sounddeckStatus: String?, val companionVersion: String?, val protocol: Int?, val raw: JSONObject,
                 val ack: Boolean = false, val encrypted: Boolean = false)

/** A finished handshake: the ready and, for v2, the channel every later frame goes through. */
class Handshaken(val ready: Ready, val seal: Sealer?, val open: Opener?)

object Handshake {
    fun hmac(secret: ByteArray, data: String): String {
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(secret, "HmacSHA256"))
        return B64.enc(m.doFinal(data.toByteArray(Charsets.UTF_8)))
    }

    /** Phone side, legacy-compatible entry used by older callers/tests: same as [connect] without a secure requirement. */
    fun client(inp: InputStream, out: OutputStream, secret: ByteArray, rng: SecureRandom = SecureRandom()): Ready =
        connect(inp, out, secret, requireSecure = false, rng = rng).ready

    /**
     * Phone side: challenge -> auth -> ready. Uses the v2 encrypted channel whenever the companion offers it.
     * Without the offer it falls back to the v1 HMAC-only handshake, but only if ![requireSecure]
     * (Bluetooth to a v0.4.x desktop); Wi-Fi/TCP always pass requireSecure = true. Throws AuthFailed.
     */
    fun connect(inp: InputStream, out: OutputStream, secret: ByteArray, requireSecure: Boolean, rng: SecureRandom = SecureRandom()): Handshaken {
        val ch = Framing.read(inp)
        if (ch.optString("module") != "core" || ch.optString("type") != "challenge") throw AuthFailed("expected challenge")
        val cn = ch.optString("nonce").ifEmpty { throw AuthFailed("no nonce") }
        val offered = ch.optJSONArray("secure")?.let { a -> (0 until a.length()).any { a.optString(it) == Crypto.SUITE } } == true
        val pn = B64.enc(ByteArray(16).also(rng::nextBytes))
        if (!offered) {
            if (requireSecure) throw AuthFailed("PC did not offer encryption")
            Framing.write(out, JSONObject().put("v", 1).put("module", "core").put("type", "auth").put("nonce", pn).put("mac", hmac(secret, cn)))
            val r = Framing.read(inp) // a wrong secret makes the companion close: EOF/IOException here
            if (r.optString("module") != "core" || r.optString("type") != "ready") throw AuthFailed("expected ready")
            val expected = hmac(secret, pn)
            if (!MessageDigest.isEqual(expected.toByteArray(), r.optString("mac").toByteArray())) throw AuthFailed("companion mac mismatch")
            return Handshaken(parse(r, false), null, null)
        }
        Framing.write(out, JSONObject().put("v", 2).put("module", "core").put("type", "auth").put("nonce", pn)
            .put("secure", Crypto.SUITE).put("mac", hmac(secret, Crypto.authMsg(cn, pn))))
        val (c2s, s2c) = Crypto.keys(secret, cn, pn)
        val seal = Sealer(c2s); val open = Opener(s2c)
        // A ready that decrypts proves the companion knows the secret and saw our fresh nonce.
        val r = try { Framing.read(inp, open) } catch (e: IntegrityFailed) { throw AuthFailed("companion failed the encrypted ready") }
        if (r.optString("module") != "core" || r.optString("type") != "ready") throw AuthFailed("expected ready")
        return Handshaken(parse(r, true), seal, open)
    }

    private fun parse(r: JSONObject, encrypted: Boolean): Ready {
        val mods = r.optJSONArray("modules")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
        return Ready(mods, r.optJSONObject("sounddeck")?.optString("status"), r.optString("companionVersion").ifEmpty { null },
            if (r.has("v")) r.optInt("v") else null, r, r.optBoolean("ack"), encrypted)
    }
}
