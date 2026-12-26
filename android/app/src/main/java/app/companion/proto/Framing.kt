package app.companion.proto

import org.json.JSONObject
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** `u32 big-endian length` + UTF-8 JSON object, max 1 MiB (docs/protocol.md). */
object Framing {
    const val MAX_FRAME = 1 shl 20

    fun write(out: OutputStream, msg: JSONObject) {
        val body = msg.toString().toByteArray(Charsets.UTF_8)
        if (body.size > MAX_FRAME) throw IOException("frame too large: ${body.size}")
        val n = body.size
        // One write so a frame is never interleaved on a shared stream.
        out.write(byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte()) + body)
        out.flush()
    }

    /** Sealed (v2) when [seal] is set: one write per frame either way. */
    fun write(out: OutputStream, msg: JSONObject, seal: Sealer?) {
        if (seal == null) return write(out, msg)
        out.write(seal.seal(msg.toString().toByteArray(Charsets.UTF_8))); out.flush()
    }

    /** Opened (v2) when [open] is set; IntegrityFailed on a tampered/replayed/reordered frame. */
    fun read(inp: InputStream, open: Opener?): JSONObject {
        if (open == null) return read(inp)
        val d = DataInputStream(inp)
        val n = d.readInt()
        if (n < 16 || n > MAX_FRAME + 16) throw IOException("bad frame length $n")
        val buf = ByteArray(n)
        d.readFully(buf)
        val len = byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte())
        return JSONObject(String(open.open(len, buf), Charsets.UTF_8))
    }

    /** Blocks; EOFException when the peer closed, IOException on a bad frame. */
    fun read(inp: InputStream): JSONObject {
        val d = DataInputStream(inp)
        val n = d.readInt()
        if (n < 0 || n > MAX_FRAME) throw IOException("bad frame length $n")
        val buf = ByteArray(n)
        d.readFully(buf)
        return JSONObject(String(buf, Charsets.UTF_8))
    }
}
