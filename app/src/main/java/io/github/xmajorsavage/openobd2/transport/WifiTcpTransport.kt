package io.github.xmajorsavage.openobd2.transport

import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

/** Wi-Fi ELM327 adapter reached over TCP. Most use 192.168.0.10 port 35000. */
class WifiTcpTransport(
    private val host: String = DEFAULT_HOST,
    private val port: Int = DEFAULT_PORT,
) : StreamTransport("Wi-Fi: " + host + ":" + port) {

    private var socket: Socket? = null

    override fun openStreams(): Pair<InputStream, OutputStream> {
        val s = Socket()
        socket = s
        s.connect(InetSocketAddress(host, port), 10_000)
        s.soTimeout = 10_000
        s.tcpNoDelay = true
        return s.getInputStream() to s.getOutputStream()
    }

    override fun closeStreams() {
        socket?.close()
        socket = null
    }

    companion object {
        const val DEFAULT_HOST = "192.168.0.10"
        const val DEFAULT_PORT = 35000
    }
}
