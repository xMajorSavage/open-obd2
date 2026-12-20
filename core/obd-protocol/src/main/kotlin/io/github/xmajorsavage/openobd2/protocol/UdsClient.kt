package io.github.xmajorsavage.openobd2.protocol

/** ISO 14229 UDS Negative Response Codes (7F <service> <nrc>). */
enum class UdsNrc(val code: Int, val label: String, val explanation: String) {
    SERVICE_NOT_SUPPORTED(
        0x11,
        "Service Not Supported",
        "This module does not support this UDS diagnostic service.",
    ),
    SUBFUNCTION_NOT_SUPPORTED(
        0x12,
        "Sub-function Not Supported",
        "This module does not support the requested UDS sub-function.",
    ),
    INCORRECT_LENGTH(
        0x13,
        "Incorrect Message Length",
        "The module rejected the message length or format.",
    ),
    CONDITIONS_NOT_CORRECT(
        0x22,
        "Conditions Not Correct",
        "Module refused the action right now — try ignition ON with the engine OFF and handbrake on.",
    ),
    REQUEST_SEQUENCE_ERROR(
        0x24,
        "Request Sequence Error",
        "Module expects a different diagnostic session or command sequence first.",
    ),
    REQUEST_OUT_OF_RANGE(
        0x31,
        "Request Out of Range",
        "This parameter or DID is not supported by this module.",
    ),
    SECURITY_ACCESS_DENIED(
        0x33,
        "Security Access Denied (SGW Locked)",
        "Blocked by the vehicle's Security Gateway (SGW) or security access lock. On 2021+ Renault/Dacia vehicles, reading codes works over OBD, but clearing or coding protected modules is blocked at the OBD port without an SGW bypass.",
    ),
    INVALID_KEY(
        0x35,
        "Invalid Security Key",
        "Security access key was rejected by the module.",
    ),
    EXCEEDED_ATTEMPTS(
        0x36,
        "Exceeded Number of Attempts",
        "Too many failed security attempts; the module has locked out retries temporarily.",
    ),
    RESPONSE_PENDING(
        0x78,
        "Response Pending",
        "Module is still processing the request.",
    ),
    SERVICE_NOT_SUPPORTED_IN_SESSION(
        0x7F,
        "Not Supported in Active Session",
        "This service is not available in the current diagnostic session.",
    );

    companion object {
        fun fromCode(code: Int): UdsNrc? = entries.firstOrNull { it.code == code }
    }
}

/** Parsed ISO 14229 DTC status byte flags. */
data class UdsDtcStatus(val byte: Int) {
    val testFailed: Boolean get() = (byte and 0x01) != 0
    val testFailedThisCycle: Boolean get() = (byte and 0x02) != 0
    val pending: Boolean get() = (byte and 0x04) != 0
    val confirmed: Boolean get() = (byte and 0x08) != 0
    val warningIndicator: Boolean get() = (byte and 0x80) != 0

    fun flags(): List<String> = buildList {
        if (confirmed) add("Confirmed")
        if (pending) add("Pending")
        if (testFailed) add("Active")
        if (warningIndicator) add("MIL")
    }
}

/** One 3-byte UDS DTC record from Service 19 02 (2-byte J2012 code + FTB + status byte). */
data class UdsDtc(
    val code: String,
    val failureTypeByte: Int,
    val status: UdsDtcStatus,
    val rawHex: String,
) {
    val fullCode: String get() = "%s-%02X".format(code, failureTypeByte)
}

/** Target module addressing for UDS requests. */
data class EcuTarget(
    val id: String,
    val name: String,
    val requestId: String,
    val responseId: String? = null,
    val bus: String? = null,
    val reachableWithBasicElm327: Boolean = true,
)

/** Outcome of scanning one ECU via UDS Service 19 02 FF. */
sealed class UdsDtcScanResult {
    data class Ok(val ecu: EcuTarget, val dtcs: List<UdsDtc>) : UdsDtcScanResult()
    data class NegativeResponse(val ecu: EcuTarget, val service: Int, val nrcCode: Int, val nrc: UdsNrc?) : UdsDtcScanResult() {
        val message: String
            get() = nrc?.let { "NRC 0x%02X (%s): %s".format(nrcCode, it.label, it.explanation) }
                ?: "Module returned UDS Negative Response 0x%02X".format(nrcCode)
    }
    data class NoResponse(val ecu: EcuTarget, val reason: String) : UdsDtcScanResult()
}

/** Outcome of clearing one ECU via UDS Service 14 FF FF FF. */
sealed class UdsClearResult {
    data class Cleared(val ecu: EcuTarget) : UdsClearResult()
    data class BlockedBySgw(val ecu: EcuTarget, val nrc: UdsNrc) : UdsClearResult()
    data class NegativeResponse(val ecu: EcuTarget, val nrcCode: Int, val nrc: UdsNrc?) : UdsClearResult() {
        val message: String
            get() = nrc?.let { "NRC 0x%02X (%s): %s".format(nrcCode, it.label, it.explanation) }
                ?: "Clear rejected with UDS NRC 0x%02X".format(nrcCode)
    }
    data class Failed(val ecu: EcuTarget, val reason: String) : UdsClearResult()
}

/** Outcome of reading a custom Mode 22 (ReadDataByIdentifier) PID. */
sealed class UdsPidResult {
    data class Value(val value: Double, val rawHex: String) : UdsPidResult()
    data class NegativeResponse(val nrcCode: Int, val nrc: UdsNrc?) : UdsPidResult()
    data class Error(val message: String) : UdsPidResult()
}

/**
 * ISO 14229 UDS client over an [Elm327Session].
 *
 * Sets custom CAN TX/RX headers (ATSH / ATCRA / ATCAF1) for each ECU operation
 * and always restores standard OBD-II addressing (ATCRA / ATSH 7DF / ATCAF1)
 * afterwards so normal OBD-II requests keep working.
 */
class UdsClient(private val session: Elm327Session) {

    /** Reads fault codes from one ECU using UDS Service 19 02 <statusMask>. */
    suspend fun readDtcs(ecu: EcuTarget, statusMask: Int = 0xFF): UdsDtcScanResult =
        session.withExclusiveAccess { send ->
            try {
                configureAddressing(send, ecu)
                val cmd = "1902" + "%02X".format(statusMask and 0xFF)
                when (val resp = send(cmd)) {
                    is ObdResponse.Error -> {
                        val hint = if (!ecu.reachableWithBasicElm327) {
                            resp.error.message + " (" + (ecu.bus ?: "MS-CAN") + " usually requires an HS/MS-CAN adapter.)"
                        } else {
                            resp.error.message
                        }
                        UdsDtcScanResult.NoResponse(ecu, hint)
                    }
                    is ObdResponse.Ok -> {
                        parseNegativeResponse(resp.lines, 0x19)?.let { nrcCode ->
                            return@withExclusiveAccess UdsDtcScanResult.NegativeResponse(
                                ecu, 0x19, nrcCode, UdsNrc.fromCode(nrcCode),
                            )
                        }
                        val dtcs = parseService19Dtcs(resp.lines)
                            ?: return@withExclusiveAccess UdsDtcScanResult.NoResponse(
                                ecu, "Unexpected response: " + resp.text,
                            )
                        UdsDtcScanResult.Ok(ecu, dtcs)
                    }
                }
            } finally {
                resetAddressing(send)
            }
        }

    /** Clears fault codes on one ECU using UDS Service 14 FF FF FF. */
    suspend fun clearDtcs(ecu: EcuTarget): UdsClearResult =
        session.withExclusiveAccess { send ->
            try {
                configureAddressing(send, ecu)
                when (val resp = send("14FFFFFF")) {
                    is ObdResponse.Error -> UdsClearResult.Failed(ecu, resp.error.message)
                    is ObdResponse.Ok -> {
                        parseNegativeResponse(resp.lines, 0x14)?.let { nrcCode ->
                            val nrc = UdsNrc.fromCode(nrcCode)
                            return@withExclusiveAccess if (nrc == UdsNrc.SECURITY_ACCESS_DENIED) {
                                UdsClearResult.BlockedBySgw(ecu, nrc)
                            } else {
                                UdsClearResult.NegativeResponse(ecu, nrcCode, nrc)
                            }
                        }
                        val bytes = HexFrames.allBytes(resp.lines)
                        if (0x54 in bytes) {
                            UdsClearResult.Cleared(ecu)
                        } else {
                            UdsClearResult.Failed(ecu, "Unexpected response: " + resp.text)
                        }
                    }
                }
            } finally {
                resetAddressing(send)
            }
        }

    /** Reads a custom Mode 22 (or 21) PID from an ECU and evaluates its JSON formula. */
    suspend fun readCustomPid(
        ecu: EcuTarget,
        command: String,
        responsePrefix: String?,
        formula: String,
    ): UdsPidResult = session.withExclusiveAccess { send ->
        try {
            configureAddressing(send, ecu)
            val cleanCmd = command.replace(" ", "").uppercase()
            val reqService = cleanCmd.take(2).toIntOrNull(16) ?: 0x22
            when (val resp = send(cleanCmd)) {
                is ObdResponse.Error -> UdsPidResult.Error(resp.error.message)
                is ObdResponse.Ok -> {
                    parseNegativeResponse(resp.lines, reqService)?.let { nrcCode ->
                        return@withExclusiveAccess UdsPidResult.NegativeResponse(nrcCode, UdsNrc.fromCode(nrcCode))
                    }
                    val markerHex = responsePrefix?.replace(" ", "")?.uppercase()
                        ?: ("%02X".format((reqService + 0x40) and 0xFF) + cleanCmd.drop(2))
                    val marker = markerHex.chunked(2).mapNotNull { it.toIntOrNull(16) }
                    val data = HexFrames.dataAfter(resp.lines, marker)
                        ?: return@withExclusiveAccess UdsPidResult.Error("No data matching " + markerHex + " in: " + resp.text)
                    try {
                        val value = FormulaEvaluator.evaluate(formula, data)
                        val hex = data.joinToString(" ") { "%02X".format(it) }
                        UdsPidResult.Value(value, hex)
                    } catch (e: FormulaException) {
                        UdsPidResult.Error("Formula error: " + e.message)
                    }
                }
            }
        } finally {
            resetAddressing(send)
        }
    }

    private suspend fun configureAddressing(send: suspend (String) -> ObdResponse, ecu: EcuTarget) {
        send("ATCAF1")
        send("ATSH" + ecu.requestId.uppercase())
        if (!ecu.responseId.isNullOrBlank()) {
            send("ATCRA" + ecu.responseId.uppercase())
        } else {
            send("ATCRA")
        }
    }

    private suspend fun resetAddressing(send: suspend (String) -> ObdResponse) {
        runCatching { send("ATCRA") }
        runCatching { send("ATSH7DF") }
        runCatching { send("ATCAF1") }
    }

    companion object {
        /**
         * Parses a UDS 59 02 <availabilityMask> <b0 b1 ftb status>... response (single or multi-frame).
         * Returns null if 59 02 is not present in the response.
         */
        fun parseService19Dtcs(lines: List<String>): List<UdsDtc>? {
            val after = HexFrames.dataAfter(lines, listOf(0x59, 0x02)) ?: return null
            if (after.isEmpty()) return emptyList()
            // First byte after 59 02 is the DTCStatusAvailabilityMask; remaining bytes are 4-byte records.
            val records = after.drop(1)
            val result = mutableListOf<UdsDtc>()
            for (chunk in records.chunked(4)) {
                if (chunk.size < 4) break
                val b0 = chunk[0]
                val b1 = chunk[1]
                val ftb = chunk[2]
                val statusByte = chunk[3]
                val code = DtcParser.decodePair(b0, b1) ?: continue
                val raw = chunk.joinToString("") { "%02X".format(it) }
                result += UdsDtc(code, ftb, UdsDtcStatus(statusByte), raw)
            }
            return result
        }

        /**
         * Checks if the response contains a UDS Negative Response (7F <service> <nrc>).
         * Ignores 0x78 (Response Pending) if a real response follows.
         */
        fun parseNegativeResponse(lines: List<String>, service: Int): Int? {
            val bytes = HexFrames.allBytes(lines)
            for (i in 0..bytes.size - 3) {
                if (bytes[i] == 0x7F && bytes[i + 1] == service) {
                    val nrc = bytes[i + 2]
                    if (nrc != 0x78) return nrc
                }
            }
            return null
        }
    }
}
