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
 * A software ELM327 + car simulator so every feature of the app can be tested
 * without an adapter or a vehicle.
 *
 * Simulates:
 * - Standard OBD-II Mode 01 (auto-discovery 0100/0120/0140/0160, 0101 readiness, 30+ live sensors)
 * - Mode 02 Freeze Frame (P0300 snapshot)
 * - Mode 03 Stored (P0300, P0420), Mode 07 Pending (P0171), Mode 0A Permanent (P0420), Mode 04 Clear
 * - Mode 09 VIN (0902)
 * - Multi-module UDS (ATSH/ATCRA + Service 19 02 FF + Service 14 FF FF FF, including Renault SGW NRC 0x33 lock on 745/740)
 * - Custom Mode 22 profile PIDs
 */
class MockElm327Transport(
    private val vin: String = DEFAULT_VIN,
    private val responseDelayMs: Long = 25,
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
    private var txHeader = "7DF"
    private var rxFilter: String? = null
    private var protocolLocked = false

    private var storedDtcs = mutableListOf("P0300", "P0420")
    private var pendingDtcs = mutableListOf("P0171")
    private var permanentDtcs = mutableListOf("P0420")

    // Per-module UDS DTCs: Triple(code, ftb, statusByte)
    private val udsDtcs = mutableMapOf(
        "7E0" to mutableListOf(
            Triple("P0300", 0x00, 0x09), // Confirmed + TestFailed
            Triple("P0420", 0x00, 0x89), // Confirmed + TestFailed + WarningIndicator
        ),
        "740" to mutableListOf(
            Triple("C0035", 0x13, 0x0D), // Confirmed + Pending + TestFailed (Dacia ABS)
        ),
        "760" to mutableListOf(
            Triple("C0035", 0x13, 0x09), // Mazda ABS
        ),
        "745" to mutableListOf(
            Triple("U0140", 0x00, 0x08), // Dacia UCH (SGW-protected for clears)
        ),
    )

    /** Modules that simulate Renault/Dacia SGW blocking UDS Service 14 clears (NRC 0x33). */
    private val sgwLockedModules = setOf("745", "740")

    /** Modules on MS-CAN that a basic ELM327 cannot reach. */
    private val msCanModules = setOf("720", "726")

    /** Simulated adapter supply voltage. */
    var batteryVoltage: Double = 12.6
        private set

    val storedCodes: List<String> get() = storedDtcs.toList()
    val pendingCodes: List<String> get() = pendingDtcs.toList()
    val permanentCodes: List<String> get() = permanentDtcs.toList()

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
        if (responseDelayMs > 0) delay(responseDelayMs)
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
        txHeader = "7DF"
        rxFilter = null
        protocolLocked = false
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
        c == "ATCAF0" || c == "ATCAF1" -> lines("OK")
        c == "ATSP0" -> { protocolLocked = false; lines("OK") }
        c.startsWith("ATSP") -> { protocolLocked = true; lines("OK") }
        c.startsWith("ATSH") -> {
            txHeader = c.removePrefix("ATSH").ifEmpty { "7DF" }
            lines("OK")
        }
        c == "ATCRA" -> {
            rxFilter = null
            lines("OK")
        }
        c.startsWith("ATCRA") -> {
            rxFilter = c.removePrefix("ATCRA")
            lines("OK")
        }
        c == "ATDP" -> lines(if (protocolLocked) "AUTO, ISO 15765-4 (CAN 11/500)" else "AUTO")
        c == "ATDPN" -> lines(if (protocolLocked) "A6" else "A0")
        c == "ATRV" -> lines(String.format(java.util.Locale.US, "%.1fV", batteryVoltage + jitter(0.1)))
        c.startsWith("AT") -> lines("OK")

        // Standard OBD-II modes
        c == "03" -> { protocolLocked = true; dtcResponse("43", storedDtcs) }
        c == "07" -> { protocolLocked = true; dtcResponse("47", pendingDtcs) }
        c == "0A" -> { protocolLocked = true; dtcResponse("4A", permanentDtcs) }
        c == "04" -> {
            protocolLocked = true
            storedDtcs.clear()
            pendingDtcs.clear()
            udsDtcs["7E0"]?.clear()
            lines("44")
        }
        c.startsWith("01") && c.length == 4 -> {
            protocolLocked = true
            mode01(c.substring(2))
        }
        c.startsWith("02") && (c.length == 4 || c.length == 6) -> {
            protocolLocked = true
            mode02(c.substring(2, 4))
        }
        c == "0902" -> { protocolLocked = true; vinResponse() }
        c == "0900" -> { protocolLocked = true; lines(hexLine(listOf(0x49, 0x00, 0x55, 0x40, 0x00, 0x00))) }
        c.startsWith("09") -> lines("NO DATA")

        // UDS Service 19 (ReadDTCInformation) & Service 14 (ClearDiagnosticInformation)
        c.startsWith("1902") -> { protocolLocked = true; udsReadDtcs() }
        c.startsWith("14") -> { protocolLocked = true; udsClearDtcs() }
        c.startsWith("22") && c.length == 6 -> { protocolLocked = true; mode22(c.substring(2)) }

        else -> lines("?")
    }

    private fun mode01(pid: String): String {
        val data: List<Int> = when (pid) {
            // Supported PID bitmasks
            // 0100: supports 01, 04, 05, 06, 07, 0B, 0C, 0D, 0E, 0F, 10, 11, 14, 15, 1F, 20
            "00" -> bitmask(0x00, listOf(0x01, 0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x14, 0x15, 0x1F, 0x20))
            // 0120: supports 21, 23, 2C, 2E, 2F, 30, 31, 33, 3C, 40
            "20" -> bitmask(0x20, listOf(0x21, 0x23, 0x2C, 0x2E, 0x2F, 0x30, 0x31, 0x33, 0x3C, 0x40))
            // 0140: supports 42, 43, 44, 45, 46, 49, 4A, 5C, 5E (note: 0x60 NOT set, so discovery stops cleanly!)
            "40" -> bitmask(0x40, listOf(0x42, 0x43, 0x44, 0x45, 0x46, 0x49, 0x4A, 0x5C, 0x5E))

            // 0101 Readiness monitors:
            // Byte A: MIL on if storedDtcs not empty (0x80 | count)
            // Byte B: spark ignition (bit3=0), Misfire/Fuel/Comp supported (0x07), all complete (0x00)
            // Byte C: Catalyst(0), EVAP(2), O2(5), O2 Heater(6), EGR(7) supported -> 0b1110_0101 = 0xE5
            // Byte D: Catalyst incomplete (bit0=1) if P0420 stored -> 0x01 else 0x00
            "01" -> {
                val a = (if (storedDtcs.isNotEmpty()) 0x80 else 0x00) or (storedDtcs.size and 0x7F)
                val b = 0x07
                val cByte = 0xE5
                val d = if ("P0420" in storedDtcs) 0x01 else 0x00
                listOf(a, b, cByte, d)
            }
            "04" -> listOf(pct(22.0 + jitter(3.0))) // engine load
            "05" -> listOf((89 + jitter(1.5)).roundToInt() + 40) // coolant ~89 C
            "06" -> listOf(((1.5 + jitter(1.0) + 100.0) * 128.0 / 100.0).roundToInt().coerceIn(0, 255)) // STFT B1
            "07" -> listOf(((2.3 + jitter(0.5) + 100.0) * 128.0 / 100.0).roundToInt().coerceIn(0, 255)) // LTFT B1
            "0B" -> listOf((34 + jitter(2.0)).roundToInt()) // MAP kPa
            "0C" -> { // RPM ~ 780 idle
                val raw = ((780 + jitter(50.0)) * 4).roundToInt()
                listOf(raw shr 8, raw and 0xFF)
            }
            "0D" -> listOf(0) // speed
            "0E" -> listOf(((12.0 + jitter(1.5) + 64.0) * 2.0).roundToInt().coerceIn(0, 255)) // timing advance
            "0F" -> listOf(28 + 40) // intake air 28 C
            "10" -> { // MAF ~ 3.2 g/s
                val raw = ((3.2 + jitter(0.3)) * 100).roundToInt()
                listOf(raw shr 8, raw and 0xFF)
            }
            "11" -> listOf(pct(14.5 + jitter(1.5))) // throttle
            "14" -> listOf((0.45 * 200).roundToInt(), 128) // O2 S1
            "15" -> listOf((0.68 * 200).roundToInt(), 128) // O2 S2
            "1F" -> listOf(0x02, 0x58) // runtime 600 s
            "21" -> listOf(0x00, 0x2A) // distance with MIL 42 km
            "23" -> listOf(0x0E, 0x10) // fuel rail pressure 36000 kPa
            "2C" -> listOf(pct(12.0 + jitter(2.0))) // EGR
            "2E" -> listOf(pct(25.0)) // EVAP purge
            "2F" -> listOf(pct(64.0)) // fuel tank 64%
            "30" -> listOf(18) // warm-ups since clear
            "31" -> listOf(0x05, 0xDC) // 1500 km since clear
            "33" -> listOf(101) // baro 101 kPa
            "3C" -> { // catalyst temp ~ 420 C
                val raw = ((420 + jitter(10.0) + 40) * 10).roundToInt()
                listOf(raw shr 8, raw and 0xFF)
            }
            "42" -> { // control module voltage
                val raw = ((batteryVoltage + jitter(0.05)) * 1000).roundToInt()
                listOf(raw shr 8, raw and 0xFF)
            }
            "43" -> listOf(0x00, pct(26.0)) // absolute load
            "44" -> listOf(0x80, 0x00) // lambda 1.0
            "45" -> listOf(pct(4.5 + jitter(0.5))) // relative throttle
            "46" -> listOf(16 + 40) // ambient 16 C
            "49" -> listOf(pct(15.0)) // pedal D
            "4A" -> listOf(pct(7.5)) // pedal E
            "5C" -> listOf((92 + jitter(1.0)).roundToInt() + 40) // oil temp ~92 C
            "5E" -> { // fuel rate ~ 0.85 L/h
                val raw = ((0.85 + jitter(0.05)) * 20).roundToInt()
                listOf(raw shr 8, raw and 0xFF)
            }
            else -> return lines("NO DATA")
        }
        val pidByte = pid.toInt(16)
        return lines(hexLine(listOf(0x41, pidByte) + data))
    }

    private fun mode02(pid: String): String {
        if (storedDtcs.isEmpty()) return lines("NO DATA")
        val data: List<Int> = when (pid) {
            "02" -> encodeDtc(storedDtcs.first())
            "04" -> listOf(pct(68.0)) // engine load 68%
            "05" -> listOf(91 + 40) // coolant 91 C
            "06" -> listOf(((4.7 + 100.0) * 128.0 / 100.0).roundToInt()) // STFT +4.7%
            "07" -> listOf(((6.2 + 100.0) * 128.0 / 100.0).roundToInt()) // LTFT +6.2%
            "0B" -> listOf(78) // MAP 78 kPa
            "0C" -> { val raw = 2850 * 4; listOf(raw shr 8, raw and 0xFF) } // 2850 rpm
            "0D" -> listOf(72) // 72 km/h
            "0F" -> listOf(31 + 40) // intake air 31 C
            "11" -> listOf(pct(42.0)) // throttle 42%
            else -> return lines("NO DATA")
        }
        val pidByte = pid.toInt(16)
        return lines(hexLine(listOf(0x42, pidByte, 0x00) + data))
    }

    private fun udsReadDtcs(): String {
        if (txHeader in msCanModules) return lines("NO DATA")
        val list = udsDtcs[txHeader].orEmpty()
        val payload = mutableListOf(0x59, 0x02, 0xFF)
        for ((code, ftb, status) in list) {
            val (b0, b1) = encodeDtc(code)
            payload += b0
            payload += b1
            payload += ftb
            payload += status
        }
        if (payload.size <= 7) {
            return lines(hexLine(payload))
        }
        return multiFrameResponse(payload)
    }

    private fun udsClearDtcs(): String {
        if (txHeader in msCanModules) return lines("NO DATA")
        if (txHeader in sgwLockedModules) {
            return lines(hexLine(listOf(0x7F, 0x14, 0x33)))
        }
        udsDtcs[txHeader]?.clear()
        if (txHeader == "7E0") {
            storedDtcs.clear()
            pendingDtcs.clear()
        }
        return lines(hexLine(listOf(0x54)))
    }

    private fun mode22(did: String): String {
        if (txHeader in msCanModules) return lines("NO DATA")
        val b0 = did.substring(0, 2).toInt(16)
        val b1 = did.substring(2, 4).toInt(16)
        val data: List<Int> = when (did) {
            "F40C" -> { val raw = ((780 + jitter(40.0)) * 4).roundToInt(); listOf(raw shr 8, raw and 0xFF) }
            "F405" -> listOf(89 + 40)
            "2B06", "2201" -> listOf(0x00, 0x00)
            "D100" -> listOf((batteryVoltage * 10).roundToInt())
            else -> return lines("7F 22 31")
        }
        return lines(hexLine(listOf(0x62, b0, b1) + data))
    }

    private fun dtcResponse(prefix: String, codes: List<String>) =
        lines(hexLine(listOf(prefix.toInt(16), codes.size) + codes.flatMap { encodeDtc(it) }))

    private fun vinResponse(): String {
        val bytes = vin.map { it.code }
        return multiFrameResponse(listOf(0x49, 0x02, 0x01) + bytes)
    }

    private fun multiFrameResponse(payload: List<Int>): String {
        val sep = if (spaces) " " else ""
        val head = if (headers) (if (spaces) "7E8 " else "7E8") else ""
        val out = mutableListOf<String>()
        out += "%03X".format(payload.size)
        payload.chunked(6).forEachIndexed { index, chunk ->
            out += head + "$index:" + sep + chunk.joinToString(sep) { "%02X".format(it and 0xFF) }
        }
        return lines(*out.toTypedArray())
    }

    private fun bitmask(base: Int, supported: List<Int>): List<Int> {
        var mask = 0L
        for (pid in supported) {
            val idx = pid - base - 1
            if (idx in 0..31) mask = mask or (1L shl (31 - idx))
        }
        return listOf(
            ((mask ushr 24) and 0xFF).toInt(),
            ((mask ushr 16) and 0xFF).toInt(),
            ((mask ushr 8) and 0xFF).toInt(),
            (mask and 0xFF).toInt(),
        )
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
