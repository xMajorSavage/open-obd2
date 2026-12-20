package io.github.xmajorsavage.openobd2.protocol

/** A standard SAE J1979 Mode 01 (current data) parameter. */
enum class Mode01Pid(
    val pid: Int,
    val label: String,
    val unit: String,
    val byteCount: Int,
    val decimals: Int,
    private val formula: (List<Int>) -> Double,
) {
    ENGINE_LOAD(0x04, "Engine load", "%", 1, 1, { b -> b[0] * 100.0 / 255.0 }),
    COOLANT_TEMP(0x05, "Coolant temp", "°C", 1, 0, { b -> b[0] - 40.0 }),
    INTAKE_MAP(0x0B, "Intake manifold pressure", "kPa", 1, 0, { b -> b[0].toDouble() }),
    RPM(0x0C, "Engine RPM", "rpm", 2, 0, { b -> (b[0] * 256 + b[1]) / 4.0 }),
    SPEED(0x0D, "Vehicle speed", "km/h", 1, 0, { b -> b[0].toDouble() }),
    INTAKE_AIR_TEMP(0x0F, "Intake air temp", "°C", 1, 0, { b -> b[0] - 40.0 }),
    THROTTLE(0x11, "Throttle position", "%", 1, 1, { b -> b[0] * 100.0 / 255.0 }),
    CONTROL_MODULE_VOLTAGE(0x42, "Battery voltage", "V", 2, 2, { b -> (b[0] * 256 + b[1]) / 1000.0 });

    /** Command to send, e.g. "010C". */
    val command: String get() = "01" + "%02X".format(pid)

    /** Decodes the data bytes (A, B, ...) of this PID. */
    fun decodeBytes(data: List<Int>): Double? =
        if (data.size < byteCount) null else formula(data)

    companion object {
        /** PIDs shown on the Live Data screen, in order. */
        val LIVE_DATA = listOf(RPM, SPEED, COOLANT_TEMP, ENGINE_LOAD, THROTTLE, CONTROL_MODULE_VOLTAGE, INTAKE_AIR_TEMP)

        fun fromPid(pid: Int): Mode01Pid? = entries.firstOrNull { it.pid == pid }
    }
}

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
}
