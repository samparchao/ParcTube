package com.parctube.app.player.sabr

/**
 * YouTube's UMP container ("application/vnd.yt-ump"): a run of parts, each a type and a size
 * in UMP's own variable-length integer (the first byte's leading ones give the byte count),
 * then the payload.
 */
object Ump {
    // Part types this player reads.
    const val MEDIA_HEADER = 20
    const val MEDIA = 21
    const val MEDIA_END = 22
    const val NEXT_REQUEST_POLICY = 35
    const val FORMAT_INITIALIZATION_METADATA = 42
    const val SABR_REDIRECT = 43
    const val SABR_ERROR = 44
    const val SABR_SEEK = 45
    const val RELOAD_PLAYER_RESPONSE = 46
    const val SABR_CONTEXT_UPDATE = 57
    const val STREAM_PROTECTION_STATUS = 58
    const val SABR_CONTEXT_SENDING_POLICY = 59
    const val SNACKBAR_MESSAGE = 67

    class Part(val type: Int, val data: ByteArray, val offset: Int, val size: Int) {
        fun payload(): ByteArray = data.copyOfRange(offset, offset + size)
    }

    /** Reads a UMP integer at [pos]; returns value and the position after it, or null if cut off. */
    fun readVarint(data: ByteArray, pos: Int, end: Int = data.size): Pair<Long, Int>? {
        if (pos >= end) return null
        val first = data[pos].toInt() and 0xFF
        val length = when {
            first < 0x80 -> 1
            first < 0xC0 -> 2
            first < 0xE0 -> 3
            first < 0xF0 -> 4
            else -> 5
        }
        if (pos + length > end) return null
        fun b(i: Int) = (data[pos + i].toLong() and 0xFF)
        val value = when (length) {
            1 -> first.toLong()
            2 -> (first.toLong() and 0x3F) or (b(1) shl 6)
            3 -> (first.toLong() and 0x1F) or (b(1) shl 5) or (b(2) shl 13)
            4 -> (first.toLong() and 0x0F) or (b(1) shl 4) or (b(2) shl 12) or (b(3) shl 20)
            else -> b(1) or (b(2) shl 8) or (b(3) shl 16) or (b(4) shl 24)
        }
        return value to pos + length
    }

    /** All complete parts of a response body. A cut-off last part is dropped. */
    fun parts(data: ByteArray): List<Part> {
        val out = ArrayList<Part>()
        var pos = 0
        while (pos < data.size) {
            val (type, p1) = readVarint(data, pos) ?: break
            val (size, p2) = readVarint(data, p1) ?: break
            if (p2 + size > data.size) break
            out.add(Part(type.toInt(), data, p2, size.toInt()))
            pos = p2 + size.toInt()
        }
        return out
    }

    /** Writes a UMP integer (used by tests to build answers). */
    fun writeVarint(value: Long, out: java.io.ByteArrayOutputStream) {
        when {
            value < 0x80 -> out.write(value.toInt())
            value < 0x4000 -> { out.write(0x80 or (value and 0x3F).toInt()); out.write((value ushr 6).toInt() and 0xFF) }
            value < 0x200000 -> {
                out.write(0xC0 or (value and 0x1F).toInt()); out.write((value ushr 5).toInt() and 0xFF); out.write((value ushr 13).toInt() and 0xFF)
            }
            value < 0x10000000 -> {
                out.write(0xE0 or (value and 0x0F).toInt()); out.write((value ushr 4).toInt() and 0xFF)
                out.write((value ushr 12).toInt() and 0xFF); out.write((value ushr 20).toInt() and 0xFF)
            }
            else -> { out.write(0xF0); for (i in 0 until 4) out.write((value ushr (8 * i)).toInt() and 0xFF) }
        }
    }
}
