package io.github.xmajorsavage.openobd2.protocol

/** Which OBD-II service a fault code came from. */
enum class DtcKind(val command: String, val responseByte: Int, val label: String) {
    STORED("03", 0x43, "Stored"),
    PENDING("07", 0x47, "Pending"),
    PERMANENT("0A", 0x4A, "Permanent"),
}

/** SAE J2012 diagnostic trouble code decoder for Mode 03 / 07 / 0A responses. */
object DtcParser {

    private const val SYSTEMS = "PCBU"

    /** Decodes one two-byte DTC, e.g. [0x03, 0x00] -> "P0300". Returns null for 00 00 padding. */
    fun decodePair(a: Int, b: Int): String? {
        if (a == 0 && b == 0) return null
        val system = SYSTEMS[(a shr 6) and 0x03]
        val d1 = (a shr 4) and 0x03
        val d2 = a and 0x0F
        return "%c%d%X%02X".format(system, d1, d2, b)
    }

    /** Encodes a code such as "P0300" into two bytes. */
    fun encode(code: String): List<Int> {
        val system = SYSTEMS.indexOf(code[0].uppercaseChar())
        require(system >= 0 && code.length == 5) { "Invalid DTC: $code" }
        val a = (system shl 6) or (code[1].digitToInt() shl 4) or code[2].digitToInt(16)
        val b = code.substring(3).toInt(16)
        return listOf(a, b)
    }

    /**
     * Parses cleaned response lines of a Mode 03 / 07 / 0A request into DTC strings.
     *
     * On CAN (ISO 15765-4) the byte after the service byte is the number of DTCs.
     * On older protocols (ISO 9141-2, KWP) there is no count and each message holds up to
     * three DTCs padded with 00 00; multiple ECUs may answer on separate lines.
     */
    fun parse(lines: List<String>, kind: DtcKind = DtcKind.STORED): List<String> {
        val frames = HexFrames.toFrames(lines)
        val result = linkedSetOf<String>()
        for (frame in frames) {
            val start = frame.indexOf(kind.responseByte)
            if (start < 0) continue
            var payload = frame.drop(start + 1)
            if (payload.isEmpty()) continue
            // CAN responses carry a count byte, which makes the payload after the service byte odd-length.
            val looksCan = payload.size % 2 == 1
            payload = if (looksCan) payload.drop(1).take(payload[0] * 2) else payload
            payload.chunked(2).forEach { pair ->
                if (pair.size == 2) decodePair(pair[0], pair[1])?.let { result += it }
            }
        }
        return result.toList()
    }
}

/** One entry of the offline DTC description dictionary. */
data class DtcInfo(val code: String, val description: String, val generic: Boolean)

/**
 * Small offline dictionary of common generic (SAE) and a few manufacturer DTCs.
 * Works with no internet connection. Unknown codes still get a category description.
 */
object DtcDatabase {

    private val generic: Map<String, String> = mapOf(
        "P0010" to "'A' Camshaft Position Actuator Circuit (Bank 1)",
        "P0011" to "'A' Camshaft Position - Timing Over-Advanced or System Performance (Bank 1)",
        "P0016" to "Crankshaft Position - Camshaft Position Correlation (Bank 1 Sensor A)",
        "P0030" to "HO2S Heater Control Circuit (Bank 1 Sensor 1)",
        "P0100" to "Mass or Volume Air Flow Circuit Malfunction",
        "P0101" to "Mass or Volume Air Flow Circuit Range/Performance Problem",
        "P0102" to "Mass or Volume Air Flow Circuit Low Input",
        "P0110" to "Intake Air Temperature Circuit Malfunction",
        "P0113" to "Intake Air Temperature Circuit High Input",
        "P0115" to "Engine Coolant Temperature Circuit Malfunction",
        "P0117" to "Engine Coolant Temperature Circuit Low Input",
        "P0118" to "Engine Coolant Temperature Circuit High Input",
        "P0120" to "Throttle/Pedal Position Sensor/Switch 'A' Circuit Malfunction",
        "P0121" to "Throttle/Pedal Position Sensor/Switch 'A' Circuit Range/Performance Problem",
        "P0122" to "Throttle/Pedal Position Sensor/Switch 'A' Circuit Low Input",
        "P0128" to "Coolant Thermostat (Coolant Temperature Below Thermostat Regulating Temperature)",
        "P0130" to "O2 Sensor Circuit Malfunction (Bank 1 Sensor 1)",
        "P0131" to "O2 Sensor Circuit Low Voltage (Bank 1 Sensor 1)",
        "P0133" to "O2 Sensor Circuit Slow Response (Bank 1 Sensor 1)",
        "P0135" to "O2 Sensor Heater Circuit Malfunction (Bank 1 Sensor 1)",
        "P0170" to "Fuel Trim Malfunction (Bank 1)",
        "P0171" to "System Too Lean (Bank 1)",
        "P0172" to "System Too Rich (Bank 1)",
        "P0174" to "System Too Lean (Bank 2)",
        "P0175" to "System Too Rich (Bank 2)",
        "P0190" to "Fuel Rail Pressure Sensor Circuit Malfunction",
        "P0201" to "Injector Circuit Malfunction - Cylinder 1",
        "P0234" to "Turbocharger/Supercharger Overboost Condition",
        "P0299" to "Turbocharger/Supercharger Underboost Condition",
        "P0300" to "Random/Multiple Cylinder Misfire Detected",
        "P0301" to "Cylinder 1 Misfire Detected",
        "P0302" to "Cylinder 2 Misfire Detected",
        "P0303" to "Cylinder 3 Misfire Detected",
        "P0304" to "Cylinder 4 Misfire Detected",
        "P0325" to "Knock Sensor 1 Circuit Malfunction (Bank 1)",
        "P0335" to "Crankshaft Position Sensor 'A' Circuit Malfunction",
        "P0340" to "Camshaft Position Sensor 'A' Circuit Malfunction (Bank 1)",
        "P0401" to "Exhaust Gas Recirculation Flow Insufficient Detected",
        "P0402" to "Exhaust Gas Recirculation Flow Excessive Detected",
        "P0420" to "Catalyst System Efficiency Below Threshold (Bank 1)",
        "P0430" to "Catalyst System Efficiency Below Threshold (Bank 2)",
        "P0440" to "Evaporative Emission Control System Malfunction",
        "P0442" to "Evaporative Emission Control System Leak Detected (small leak)",
        "P0455" to "Evaporative Emission Control System Leak Detected (gross leak)",
        "P0500" to "Vehicle Speed Sensor Malfunction",
        "P0505" to "Idle Control System Malfunction",
        "P0507" to "Idle Control System RPM Higher Than Expected",
        "P0562" to "System Voltage Low",
        "P0601" to "Internal Control Module Memory Check Sum Error",
        "P0700" to "Transmission Control System Malfunction",
        "C0035" to "Left Front Wheel Speed Sensor Circuit",
        "C0040" to "Right Front Wheel Speed Sensor Circuit",
        "B0001" to "Driver Frontal Stage 1 Deployment Control",
        "U0001" to "High Speed CAN Communication Bus",
        "U0100" to "Lost Communication With ECM/PCM 'A'",
        "U0101" to "Lost Communication With TCM",
        "U0121" to "Lost Communication With Anti-Lock Brake System (ABS) Control Module",
        "U0140" to "Lost Communication With Body Control Module",
        "U0155" to "Lost Communication With Instrument Panel Cluster (IPC) Control Module",
    )

    private val manufacturer: Map<String, String> = mapOf(
        "P1101" to "MAF Sensor Out Of Self-Test Range (manufacturer specific)",
        "P1111" to "System Pass (manufacturer specific, some Mazda models)",
        "P1131" to "Lack Of HO2S Switch - Sensor Indicates Lean (manufacturer specific)",
        "P1151" to "Lack Of HO2S Switch - Sensor Indicates Lean (Bank 2, manufacturer specific)",
    )

    fun lookup(code: String): DtcInfo {
        val c = code.uppercase()
        generic[c]?.let { return DtcInfo(c, it, true) }
        manufacturer[c]?.let { return DtcInfo(c, it, false) }
        return DtcInfo(c, describeUnknown(c), isGeneric(c))
    }

    fun isGeneric(code: String): Boolean = code.length >= 2 && code[1] in "03A"

    fun describeUnknown(code: String): String {
        if (code.length < 2) return "Unknown fault code"
        val system = when (code[0]) {
            'P' -> "Powertrain"
            'C' -> "Chassis"
            'B' -> "Body"
            'U' -> "Network"
            else -> "Unknown system"
        }
        val origin = if (isGeneric(code)) "generic (SAE)" else "manufacturer specific"
        return "$system code, $origin - no description in the offline database yet"
    }

    val size: Int get() = generic.size + manufacturer.size
}
