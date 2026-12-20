package io.github.xmajorsavage.openobd2.transport

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Base class for transports that look like a serial byte stream (Bluetooth Classic SPP and
 * Wi-Fi TCP). Commands are terminated with CR and responses end with the ELM327 '>' prompt.
 */
abstract class StreamTransport(
    override val name: String,
    private val commandTimeoutMs: Long = 8_000,
) : ObdTransport {

    protected val state = MutableStateFlow(ConnectionState.DISCONNECTED)
    override val connectionState: StateFlow<ConnectionState> = state.asStateFlow()

    private val mutex = Mutex()
    private var input: InputStream? = null
    private var output: OutputStream? = null

    /** Opens the underlying link and returns its streams. Runs on [Dispatchers.IO]. */
    protected abstract fun openStreams(): Pair<InputStream, OutputStream>

    /** Closes the underlying link. */
    protected abstract fun closeStreams()

    override suspend fun connect() = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (state.value == ConnectionState.CONNECTED) return@withLock
            state.value = ConnectionState.CONNECTING
            try {
                val (i, o) = withTimeout(15_000) { openStreams() }
                input = i
                output = o
                state.value = ConnectionState.CONNECTED
            } catch (e: Exception) {
                runCatching { closeStreams() }
                state.value = ConnectionState.ERROR
                throw TransportException("Could not connect: " + (e.message ?: e.javaClass.simpleName), e)
            }
        }
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching { closeStreams() }
            input = null
            output = null
            state.value = ConnectionState.DISCONNECTED
        }
    }

    override suspend fun sendCommand(cmd: String): String = withContext(Dispatchers.IO) {
        mutex.withLock {
            val i = input
            val o = output
            if (state.value != ConnectionState.CONNECTED || i == null || o == null) {
                throw TransportException("Not connected")
            }
            try {
                withTimeout(commandTimeoutMs) {
                    // Drop any stale bytes left over from a previous timed-out command.
                    while (i.available() > 0) i.read()
                    o.write((cmd.trim() + "\r").toByteArray(Charsets.US_ASCII))
                    o.flush()
                    val sb = StringBuilder()
                    while (true) {
                        val b = i.read()
                        if (b == -1) throw IOException("Adapter closed the connection")
                        val c = b.toChar()
                        if (c == '>') break
                        sb.append(c)
                    }
                    sb.toString()
                }
            } catch (e: Exception) {
                if (e is IOException) state.value = ConnectionState.ERROR
                throw TransportException("Command '" + cmd + "' failed: " + (e.message ?: e.javaClass.simpleName), e)
            }
        }
    }
}
