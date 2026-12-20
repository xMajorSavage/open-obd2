package io.github.xmajorsavage.openobd2.protocol

/** A single Mode 02 Freeze Frame parameter reading. */
data class FreezeFrameItem(
    val pid: Mode01Pid,
    val value: Double,
)

/** Snapshot captured by the ECU at the moment a fault code was stored (Mode 02). */
data class FreezeFrameSnapshot(
    val triggeringDtc: String?,
    val items: List<FreezeFrameItem>,
) {
    val isEmpty: Boolean get() = triggeringDtc == null && items.isEmpty()
}

/** Reads and decodes SAE J1979 Mode 02 Freeze Frame data (frame 00). */
object FreezeFrameDecoder {

    val FREEZE_PIDS = listOf(
        Mode01Pid.RPM,
        Mode01Pid.SPEED,
        Mode01Pid.COOLANT_TEMP,
        Mode01Pid.ENGINE_LOAD,
        Mode01Pid.STFT_BANK1,
        Mode01Pid.LTFT_BANK1,
        Mode01Pid.INTAKE_MAP,
        Mode01Pid.INTAKE_AIR_TEMP,
        Mode01Pid.THROTTLE,
    )

    /** Decodes the triggering DTC from a Mode 02 PID 02 response (handles with or without frame byte 00). */
    fun decodeTriggerDtc(lines: List<String>): String? {
        val raw = Elm327Session.extractDataBytes(lines, listOf(0x42, 0x02)) ?: return null
        // Standard CAN response is: 42 02 <frame=00> <dtcHi> <dtcLo> (3 bytes after 42 02).
        // Some adapters/ECUs omit the frame byte: 42 02 <dtcHi> <dtcLo> (2 bytes).
        val bytes = if (raw.size >= 3 && raw[0] == 0x00) raw.drop(1) else raw
        if (bytes.size < 2) return null
        return DtcParser.decodePair(bytes[0], bytes[1])
    }

    /** Decodes a Mode 02 PID response using the matching [Mode01Pid] formula. */
    fun decodePid(pid: Mode01Pid, lines: List<String>): Double? {
        val raw = Elm327Session.extractDataBytes(lines, listOf(0x42, pid.pid)) ?: return null
        // Drop the leading frame number byte (0x00) when present.
        val bytes = if (raw.size > pid.byteCount && raw[0] == 0x00) raw.drop(1) else raw
        return pid.decodeBytes(bytes)
    }

    /** Reads frame 00 freeze frame data from the vehicle. */
    suspend fun readFreezeFrame(session: Elm327Session): FreezeFrameSnapshot {
        val dtcResp = sendMode02(session, 0x02)
        val dtc = if (dtcResp is ObdResponse.Ok) decodeTriggerDtc(dtcResp.lines) else null
        val items = mutableListOf<FreezeFrameItem>()
        for (pid in FREEZE_PIDS) {
            val r = sendMode02(session, pid.pid)
            if (r is ObdResponse.Ok) {
                decodePid(pid, r.lines)?.let { items += FreezeFrameItem(pid, it) }
            }
        }
        return FreezeFrameSnapshot(dtc, items)
    }

    /** Sends "02<PID>00" first (SAE J1979 standard) and falls back to "02<PID>" if rejected. */
    private suspend fun sendMode02(session: Elm327Session, pid: Int): ObdResponse {
        val hex = "%02X".format(pid)
        val r = session.send("02" + hex + "00")
        if (r is ObdResponse.Ok) return r
        return session.send("02" + hex)
    }
}
