package io.github.xmajorsavage.openobd2.protocol

/** Which OBD-II service a fault code came from. */
enum class DtcKind(val command: String, val responseByte: Int, val label: String) {
    STORED("03", 0x43, "Stored"),
    PENDING("07", 0x47, "Pending"),
    PERMANENT("0A", 0x4A, "Permanent"),
}

enum class DtcSeverity(val label: String) {
    HIGH("High"),
    MEDIUM("Medium"),
    LOW("Low"),
    INFO("Info"),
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
        require(system >= 0 && code.length == 5) { "Invalid DTC: " + code }
        val a = (system shl 6) or (code[1].digitToInt() shl 4) or code[2].digitToInt(16)
        val b = code.substring(3).toInt(16)
        return listOf(a, b)
    }

    /**
     * Parses cleaned response lines of a Mode 03 / 07 / 0A request into DTC strings.
     */
    fun parse(lines: List<String>, kind: DtcKind = DtcKind.STORED): List<String> {
        val frames = HexFrames.toFrames(lines)
        val result = linkedSetOf<String>()
        for (frame in frames) {
            val start = frame.indexOf(kind.responseByte)
            if (start < 0) continue
            var payload = frame.drop(start + 1)
            if (payload.isEmpty()) continue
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
data class DtcInfo(
    val code: String,
    val description: String,
    val generic: Boolean,
    val system: String = systemOf(code),
    val severity: DtcSeverity = defaultSeverity(code),
    val make: String? = null,
) {
    companion object {
        fun systemOf(code: String): String = when (code.firstOrNull()?.uppercaseChar()) {
            'P' -> "Powertrain"
            'C' -> "Chassis / ABS"
            'B' -> "Body / Airbag"
            'U' -> "Network / CAN"
            else -> "Unknown"
        }

        fun defaultSeverity(code: String): DtcSeverity {
            val c = code.uppercase()
            return when {
                c.startsWith("P030") || c.startsWith("P0217") || c.startsWith("P0524") ||
                    c.startsWith("P0335") || c.startsWith("P0340") || c.startsWith("B00") -> DtcSeverity.HIGH
                c.startsWith("C00") || c.startsWith("U01") || c.startsWith("P017") ||
                    c.startsWith("P042") || c.startsWith("P0299") || c.startsWith("P0234") -> DtcSeverity.MEDIUM
                else -> DtcSeverity.LOW
            }
        }
    }
}

/**
 * Offline dictionary of 320+ common SAE J2012 generic codes plus starter
 * Mazda and Renault/Dacia manufacturer-specific codes. Works with no internet.
 */
object DtcDatabase {

    /** Looks up [code], optionally preferring manufacturer descriptions for [makeHint] ("Mazda", "Dacia", "Renault"). */
    fun lookup(code: String, makeHint: String? = null): DtcInfo {
        val c = code.uppercase()
        val hint = makeHint?.lowercase()
        if (hint != null) {
            if ("mazda" in hint) {
                DtcDictionary.mazda[c]?.let {
                    return DtcInfo(c, it, generic = false, make = "Mazda")
                }
            }
            if ("dacia" in hint || "renault" in hint) {
                DtcDictionary.renaultDacia[c]?.let {
                    return DtcInfo(c, it, generic = false, make = "Renault/Dacia")
                }
            }
        }
        DtcDictionary.generic[c]?.let { return DtcInfo(c, it, generic = true) }
        DtcDictionary.renaultDacia[c]?.let { return DtcInfo(c, it, generic = false, make = "Renault/Dacia") }
        DtcDictionary.mazda[c]?.let { return DtcInfo(c, it, generic = false, make = "Mazda") }
        return DtcInfo(c, describeUnknown(c), isGeneric(c))
    }

    fun isGeneric(code: String): Boolean = code.length >= 2 && code[1] in "023A"

    fun describeUnknown(code: String): String {
        if (code.length < 2) return "Unknown fault code"
        val system = DtcInfo.systemOf(code)
        val origin = if (isGeneric(code)) "generic (SAE)" else "manufacturer specific"
        return system + " code, " + origin + " - no description in the offline database yet"
    }

    val size: Int
        get() = DtcDictionary.generic.size + DtcDictionary.mazda.size + DtcDictionary.renaultDacia.size
}
