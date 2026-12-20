package io.github.xmajorsavage.openobd2.protocol

/** Grouping for Mode 01 live sensors on the UI. */
enum class PidCategory(val label: String) {
    ENGINE("Engine"),
    FUEL("Fuel"),
    AIR("Air & Intake"),
    TEMPERATURE("Temp"),
    EMISSIONS("Emissions"),
    ELECTRICAL("Electrical"),
    OTHER("Other"),
}

/** Standard SAE J1979 Mode 01 (current data) sensors — 65 PIDs. */
enum class Mode01Pid(
    val pid: Int,
    val label: String,
    val unit: String,
    val byteCount: Int,
    val decimals: Int,
    val category: PidCategory,
    private val formula: (List<Int>) -> Double,
) {
    ENGINE_LOAD(0x04, "Engine load", "%", 1, 1, PidCategory.ENGINE, { b -> b[0] * 100.0 / 255.0 }),
    COOLANT_TEMP(0x05, "Coolant temp", "°C", 1, 0, PidCategory.TEMPERATURE, { b -> b[0] - 40.0 }),
    STFT_BANK1(0x06, "Short-term fuel trim B1", "%", 1, 1, PidCategory.FUEL, { b -> (b[0] - 128) * 100.0 / 128.0 }),
    LTFT_BANK1(0x07, "Long-term fuel trim B1", "%", 1, 1, PidCategory.FUEL, { b -> (b[0] - 128) * 100.0 / 128.0 }),
    STFT_BANK2(0x08, "Short-term fuel trim B2", "%", 1, 1, PidCategory.FUEL, { b -> (b[0] - 128) * 100.0 / 128.0 }),
    LTFT_BANK2(0x09, "Long-term fuel trim B2", "%", 1, 1, PidCategory.FUEL, { b -> (b[0] - 128) * 100.0 / 128.0 }),
    FUEL_PRESSURE(0x0A, "Fuel pressure", "kPa", 1, 0, PidCategory.FUEL, { b -> b[0] * 3.0 }),
    INTAKE_MAP(0x0B, "Intake manifold pressure", "kPa", 1, 0, PidCategory.AIR, { b -> b[0].toDouble() }),
    RPM(0x0C, "Engine RPM", "rpm", 2, 0, PidCategory.ENGINE, { b -> (b[0] * 256 + b[1]) / 4.0 }),
    SPEED(0x0D, "Vehicle speed", "km/h", 1, 0, PidCategory.ENGINE, { b -> b[0].toDouble() }),
    TIMING_ADVANCE(0x0E, "Timing advance", "°", 1, 1, PidCategory.ENGINE, { b -> b[0] / 2.0 - 64.0 }),
    INTAKE_AIR_TEMP(0x0F, "Intake air temp", "°C", 1, 0, PidCategory.TEMPERATURE, { b -> b[0] - 40.0 }),
    MAF_RATE(0x10, "Mass air flow (MAF)", "g/s", 2, 2, PidCategory.AIR, { b -> (b[0] * 256 + b[1]) / 100.0 }),
    THROTTLE(0x11, "Throttle position", "%", 1, 1, PidCategory.AIR, { b -> b[0] * 100.0 / 255.0 }),
    O2_S1_VOLTAGE(0x14, "O2 Sensor 1 voltage", "V", 2, 3, PidCategory.EMISSIONS, { b -> b[0] / 200.0 }),
    O2_S2_VOLTAGE(0x15, "O2 Sensor 2 voltage", "V", 2, 3, PidCategory.EMISSIONS, { b -> b[0] / 200.0 }),
    O2_S3_VOLTAGE(0x16, "O2 Sensor 3 voltage", "V", 2, 3, PidCategory.EMISSIONS, { b -> b[0] / 200.0 }),
    O2_S4_VOLTAGE(0x17, "O2 Sensor 4 voltage", "V", 2, 3, PidCategory.EMISSIONS, { b -> b[0] / 200.0 }),
    O2_S5_VOLTAGE(0x18, "O2 Sensor 5 voltage", "V", 2, 3, PidCategory.EMISSIONS, { b -> b[0] / 200.0 }),
    O2_S6_VOLTAGE(0x19, "O2 Sensor 6 voltage", "V", 2, 3, PidCategory.EMISSIONS, { b -> b[0] / 200.0 }),
    O2_S7_VOLTAGE(0x1A, "O2 Sensor 7 voltage", "V", 2, 3, PidCategory.EMISSIONS, { b -> b[0] / 200.0 }),
    O2_S8_VOLTAGE(0x1B, "O2 Sensor 8 voltage", "V", 2, 3, PidCategory.EMISSIONS, { b -> b[0] / 200.0 }),
    RUNTIME_SINCE_START(0x1F, "Run time since start", "s", 2, 0, PidCategory.ENGINE, { b -> (b[0] * 256 + b[1]).toDouble() }),
    DISTANCE_WITH_MIL(0x21, "Distance with MIL on", "km", 2, 0, PidCategory.EMISSIONS, { b -> (b[0] * 256 + b[1]).toDouble() }),
    FUEL_RAIL_VACUUM(0x22, "Fuel rail pressure (rel.)", "kPa", 2, 1, PidCategory.FUEL, { b -> (b[0] * 256 + b[1]) * 0.079 }),
    FUEL_RAIL_GAUGE(0x23, "Fuel rail gauge pressure", "kPa", 2, 0, PidCategory.FUEL, { b -> (b[0] * 256 + b[1]) * 10.0 }),
    O2_S1_LAMBDA(0x24, "O2 Sensor 1 lambda", "λ", 4, 3, PidCategory.EMISSIONS, { b -> (b[0] * 256 + b[1]) * 2.0 / 65536.0 }),
    O2_S2_LAMBDA(0x25, "O2 Sensor 2 lambda", "λ", 4, 3, PidCategory.EMISSIONS, { b -> (b[0] * 256 + b[1]) * 2.0 / 65536.0 }),
    O2_S3_LAMBDA(0x26, "O2 Sensor 3 lambda", "λ", 4, 3, PidCategory.EMISSIONS, { b -> (b[0] * 256 + b[1]) * 2.0 / 65536.0 }),
    O2_S4_LAMBDA(0x27, "O2 Sensor 4 lambda", "λ", 4, 3, PidCategory.EMISSIONS, { b -> (b[0] * 256 + b[1]) * 2.0 / 65536.0 }),
    COMMANDED_EGR(0x2C, "Commanded EGR", "%", 1, 1, PidCategory.EMISSIONS, { b -> b[0] * 100.0 / 255.0 }),
    EGR_ERROR(0x2D, "EGR error", "%", 1, 1, PidCategory.EMISSIONS, { b -> (b[0] - 128) * 100.0 / 128.0 }),
    COMMANDED_EVAP_PURGE(0x2E, "Commanded EVAP purge", "%", 1, 1, PidCategory.EMISSIONS, { b -> b[0] * 100.0 / 255.0 }),
    FUEL_TANK_LEVEL(0x2F, "Fuel tank level", "%", 1, 1, PidCategory.FUEL, { b -> b[0] * 100.0 / 255.0 }),
    WARMUPS_SINCE_CLEAR(0x30, "Warm-ups since clear", "", 1, 0, PidCategory.EMISSIONS, { b -> b[0].toDouble() }),
    DISTANCE_SINCE_CLEAR(0x31, "Distance since clear", "km", 2, 0, PidCategory.EMISSIONS, { b -> (b[0] * 256 + b[1]).toDouble() }),
    EVAP_VAPOR_PRESSURE(0x32, "EVAP vapor pressure", "Pa", 2, 1, PidCategory.EMISSIONS, { b ->
        val raw = (b[0] shl 8) or b[1]
        val signed = if (raw > 32767) raw - 65536 else raw
        signed / 4.0
    }),
    BAROMETRIC_PRESSURE(0x33, "Barometric pressure", "kPa", 1, 0, PidCategory.AIR, { b -> b[0].toDouble() }),
    O2_S1_WB_LAMBDA(0x34, "O2 S1 wide-band lambda", "λ", 4, 3, PidCategory.EMISSIONS, { b -> (b[0] * 256 + b[1]) * 2.0 / 65536.0 }),
    CATALYST_TEMP_B1S1(0x3C, "Catalyst temp B1S1", "°C", 2, 1, PidCategory.TEMPERATURE, { b -> (b[0] * 256 + b[1]) / 10.0 - 40.0 }),
    CATALYST_TEMP_B2S1(0x3D, "Catalyst temp B2S1", "°C", 2, 1, PidCategory.TEMPERATURE, { b -> (b[0] * 256 + b[1]) / 10.0 - 40.0 }),
    CATALYST_TEMP_B1S2(0x3E, "Catalyst temp B1S2", "°C", 2, 1, PidCategory.TEMPERATURE, { b -> (b[0] * 256 + b[1]) / 10.0 - 40.0 }),
    CATALYST_TEMP_B2S2(0x3F, "Catalyst temp B2S2", "°C", 2, 1, PidCategory.TEMPERATURE, { b -> (b[0] * 256 + b[1]) / 10.0 - 40.0 }),
    CONTROL_MODULE_VOLTAGE(0x42, "Battery voltage", "V", 2, 2, PidCategory.ELECTRICAL, { b -> (b[0] * 256 + b[1]) / 1000.0 }),
    ABSOLUTE_LOAD(0x43, "Absolute load", "%", 2, 1, PidCategory.ENGINE, { b -> (b[0] * 256 + b[1]) * 100.0 / 255.0 }),
    COMMANDED_EQUIV_RATIO(0x44, "Commanded air-fuel ratio", "λ", 2, 3, PidCategory.FUEL, { b -> (b[0] * 256 + b[1]) * 2.0 / 65536.0 }),
    RELATIVE_THROTTLE(0x45, "Relative throttle pos.", "%", 1, 1, PidCategory.AIR, { b -> b[0] * 100.0 / 255.0 }),
    AMBIENT_AIR_TEMP(0x46, "Ambient air temp", "°C", 1, 0, PidCategory.TEMPERATURE, { b -> b[0] - 40.0 }),
    THROTTLE_B(0x47, "Absolute throttle pos. B", "%", 1, 1, PidCategory.AIR, { b -> b[0] * 100.0 / 255.0 }),
    THROTTLE_C(0x48, "Absolute throttle pos. C", "%", 1, 1, PidCategory.AIR, { b -> b[0] * 100.0 / 255.0 }),
    ACCEL_PEDAL_D(0x49, "Accelerator pedal D", "%", 1, 1, PidCategory.AIR, { b -> b[0] * 100.0 / 255.0 }),
    ACCEL_PEDAL_E(0x4A, "Accelerator pedal E", "%", 1, 1, PidCategory.AIR, { b -> b[0] * 100.0 / 255.0 }),
    ACCEL_PEDAL_F(0x4B, "Accelerator pedal F", "%", 1, 1, PidCategory.AIR, { b -> b[0] * 100.0 / 255.0 }),
    COMMANDED_THROTTLE(0x4C, "Commanded throttle", "%", 1, 1, PidCategory.AIR, { b -> b[0] * 100.0 / 255.0 }),
    TIME_RUN_WITH_MIL(0x4D, "Time run with MIL on", "min", 2, 0, PidCategory.EMISSIONS, { b -> (b[0] * 256 + b[1]).toDouble() }),
    TIME_SINCE_CLEAR(0x4E, "Time since codes cleared", "min", 2, 0, PidCategory.EMISSIONS, { b -> (b[0] * 256 + b[1]).toDouble() }),
    ETHANOL_FUEL_PCT(0x52, "Ethanol fuel %", "%", 1, 1, PidCategory.FUEL, { b -> b[0] * 100.0 / 255.0 }),
    ABS_EVAP_PRESSURE(0x53, "Abs. EVAP vapor pressure", "kPa", 2, 2, PidCategory.EMISSIONS, { b -> (b[0] * 256 + b[1]) / 200.0 }),
    FUEL_RAIL_ABS_PRESSURE(0x59, "Fuel rail abs. pressure", "kPa", 2, 0, PidCategory.FUEL, { b -> (b[0] * 256 + b[1]) * 10.0 }),
    REL_ACCEL_PEDAL(0x5A, "Relative accel. pedal", "%", 1, 1, PidCategory.AIR, { b -> b[0] * 100.0 / 255.0 }),
    HYBRID_BATTERY_LIFE(0x5B, "Hybrid battery life", "%", 1, 1, PidCategory.ELECTRICAL, { b -> b[0] * 100.0 / 255.0 }),
    ENGINE_OIL_TEMP(0x5C, "Engine oil temp", "°C", 1, 0, PidCategory.TEMPERATURE, { b -> b[0] - 40.0 }),
    FUEL_INJECTION_TIMING(0x5D, "Fuel injection timing", "°", 2, 1, PidCategory.FUEL, { b -> (b[0] * 256 + b[1]) / 128.0 - 210.0 }),
    ENGINE_FUEL_RATE(0x5E, "Engine fuel rate", "L/h", 2, 2, PidCategory.FUEL, { b -> (b[0] * 256 + b[1]) / 20.0 }),
    DEMAND_TORQUE(0x61, "Driver demand torque", "%", 1, 0, PidCategory.ENGINE, { b -> b[0] - 125.0 }),
    ACTUAL_TORQUE(0x62, "Actual engine torque", "%", 1, 0, PidCategory.ENGINE, { b -> b[0] - 125.0 }),
    REFERENCE_TORQUE(0x63, "Engine reference torque", "Nm", 2, 0, PidCategory.ENGINE, { b -> (b[0] * 256 + b[1]).toDouble() });

    /** Command to send, e.g. "010C". */
    val command: String get() = "01" + "%02X".format(pid)

    /** Decodes the data bytes (A, B, ...) of this PID. */
    fun decodeBytes(data: List<Int>): Double? =
        if (data.size < byteCount) null else formula(data)

    fun formatValue(value: Double?): String = when {
        value == null -> "-"
        decimals == 0 -> "%.0f".format(java.util.Locale.US, value)
        else -> ("%.$decimals" + "f").format(java.util.Locale.US, value)
    }

    companion object {
        /** Core PIDs starred by default. */
        val DEFAULT_STARRED = setOf(
            RPM, SPEED, COOLANT_TEMP, ENGINE_LOAD, THROTTLE, CONTROL_MODULE_VOLTAGE, INTAKE_AIR_TEMP,
        )

        /** Legacy alias for the default core list. */
        val LIVE_DATA = listOf(RPM, SPEED, COOLANT_TEMP, ENGINE_LOAD, THROTTLE, CONTROL_MODULE_VOLTAGE, INTAKE_AIR_TEMP)

        /** Bitmask discovery bases in order. */
        val SUPPORT_BASES = listOf(0x00, 0x20, 0x40, 0x60, 0x80)

        fun fromPid(pid: Int): Mode01Pid? = entries.firstOrNull { it.pid == pid }
    }
}

/** Result of auto-discovering supported Mode 01 PIDs. */
data class PidDiscoveryResult(
    /** All raw PID numbers reported as supported across 0100..0180. */
    val supportedPidNumbers: Set<Int>,
    /** Known [Mode01Pid] sensors supported by this vehicle, in PID order. */
    val supportedSensors: List<Mode01Pid>,
    /** Which support queries were sent (e.g. [0x00, 0x20, 0x40]). */
    val queriedBases: List<Int>,
)

/** Decodes Mode 01 responses from cleaned ELM327 lines. */
object Mode01Decoder {

    /** Returns the decoded value, or null if the response does not contain this PID. */
    fun decode(pid: Mode01Pid, lines: List<String>): Double? {
        val data = Elm327Session.extractDataBytes(lines, listOf(0x41, pid.pid)) ?: return null
        return pid.decodeBytes(data)
    }

    fun decode(pid: Mode01Pid, response: ObdResponse): Double? =
        if (response is ObdResponse.Ok) decode(pid, response.lines) else null

    /** Returns the set of supported Mode 01 PIDs reported by a "01XX" support request (e.g. 0100). */
    fun decodeSupportedPids(base: Int, lines: List<String>): Set<Int>? {
        val data = Elm327Session.extractDataBytes(lines, listOf(0x41, base)) ?: return null
        if (data.size < 4) return null
        val supported = mutableSetOf<Int>()
        for (i in 0 until 32) {
            val byte = data[i / 8]
            val bit = 7 - (i % 8)
            if ((byte shr bit) and 1 == 1) supported += base + i + 1
        }
        return supported
    }

    /**
     * Queries 0100, 0120, 0140, 0160, 0180 in sequence, stopping as soon as the
     * continuation bit (base + 0x20) is not set or the vehicle returns NO DATA.
     */
    suspend fun discoverSupportedPids(session: Elm327Session): PidDiscoveryResult {
        val allSupported = linkedSetOf<Int>()
        val queried = mutableListOf<Int>()
        for (base in Mode01Pid.SUPPORT_BASES) {
            queried += base
            val cmd = "01" + "%02X".format(base)
            val resp = session.send(cmd)
            if (resp !is ObdResponse.Ok) break
            val found = decodeSupportedPids(base, resp.lines) ?: break
            allSupported += found
            // Bit 0 (LSB of 4th byte) corresponds to base + 0x20 ("next range supported")
            if ((base + 0x20) !in found) break
        }
        val sensors = Mode01Pid.entries.filter { it.pid in allSupported }
        return PidDiscoveryResult(allSupported, sensors, queried)
    }
}
