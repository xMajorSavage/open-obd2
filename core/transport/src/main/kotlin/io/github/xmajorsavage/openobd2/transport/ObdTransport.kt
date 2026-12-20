package io.github.xmajorsavage.openobd2.transport

import kotlinx.coroutines.flow.StateFlow

/** High-level state of a link to an OBD2 adapter. */
enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    ERROR,
}

/** Thrown when a transport cannot connect or loses its link mid-command. */
class TransportException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * A byte pipe to an ELM327-compatible OBD2 adapter.
 *
 * Implementations exist for the built-in simulator ([MockElm327Transport]),
 * Bluetooth Classic (SPP), Bluetooth Low Energy (GATT) and Wi-Fi (TCP).
 */
interface ObdTransport {
    /** Human-readable name of this transport, e.g. "Mock simulator". */
    val name: String

    /** Current connection state. */
    val connectionState: StateFlow<ConnectionState>

    /** Opens the link. Throws [TransportException] on failure. */
    suspend fun connect()

    /** Closes the link. Safe to call when already disconnected. */
    suspend fun disconnect()

    /**
     * Sends one ELM327 command (without the trailing carriage return) and returns the
     * raw adapter response up to, but not including, the '>' prompt.
     */
    suspend fun sendCommand(cmd: String): String
}
