package com.parctube.app.player.sabr

/**
 * Where each media segment of a format starts, in bytes and in time, read from the format's
 * header (MP4 "sidx" box or WebM "Cues"). The player asks for segments by byte range; SABR
 * serves them by time, so this is the bridge between the two.
 */
class SegmentIndex(val offsets: LongArray, val startMs: LongArray) {
    val size get() = offsets.size

    /** The segment that starts at, or contains, [position]. -1 before the first segment. */
    fun find(position: Long): Int {
        var lo = 0
        var hi = offsets.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (offsets[mid] <= position) { found = mid; lo = mid + 1 } else hi = mid - 1
        }
        return found
    }

    companion object {
        /**
         * @param header the format's first bytes, through the end of its index range
         * @param indexStart where the index (sidx or Cues) starts
         */
        fun parse(header: ByteArray, indexStart: Int, webm: Boolean): SegmentIndex? = runCatching {
            if (webm) parseCues(header, indexStart) else parseSidx(header, indexStart)
        }.getOrNull()

        private fun u32(d: ByteArray, p: Int): Long =
            ((d[p].toLong() and 0xFF) shl 24) or ((d[p + 1].toLong() and 0xFF) shl 16) or
                ((d[p + 2].toLong() and 0xFF) shl 8) or (d[p + 3].toLong() and 0xFF)

        private fun u64(d: ByteArray, p: Int): Long = (u32(d, p) shl 32) or u32(d, p + 4)

        private fun parseSidx(d: ByteArray, start: Int): SegmentIndex? {
            var p = start
            // Skip any boxes before the sidx.
            while (p + 8 <= d.size) {
                val size = u32(d, p).toInt()
                val type = String(d, p + 4, 4, Charsets.US_ASCII)
                if (type == "sidx") break
                if (size < 8) return null
                p += size
            }
            if (p + 8 > d.size) return null
            val boxSize = u32(d, p)
            val boxEnd = p + boxSize
            val version = d[p + 8].toInt()
            var q = p + 12
            q += 4 // reference_ID
            val timescale = u32(d, q); q += 4
            val earliest: Long
            val firstOffset: Long
            if (version == 0) { earliest = u32(d, q); firstOffset = u32(d, q + 4); q += 8 } else { earliest = u64(d, q); firstOffset = u64(d, q + 8); q += 16 }
            q += 2
            val count = ((d[q].toInt() and 0xFF) shl 8) or (d[q + 1].toInt() and 0xFF); q += 2
            val offsets = LongArray(count)
            val times = LongArray(count)
            var offset = boxEnd + firstOffset
            var time = earliest
            for (i in 0 until count) {
                val ref = u32(d, q)
                val duration = u32(d, q + 4)
                q += 12
                offsets[i] = offset
                times[i] = time * 1000 / timescale
                offset += ref and 0x7FFFFFFF
                time += duration
            }
            return SegmentIndex(offsets, times)
        }

        // ---- WebM (EBML) ----

        private class Element(val id: Long, val dataStart: Int, val size: Long)

        private fun readElement(d: ByteArray, p: Int): Element? {
            if (p >= d.size) return null
            val first = d[p].toInt() and 0xFF
            val idLen = Integer.numberOfLeadingZeros(first) - 23
            if (idLen !in 1..4 || p + idLen > d.size) return null
            var id = 0L
            for (i in 0 until idLen) id = (id shl 8) or (d[p + i].toLong() and 0xFF)
            val sp = p + idLen
            if (sp >= d.size) return null
            val sFirst = d[sp].toInt() and 0xFF
            val sLen = Integer.numberOfLeadingZeros(sFirst) - 23
            if (sLen !in 1..8 || sp + sLen > d.size) return null
            var size = (sFirst and (0xFF shr sLen)).toLong()
            var allOnes = size == (0xFF shr sLen).toLong()
            for (i in 1 until sLen) {
                val b = d[sp + i].toLong() and 0xFF
                if (b != 0xFFL) allOnes = false
                size = (size shl 8) or b
            }
            return Element(id, sp + sLen, if (allOnes) -1 else size)
        }

        private fun uint(d: ByteArray, p: Int, len: Long): Long {
            var v = 0L
            for (i in 0 until len.toInt()) v = (v shl 8) or (d[p + i].toLong() and 0xFF)
            return v
        }

        private const val ID_SEGMENT = 0x18538067L
        private const val ID_INFO = 0x1549A966L
        private const val ID_TIMECODE_SCALE = 0x2AD7B1L
        private const val ID_CUES = 0x1C53BB6BL
        private const val ID_CUE_POINT = 0xBBL
        private const val ID_CUE_TIME = 0xB3L
        private const val ID_CUE_TRACK_POSITIONS = 0xB7L
        private const val ID_CUE_CLUSTER_POSITION = 0xF1L

        private fun parseCues(d: ByteArray, indexStart: Int): SegmentIndex? {
            // Find the Segment's data start and the timecode scale.
            var p = 0
            var segmentDataStart = -1
            var scaleNs = 1_000_000L
            while (p < d.size) {
                val e = readElement(d, p) ?: break
                if (e.id == ID_SEGMENT) { segmentDataStart = e.dataStart; p = e.dataStart; continue }
                if (e.id == ID_INFO) {
                    var q = e.dataStart
                    val end = e.dataStart + e.size
                    while (q < end) {
                        val c = readElement(d, q) ?: break
                        if (c.id == ID_TIMECODE_SCALE) scaleNs = uint(d, c.dataStart, c.size)
                        q = (c.dataStart + c.size).toInt()
                    }
                }
                if (e.id == ID_CUES || e.size < 0) break
                p = (e.dataStart + e.size).toInt()
            }
            if (segmentDataStart < 0) return null
            val cues = readElement(d, indexStart)?.takeIf { it.id == ID_CUES } ?: return null
            val offsets = ArrayList<Long>()
            val times = ArrayList<Long>()
            var q = cues.dataStart
            val end = minOf(d.size.toLong(), cues.dataStart + cues.size).toInt()
            while (q < end) {
                val cp = readElement(d, q) ?: break
                if (cp.id == ID_CUE_POINT) {
                    var r = cp.dataStart
                    val cpEnd = (cp.dataStart + cp.size).toInt()
                    var time = -1L
                    var pos = -1L
                    while (r < cpEnd) {
                        val c = readElement(d, r) ?: break
                        when (c.id) {
                            ID_CUE_TIME -> time = uint(d, c.dataStart, c.size)
                            ID_CUE_TRACK_POSITIONS -> {
                                var s = c.dataStart
                                val tEnd = (c.dataStart + c.size).toInt()
                                while (s < tEnd) {
                                    val t = readElement(d, s) ?: break
                                    if (t.id == ID_CUE_CLUSTER_POSITION && pos < 0) pos = uint(d, t.dataStart, t.size)
                                    s = (t.dataStart + t.size).toInt()
                                }
                            }
                        }
                        r = (c.dataStart + c.size).toInt()
                    }
                    if (time >= 0 && pos >= 0) {
                        offsets.add(segmentDataStart + pos)
                        times.add(time * scaleNs / 1_000_000)
                    }
                }
                q = (cp.dataStart + cp.size).toInt()
            }
            if (offsets.isEmpty()) return null
            return SegmentIndex(offsets.toLongArray(), times.toLongArray())
        }
    }
}
