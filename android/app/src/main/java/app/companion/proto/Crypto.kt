package app.companion.proto

import java.io.IOException
import java.nio.ByteBuffer
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** A frame failed its integrity check (tampered, replayed, reordered): the connection must close. */
class IntegrityFailed : IOException("frame failed its integrity check")

/**
 * v2 encrypted channel (docs/protocol.md), mirror of the desktop's protocol crate:
 * keys = HKDF-SHA256(ikm = pairing secret, salt = "kon2|cn|pn"), one key per direction;
 * each frame = u32 BE length + AES-256-GCM(json) with nonce = 4 zero bytes + u64 BE counter and
 * the length prefix as AAD. The receiver only accepts the next counter. JCA does the AEAD; HKDF is
 * RFC 5869 over JCA HmacSHA256 (Android has no HKDF API below 34). No toString: keys never reach a log.
 */
object Crypto {
    const val SUITE = "aes256gcm"

    fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, len: Int = 32): ByteArray {
        val prk = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(salt, "HmacSHA256")) }.doFinal(ikm)
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(prk, "HmacSHA256")) }
        val out = ByteArray(len); var t = ByteArray(0); var pos = 0; var i = 1
        while (pos < len) {
            mac.update(t); mac.update(info); mac.update(i.toByte()); t = mac.doFinal()
            val n = minOf(t.size, len - pos); System.arraycopy(t, 0, out, pos, n); pos += n; i++
        }
        return out
    }

    /** (phone->pc, pc->phone) keys. */
    fun keys(secret: ByteArray, cn: String, pn: String): Pair<ByteArray, ByteArray> {
        val salt = "kon2|$cn|$pn".toByteArray()
        return hkdf(secret, salt, "kon2 phone->pc".toByteArray()) to hkdf(secret, salt, "kon2 pc->phone".toByteArray())
    }

    /** What the v2 `auth.mac` covers. */
    fun authMsg(cn: String, pn: String) = "kon2-auth|$SUITE|$cn|$pn"

    internal fun nonce(n: Long) = ByteBuffer.allocate(12).putInt(0).putLong(n).array()
}

class Sealer(key: ByteArray) {
    private val k = SecretKeySpec(key, "AES")
    private var n = 0L
    /** Whole frame: length prefix + ciphertext||tag. */
    @Synchronized fun seal(plain: ByteArray): ByteArray {
        if (plain.size > Framing.MAX_FRAME) throw IOException("frame too large: ${plain.size}")
        val len = ByteBuffer.allocate(4).putInt(plain.size + 16).array()
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, k, GCMParameterSpec(128, Crypto.nonce(n))); updateAAD(len) }
        val ct = c.doFinal(plain); n++
        return len + ct
    }
}

class Opener(key: ByteArray) {
    private val k = SecretKeySpec(key, "AES")
    private var n = 0L
    @Synchronized fun open(len: ByteArray, ct: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, Crypto.nonce(n))); updateAAD(len) }
        val p = try { c.doFinal(ct) } catch (e: AEADBadTagException) { throw IntegrityFailed() }
        n++
        return p
    }
}
