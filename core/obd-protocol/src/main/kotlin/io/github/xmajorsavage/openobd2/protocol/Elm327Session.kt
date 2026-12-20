package io.github.xmajorsavage.openobd2.protocol

import io.github.xmajorsavage.openobd2.transport.ObdTransport
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Problem reported by the adapter or the vehicle bus. */
enum class ObdError(val message: String) {
    NO_DATA("The vehicle did not answer this request (NO DATA)."),
    UNABLE_TO_CONNECT("The adapter could not connect to the vehicle bus (UNABLE TO CONNECT)."),
    BUS_INIT_ERROR("Bus initialisation failed (BUS INIT: ERROR)."),
    BUS_BUSY("The vehicle bus is busy (BUS BUSY)."),
    CAN_ERROR("CAN bus error reported by the adapter."),
    BUFFER_FULL("The adapter buffer is full."),
    STOPPED("The request was stopped by the adapter."),
    UNKNOWN_COMMAND("The adapter did not understand the command (?)."),
    ADAPTER_ERROR("The adapter reported an error."),
    EMPTY("The adapter returned nothing."),
}

/** Result of a single request. */
sealed class ObdResponse {
    /** Cleaned response lines (echo, prompt and blank lines removed). */
    abstract val lines: List<String>

    data class Ok(override val lines: List<String>) : ObdResponse() {
        val text: String get() = lines.joinToString(" ")
    }

    data class Error(val error: ObdError, override val lines: List<String> = emptyList()) : ObdResponse()
}

data class InitResult(
    val success: Boolean,
    val adapterId: String?,
    val voltage: Double?,
    val protocol: String?,
    val log: List<String>,
)

/**
 * Talks to an ELM327 adapter over an [ObdTransport]: initialisation, response
 * clean-up and error detection. All commands are serialised through a mutex
 * because an ELM327 can only handle one request at a time.
 */
class Elm327Session(val transport: ObdTransport) {

    private val mutex = Mutex()

    /** Sends a raw command and returns the cleaned response. */
    suspend fun send(command: String): ObdResponse = mutex.withLock { sendLocked(command) }

    /** Runs a block of commands atomically while holding the session mutex. */
    suspend fun <T> withExclusiveAccess(block: suspend (sendRaw: suspend (String) -> ObdResponse) -> T): T =
        mutex.withLock { block(::sendLocked) }

    private suspend fun sendLocked(command: String): ObdResponse {
        val raw = transport.sendCommand(command)
        val lines = cleanResponse(raw, command)
        if (lines.isEmpty()) return ObdResponse.Error(ObdError.EMPTY)
        detectError(lines)?.let { return ObdResponse.Error(it, lines) }
        return ObdResponse.Ok(lines)
    }

    /**
     * Runs the standard adapter initialisation sequence.
     * Sends "0100" before "ATDP" so the adapter locks onto the vehicle's actual CAN/KWP
     * protocol and reports e.g. "ISO 15765-4 (CAN 11/500)" instead of just "AUTO".
     */
    suspend fun initialize(): InitResult = mutex.withLock {
        val log = mutableListOf<String>()
        var ok = true
        for (cmd in INIT_COMMANDS) {
            val r = sendLocked(cmd)
            log += "$cmd -> " + when (r) {
                is ObdResponse.Ok -> r.text
                is ObdResponse.Error -> r.error.name
            }
            if (r is ObdResponse.Error) ok = false
        }
        val id = log.firstOrNull { it.startsWith("ATZ") }
            ?.substringAfter("-> ")
            ?.takeIf { it.isNotBlank() && !it.contains('_') }
        val voltage = readVoltageLocked()
        // Trigger auto-protocol detection before reading ATDP
        sendLocked("0100")
        val rawProtocol = (sendLocked("ATDP") as? ObdResponse.Ok)?.text
        val protocol = rawProtocol?.let { formatProtocol(it) }
        InitResult(ok, id, voltage, protocol, log)
    }

    /** Reads the adapter supply voltage with ATRV, in volts. */
    suspend fun readVoltage(): Double? = mutex.withLock { readVoltageLocked() }

    private suspend fun readVoltageLocked(): Double? {
        val r = sendLocked("ATRV") as? ObdResponse.Ok ?: return null
        return parseVoltage(r.text)
    }

    companion object {
        val INIT_COMMANDS = listOf("ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATSP0")

        private val VOLTAGE_REGEX = Regex("(\\d+(?:\\.\\d+)?)\\s*V", RegexOption.IGNORE_CASE)

        fun parseVoltage(text: String): Double? =
            VOLTAGE_REGEX.find(text)?.groupValues?.get(1)?.toDoubleOrNull()

        /** Cleans an ATDP string such as "AUTO, ISO 15765-4 (CAN 11/500)" -> "ISO 15765-4 (CAN 11/500)". */
        fun formatProtocol(raw: String): String {
            val trimmed = raw.trim()
            return if (trimmed.startsWith("AUTO,", ignoreCase = true)) {
                trimmed.substringAfter(",").trim().ifEmpty { trimmed }
            } else {
                trimmed
            }
        }

        /**
         * Splits a raw ELM327 response into clean lines: removes the '>' prompt, NUL
         * characters, the echoed command and blank lines.
         */
        fun cleanResponse(raw: String, command: String? = null): List<String> {
            val cmd = command?.replace(" ", "")?.uppercase()
            return raw
                .replace("\u0000", "")
                .replace(">", "")
                .split('\r', '\n')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .filterNot { cmd != null && it.replace(" ", "").uppercase() == cmd }
        }

        fun detectError(lines: List<String>): ObdError? {
            val joined = lines.joinToString(" ").uppercase()
            return when {
                "NO DATA" in joined -> ObdError.NO_DATA
                "UNABLE TO CONNECT" in joined -> ObdError.UNABLE_TO_CONNECT
                "BUS INIT" in joined && "ERROR" in joined -> ObdError.BUS_INIT_ERROR
                "BUS BUSY" in joined -> ObdError.BUS_BUSY
                "CAN ERROR" in joined -> ObdError.CAN_ERROR
                "BUFFER FULL" in joined -> ObdError.BUFFER_FULL
                "STOPPED" in joined -> ObdError.STOPPED
                lines.any { it.trim() == "?" } -> ObdError.UNKNOWN_COMMAND
                joined.trim() == "ERROR" || "DATA ERROR" in joined || "FB ERROR" in joined -> ObdError.ADAPTER_ERROR
                else -> null
            }
        }

        /**
         * Extracts the data bytes that follow [marker] (e.g. [0x41, 0x0C]) from cleaned
         * response lines. Handles spaces on/off, CAN headers and ISO-TP multi-frame output.
         * Returns null if the marker is not found.
         */
        fun extractDataBytes(lines: List<String>, marker: List<Int>): List<Int>? =
            HexFrames.dataAfter(lines, marker)
    }
}
