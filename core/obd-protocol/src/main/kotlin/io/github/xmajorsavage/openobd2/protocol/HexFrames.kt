package io.github.xmajorsavage.openobd2.protocol

/** Helpers for turning cleaned ELM327 text lines into payload bytes. */
object HexFrames {

    private val HEX = Regex("[0-9A-F]+")

    /**
     * Converts cleaned response lines into a list of byte frames (one per line),
     * with CAN headers, ISO-TP length lines and ISO-TP PCI bytes removed.
     *
     * Handles: spaces on/off, 11-bit headers (7E8), 29-bit headers (18DAF110),
     * single frames (PCI 0L), first frames (PCI 1L LL) and consecutive frames (PCI 2N).
     */
    fun toFrames(lines: List<String>): List<List<Int>> {
        val frames = mutableListOf<List<Int>>()
        for (rawLine in lines) {
            var line = rawLine.uppercase().replace("SEARCHING...", "").trim()
            if (line.isEmpty()) continue
            val hadSpaces = line.contains(' ')
            var seq: Int? = null
            Regex("^([0-9A-F]):\\s*").find(line)?.let {
                seq = it.groupValues[1].toInt(16)
                line = line.substring(it.range.last + 1).trim()
            }
            var headerSeen = false
            var tokens = line.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (tokens.isEmpty() || tokens.any { !HEX.matches(it) }) continue

            if (hadSpaces) {
                if (tokens[0].length == 3 || tokens[0].length == 8) {
                    tokens = tokens.drop(1)
                    headerSeen = true
                }
                if (tokens.any { it.length != 2 }) continue
            } else {
                var s = tokens.joinToString("")
                // Bare ISO-TP total length line, e.g. "014"
                if (seq == null && s.length == 3) continue
                if (s.length % 2 == 1) { // 11-bit header (3 nibbles) with spaces off
                    s = s.drop(3)
                    headerSeen = true
                }
                tokens = s.chunked(2)
            }
            var bytes = tokens.map { it.toInt(16) }
            if (bytes.isEmpty()) continue

            if (seq != null) {
                // ELM formatted multi-frame line. With headers on, a PCI byte is still present.
                if (headerSeen) {
                    bytes = if (seq == 0) bytes.drop(2) else bytes.drop(1)
                }
            } else if (headerSeen) {
                val pci = bytes[0] shr 4
                bytes = when (pci) {
                    0 -> bytes.drop(1)
                    1 -> bytes.drop(2)
                    2 -> bytes.drop(1)
                    else -> bytes
                }
            }
            if (bytes.isNotEmpty()) frames += bytes
        }
        return frames
    }

    /** All payload bytes of all frames, in order. */
    fun allBytes(lines: List<String>): List<Int> = toFrames(lines).flatten()

    /**
     * Finds [marker] in the frames and returns everything after it. If the marker is in
     * the first frame of a multi-frame message, continuation frames are appended.
     */
    fun dataAfter(lines: List<String>, marker: List<Int>): List<Int>? {
        val frames = toFrames(lines)
        frames.forEachIndexed { index, frame ->
            val idx = indexOf(frame, marker)
            if (idx >= 0) {
                val out = frame.drop(idx + marker.size).toMutableList()
                if (index == 0) frames.drop(1).forEach { out += it }
                return out
            }
        }
        // Marker split across frames: search the concatenation.
        val all = frames.flatten()
        val idx = indexOf(all, marker)
        return if (idx >= 0) all.drop(idx + marker.size) else null
    }

    private fun indexOf(bytes: List<Int>, marker: List<Int>): Int {
        if (marker.isEmpty() || bytes.size < marker.size) return -1
        outer@ for (i in 0..bytes.size - marker.size) {
            for (j in marker.indices) if (bytes[i + j] != marker[j]) continue@outer
            return i
        }
        return -1
    }
}
