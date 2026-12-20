package io.github.xmajorsavage.openobd2.protocol

/** One emissions / MOT readiness monitor from Mode 01 PID 01. */
data class ReadinessMonitor(
    val name: String,
    val continuous: Boolean,
    val supported: Boolean,
    val complete: Boolean,
)

/** Decoded Mode 01 PID 01 monitor status. */
data class ReadinessStatus(
    val milOn: Boolean,
    val dtcCount: Int,
    val isDiesel: Boolean,
    val monitors: List<ReadinessMonitor>,
) {
    val supportedCount: Int get() = monitors.count { it.supported }
    val completeCount: Int get() = monitors.count { it.supported && it.complete }
    val incompleteCount: Int get() = monitors.count { it.supported && !it.complete }

    val summary: String
        get() = buildString {
            append(if (milOn) "MIL ON" else "MIL OFF")
            append(" · ")
            append(dtcCount)
            append(if (dtcCount == 1) " DTC" else " DTCs")
            append(" · ")
            append(completeCount).append('/').append(supportedCount).append(" monitors ready")
        }
}

/** Decodes Mode 01 PID 01 (Monitor status since DTCs cleared). */
object ReadinessDecoder {

    fun decode(lines: List<String>): ReadinessStatus? {
        val data = Elm327Session.extractDataBytes(lines, listOf(0x41, 0x01)) ?: return null
        if (data.size < 4) return null
        val a = data[0]
        val b = data[1]
        val c = data[2]
        val d = data[3]

        val milOn = (a and 0x80) != 0
        val dtcCount = a and 0x7F
        val isDiesel = (b and 0x08) != 0

        val monitors = mutableListOf<ReadinessMonitor>()

        fun addContinuous(name: String, supportBit: Int, incompleteBit: Int) {
            val sup = (b and (1 shl supportBit)) != 0
            val inc = (b and (1 shl incompleteBit)) != 0
            monitors += ReadinessMonitor(name, continuous = true, supported = sup, complete = sup && !inc)
        }

        addContinuous("Misfire", 0, 4)
        addContinuous("Fuel System", 1, 5)
        addContinuous("Components", 2, 6)

        fun addNonContinuous(name: String, bit: Int) {
            val sup = (c and (1 shl bit)) != 0
            val inc = (d and (1 shl bit)) != 0
            monitors += ReadinessMonitor(name, continuous = false, supported = sup, complete = sup && !inc)
        }

        if (isDiesel) {
            addNonContinuous("NMHC Catalyst", 0)
            addNonContinuous("NOx / SCR Aftertreatment", 1)
            addNonContinuous("Boost Pressure", 3)
            addNonContinuous("Exhaust Gas Sensor", 5)
            addNonContinuous("PM Filter (DPF)", 6)
            addNonContinuous("EGR / VVT System", 7)
        } else {
            addNonContinuous("Catalyst", 0)
            addNonContinuous("Heated Catalyst", 1)
            addNonContinuous("Evaporative System (EVAP)", 2)
            addNonContinuous("Secondary Air System", 3)
            addNonContinuous("Oxygen Sensor", 5)
            addNonContinuous("Oxygen Sensor Heater", 6)
            addNonContinuous("EGR / VVT System", 7)
        }

        return ReadinessStatus(milOn, dtcCount, isDiesel, monitors)
    }

    fun decode(response: ObdResponse): ReadinessStatus? =
        if (response is ObdResponse.Ok) decode(response.lines) else null
}
