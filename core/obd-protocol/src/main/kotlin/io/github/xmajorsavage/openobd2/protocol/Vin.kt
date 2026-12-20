package io.github.xmajorsavage.openobd2.protocol

/** Decodes the Mode 09 PID 02 (VIN) response. */
object VinDecoder {

    private val VIN_CHAR = Regex("[A-HJ-NPR-Z0-9]")

    /** Returns the 17-character VIN, or null if it cannot be decoded. */
    fun decode(lines: List<String>): String? {
        val data = Elm327Session.extractDataBytes(lines, listOf(0x49, 0x02)) ?: return null
        // After 49 02 there is usually a message count byte (0x01). Skip leading
        // non-VIN bytes (count / padding 0x00).
        val chars = data.dropWhile { it < 0x20 || it > 0x7E }
            .filter { it in 0x20..0x7E }
            .map { it.toChar() }
            .filter { VIN_CHAR.matches(it.toString()) }
            .joinToString("")
        return if (chars.length >= 17) chars.takeLast(17) else chars.ifEmpty { null }
    }

    fun decode(response: ObdResponse): String? =
        if (response is ObdResponse.Ok) decode(response.lines) else null

    /** Basic shape check: 17 characters, no I, O or Q. */
    fun isValid(vin: String): Boolean =
        vin.length == 17 && vin.uppercase().all { VIN_CHAR.matches(it.toString()) }
}
