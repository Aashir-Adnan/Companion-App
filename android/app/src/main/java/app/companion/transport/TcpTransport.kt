package app.companion.transport

import java.net.InetSocketAddress
import java.net.Socket

/** Dev transport: host:port of the mock/desktop TCP listener. */
class TcpTransport(private val host: String, private val port: Int) : Transport {
    override val name = "tcp"
    override fun open(): Connection {
        val s = Socket()
        s.tcpNoDelay = true
        s.connect(InetSocketAddress(host, port), 4000)
        return StreamConnection(s.getInputStream(), s.getOutputStream()) { s.close() }
    }
}
