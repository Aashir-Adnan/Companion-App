package app.companion.transport

import java.io.EOFException
import java.net.SocketTimeoutException

object BtErrors {
    /** Pairing-QR MAC in any common form (aa:bb.., AA-BB.., AABBCC.., {..}) -> "AA:BB:CC:DD:EE:FF", or null. */
    fun normalizeMac(s: String): String? {
        val hex = s.trim().trim('{', '}').filter { it != ':' && it != '-' }
        if (hex.length != 12 || !hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
        return hex.uppercase().chunked(2).joinToString(":")
    }

    /** Short human reason for a failed connect/handshake. */
    fun describe(e: Throwable): String {
        val m = (e.message ?: "").lowercase()
        return when {
            e is SecurityException -> "no Bluetooth permission"
            e is SocketTimeoutException || "timed out" in m || "timeout" in m && "read failed" !in m -> "connect timed out"
            "service discovery failed" in m || "sdp" in m -> "service not found (SDP)"
            "refused" in m -> "refused"
            "bluetooth off" in m -> "Bluetooth off"
            e is EOFException -> "closed by PC (auth failed?)"
            "read failed" in m || "ret: -1" in m -> "connection closed (is the PC app listening?)"
            "auth" in m || "mac mismatch" in m -> "auth failed"
            m.isEmpty() -> e.javaClass.simpleName
            else -> e.message!!.take(80)
        }
    }
}
