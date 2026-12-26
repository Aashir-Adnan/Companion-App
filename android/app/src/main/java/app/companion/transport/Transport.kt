package app.companion.transport

import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream

/** An open byte stream to the desktop companion. */
interface Connection : Closeable {
    val input: InputStream
    val output: OutputStream
}

/** Opens a byte-stream to the companion. open() blocks (call on Dispatchers.IO). */
interface Transport {
    val name: String
    fun open(): Connection
    /** Refuse the legacy unencrypted handshake (every transport but Bluetooth; docs/protocol.md). */
    val requireSecure: Boolean get() = true
}

/** Test/dev helper and base for stream-backed connections. */
class StreamConnection(
    override val input: InputStream,
    override val output: OutputStream,
    private val onClose: () -> Unit = {},
) : Connection {
    override fun close() {
        runCatching { input.close() }; runCatching { output.close() }; runCatching(onClose)
    }
}
