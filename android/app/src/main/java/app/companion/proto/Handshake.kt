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

/** Parsed `core.ready`. */
data class Ready(val modules: List<String>, val sounddeckStatus: String?, val companionVersion: String?, val protocol: Int?, val raw: JSONObject)

object Handshake {
    fun hmac(secret: ByteArray, data: String): String {
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(secret, "HmacSHA256"))
        return B64.enc(m.doFinal(data.toByteArray(Charsets.UTF_8)))
    }

    /** Phone side: challenge -> auth -> ready, verifying the companion's mac. Throws AuthFailed on mismatch. */
    fun client(inp: InputStream, out: OutputStream, secret: ByteArray, rng: SecureRandom = SecureRandom()): Ready {
        val ch = Framing.read(inp)
        if (ch.optString("module") != "core" || ch.optString("type") != "challenge") throw AuthFailed("expected challenge")
        val companionNonce = ch.optString("nonce").ifEmpty { throw AuthFailed("no nonce") }
        val phoneNonce = B64.enc(ByteArray(16).also(rng::nextBytes))
        Framing.write(out, JSONObject()
            .put("v", 1).put("module", "core").put("type", "auth")
            .put("nonce", phoneNonce).put("mac", hmac(secret, companionNonce)))
        val r = Framing.read(inp) // a wrong secret makes the companion close: EOF/IOException here
        if (r.optString("module") != "core" || r.optString("type") != "ready") throw AuthFailed("expected ready")
        val expected = hmac(secret, phoneNonce)
        if (!MessageDigest.isEqual(expected.toByteArray(), r.optString("mac").toByteArray())) throw AuthFailed("companion mac mismatch")
        val mods = r.optJSONArray("modules")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
        return Ready(mods, r.optJSONObject("sounddeck")?.optString("status"), r.optString("companionVersion").ifEmpty { null },
            if (r.has("v")) r.optInt("v") else null, r)
    }
}
