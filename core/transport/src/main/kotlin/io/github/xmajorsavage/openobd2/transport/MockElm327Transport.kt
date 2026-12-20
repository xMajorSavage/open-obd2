package io.github.xmajorsavage.openobd2.transport

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * A software ELM327 + car simulator so the app can be tried without an adapter or a vehicle.
 *
 * Simulated vehicle: warm, idling engine with small random variations, two stored
 * fault codes (P0300, P0420) and one pending code (P0171). Mode 04 clears them.
 */
class MockElm327Transport(
    private val vin: String = DEFAULT_VIN,
    private val responseDelayMs: Long = 40,
    private val random: Random = Random.Default,
) : ObdTransport {

    override val name: String = "Mock simulator"

    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    override val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val mutex = Mutex()

    private var echo = true
    private var lineFeeds = true
    private var spaces = true
    private var headers = false

    private var storedDtcs = mutableListOf("P0300", "P0420")
    private var pendingDtcs = mutableListOf("P0171")

    /** Simulated adapter supply voltage. */
    var batteryVoltage: Double = 12.4
        private set

    val storedCodes: List<String> get() = storedDtcs.toList()
    val pendingCodes: List<String> get() = pendingDtcs.toList()

    override suspend fun connect() {
        _connectionState.value = ConnectionState.CONNECTING
        delay(responseDelayMs)
        resetSettings()
        _connectionState.value = ConnectionState.CONNECTED
    }

    override suspend fun disconnect() {
        _connectionState.value = ConnectionState.DISCONNECTED
    }

    override suspend fun sendCommand(cmd: String): String = mutex.withLock {
        if (_connectionState.value != ConnectionState.CONNECTED) {
            throw TransportException("Mock adapter is not connected")
        }
        delay(responseDelayMs)
        val clean = cmd.replace(" ", "").uppercase()
        val body = respond(clean)
        buildString {
            if (echo) {
                append(clean)
                append('\r')
            }
            append(body)
        }
    }

    private fun resetSettings() {
        echo = true
        lineFeeds = true
        spaces = true
        headers = false
    }

    private fun respond(c: String): String = when {
        c == "ATZ" || c == "ATD" -> {
            resetSettings()
            lines("ELM327 v1.5")
        }
        c == "ATI" -> lines("ELM327 v1.5")
        c == "AT@1" -> lines("OBDII to RS232 Interpreter")
        c == "ATE0" -> { echo = false; lines("OK") }
        c == "ATE1" -> { echo = true; lines("OK") }
        c == "ATL0" -> { lineFeeds = false; lines("OK") }
        c == "ATL1" -> { lineFeeds = true; lines("OK") }
        c == "ATS0" -> { spaces = false; lines("OK") }
        c == "ATS1" -> { spaces = true; lines("OK") }
        c == "ATH0" -> { headers = false; lines("OK") }
        c == "ATH1" -> { headers = true; lines("OK") }
        c == "ATSP0" -> lines("OK")
        c.startsWith("ATSP") -> lines("OK")
        c == "ATDP" -> lines("AUTO, ISO 15765-4 (CAN 11/500)")
        c == "ATDPN" -> lines("A6")
        c == "ATRV" -> lines(String.format(java.util.Locale.US, "%.1fV", batteryVoltage + jitter(0.1)))
        c.startsWith("AT") -> lines("OK") // other AT commands are accepted
        c == "03" -> dtcResponse("43", storedDtcs)
        c == "07" -> dtcResponse("47", pendingDtcs)
        c == "0A" -> dtcResponse("4A", emptyList())
        c == "04" -> {
            storedDtcs.clear()
            pendingDtcs.clear()
            lines("44")
        }
        c.startsWith("01") && c.length == 4 -> mode01(c.substring(2))
        c == "0902" -> vinResponse()
        c == "0900" -> lines(hexLine(listOf(0x49, 0x00, 0x55, 0x40, 0x00, 0x00)))
        c.startsWith("09") -> lines("NO DATA")
        else -> lines("?")
    }

    private fun mode01(pid: String): String {
        val data: List<Int> = when (pid) {
            "00" -> listOf(0xBE, 0x1F, 0xA8, 0x13)
            "04" -> listOf(pct(22.0 + jitter(3.0))) // engine load
            "05" -> listOf((89 + jitter(1.5)).roundToInt() + 40) // coolant ~89 C
            "0B" -> listOf((35 + jitter(2.0)).roundToInt()) // MAP kPa
            "0C" -> { // RPM ~ 800 idle
                val rpm = 800 + jitter(60.0)
                val raw = (rpm * 4).roundToInt()
                listOf(raw shr 8, raw and 0xFF)
            }
            "0D" -> listOf(0) // speed
            "0F" -> listOf(28 + 40) // intake air 28 C
            "11" -> listOf(pct(14.5 + jitter(1.5))) // throttle
            "42" -> { // control module voltage
                val raw = ((batteryVoltage + jitter(0.05)) * 1000).roundToInt()
                listOf(raw shr 8, raw and 0xFF)
            }
            else -> return lines("NO DATA")
        }
        val pidByte = pid.toInt(16)
        return lines(hexLine(listOf(0x41, pidByte) + data))
    }

    private fun dtcResponse(prefix: String, codes: List<String>) =
        lines(hexLine(listOf(prefix.toInt(16), codes.size) + codes.flatMap { encodeDtc(it) }))

    private fun vinResponse(): String {
        val bytes = vin.map { it.code }
        val payload = listOf(0x49, 0x02, 0x01) + bytes
        val sep = if (spaces) " " else ""
        val head = if (headers) (if (spaces) "7E8 " else "7E8") else ""
        val out = mutableListOf<String>()
        out += "%03X".format(payload.size)
        payload.chunked(6).forEachIndexed { index, chunk ->
            out += head + "$index:" + sep + chunk.joinToString(sep) { "%02X".format(it) }
        }
        return lines(*out.toTypedArray())
    }

    private fun hexLine(bytes: List<Int>): String {
        val sep = if (spaces) " " else ""
        val head = if (headers) "7E8" + sep else ""
        return head + bytes.joinToString(sep) { "%02X".format(it and 0xFF) }
    }

    private fun lines(vararg parts: String): String {
        val eol = if (lineFeeds) "\r\n" else "\r"
        return parts.joinToString(eol) + eol + eol
    }

    private fun jitter(amount: Double) = (random.nextDouble() * 2 - 1) * amount

    private fun pct(v: Double) = (v.coerceIn(0.0, 100.0) * 255 / 100).roundToInt()

    companion object {
        const val DEFAULT_VIN = "JMZBM123456789012"

        /** Encodes a J2012 code such as "P0300" into its two-byte representation. */
        fun encodeDtc(code: String): List<Int> {
            val system = "PCBU".indexOf(code[0].uppercaseChar())
            require(system >= 0 && code.length == 5) { "Bad DTC $code" }
            val d1 = code[1].digitToInt()
            val b1 = (system shl 6) or (d1 shl 4) or code[2].digitToInt(16)
            val b2 = code.substring(3).toInt(16)
            return listOf(b1, b2)
        }
    }
}
