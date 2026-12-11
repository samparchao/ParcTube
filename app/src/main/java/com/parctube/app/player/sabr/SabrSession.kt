package com.parctube.app.player.sabr

import android.util.Base64
import android.util.Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** One audio or video format of a SABR stream, as the player response lists it. */
data class SabrFormat(
    val itag: Int,
    val lastModified: Long,
    val xtags: String?,
    val mimeType: String,
    val codecs: String,
    val isVideo: Boolean,
    val width: Int,
    val height: Int,
    val fps: Int,
    val bitrate: Int,
    val initEnd: Long,
    val indexStart: Long,
    val indexEnd: Long,
    val contentLength: Long,
    val language: String?,
    val audioTrackId: String?,
    val audioSampleRate: Int,
    val isDrc: Boolean,
) {
    val key: String get() = "$itag:${xtags.orEmpty()}"
    val isWebm: Boolean get() = mimeType.contains("webm")
    val headerLength: Long get() = indexEnd + 1
}

/** The server asked for a fresh player response (new stream URLs); the caller should refetch. */
class SabrReloadException : IOException("SABR: the server asked for a new player response")

/**
 * A SABR ("server ABR") playback session: YouTube's newer way of delivering a video, where the
 * client POSTs its state (position, chosen formats, what it already has) to one URL and gets
 * back a UMP stream of segments the server picks. The player here still asks for segments by
 * byte range from a DASH manifest; [SabrDataSource] turns each of those into a request here,
 * asking for the segment's start time with only its format enabled.
 *
 * Written for ParcTube from the protocol as documented by the open-source googlevideo project.
 */
class SabrSession(
    url: String,
    private val ustreamerConfig: ByteArray,
    private val poToken: ByteArray?,
    private val clientName: Int,
    private val clientVersion: String?,
    private val osName: String?,
    private val osVersion: String?,
    private val userAgent: String?,
    val formats: List<SabrFormat>,
    private val http: OkHttpClient,
) {
    companion object {
        private const val TAG = "PTSABR"
        private const val MAX_INT32 = Int.MAX_VALUE.toLong()
        private const val CACHE_LIMIT_BYTES = 40L * 1024 * 1024
        private val PROTOBUF = "application/x-protobuf".toMediaType()

        /** Innertube client name to the number SABR's ClientInfo carries. */
        val CLIENT_IDS = mapOf(
            "WEB" to 1, "MWEB" to 2, "ANDROID" to 3, "IOS" to 5, "iOS" to 5, "TVHTML5" to 7, "ANDROID_VR" to 28,
            "WEB_EMBEDDED_PLAYER" to 56, "WEB_CREATOR" to 62, "WEB_REMIX" to 67, "TVHTML5_SIMPLY" to 74,
            "WEB_KIDS" to 76, "TVHTML5_SIMPLY_EMBEDDED_PLAYER" to 85, "VISIONOS" to 101,
        )

        fun decodeBase64(value: String?): ByteArray? = value?.takeIf { it.isNotEmpty() }?.let {
            runCatching { Base64.decode(it, Base64.URL_SAFE or Base64.NO_WRAP) }
                .recoverCatching { _ -> Base64.decode(it, Base64.DEFAULT) }.getOrNull()
        }
    }

    @Volatile private var url: String = url
    private var requestNumber = 0
    private var playbackCookie: ByteArray? = null
    private var backoffUntil = 0L
    private val contexts = HashMap<Int, ByteArray>()
    private val activeContextTypes = HashSet<Int>()

    /** Formats the player is on now, sent so the server knows the whole selection. */
    @Volatile var activeVideo: SabrFormat? = formats.filter { it.isVideo }.maxByOrNull { it.height * 10_000 + it.bitrate / 1000 }
    @Volatile var activeAudio: SabrFormat? = formats.filter { !it.isVideo }.maxByOrNull { it.bitrate }

    private val headers = HashMap<String, ByteArray>()
    private val indexes = HashMap<String, SegmentIndex?>()
    /** format key -> segment number -> bytes */
    private val segments = HashMap<String, java.util.TreeMap<Int, ByteArray>>()
    /** format key -> byte offset in the file -> segment number, when the server says it */
    private val byteStarts = HashMap<String, HashMap<Long, Int>>()
    private val cacheOrder = LinkedHashMap<Pair<String, Int>, Int>()
    private var cachedBytes = 0L
    private val lock = Object()
    private val netLock = Object()

    @Volatile var released = false

    fun format(index: Int): SabrFormat = formats[index]

    fun release() {
        released = true
        synchronized(lock) {
            headers.clear(); segments.clear(); byteStarts.clear(); cacheOrder.clear(); cachedBytes = 0
        }
    }

    // ---- What the data source asks for -------------------------------------------------

    /** The format's first bytes (init and index), fetched on first use. */
    fun header(format: SabrFormat): ByteArray {
        synchronized(lock) { headers[format.key] }?.let { return it }
        synchronized(netLock) {
            synchronized(lock) { headers[format.key] }?.let { return it }
            for (attempt in 0 until 3) {
                fetch(format, playerTimeMs = 0, isInit = true)
                synchronized(lock) { headers[format.key] }?.let { return it }
            }
        }
        throw IOException("SABR: no header for itag ${format.itag}")
    }

    fun index(format: SabrFormat): SegmentIndex? {
        synchronized(lock) { if (indexes.containsKey(format.key)) return indexes[format.key] }
        val header = header(format)
        val idx = SegmentIndex.parse(header, format.indexStart.toInt(), format.isWebm)
        if (idx == null) Log.w(TAG, "no segment index for itag ${format.itag} (header ${header.size} bytes)")
        synchronized(lock) { indexes[format.key] = idx }
        return idx
    }

    /** Media segment [i] (0-based, as the index lists it), which starts at byte [offset]. */
    fun segment(format: SabrFormat, i: Int, offset: Long, startMs: Long): ByteArray {
        if (format.isVideo) activeVideo = format else activeAudio = format
        take(format, i, offset)?.let { return it }
        synchronized(netLock) {
            take(format, i, offset)?.let { return it }
            var time = startMs
            for (attempt in 0 until 4) {
                if (released) throw IOException("SABR: released")
                val got = fetch(format, playerTimeMs = time, isInit = false)
                take(format, i, offset)?.let { return it }
                // The server may start just after the time asked for; nudge back for the next try.
                if (got > 0) time = (time - 500).coerceAtLeast(0)
            }
        }
        throw IOException("SABR: segment ${i + 1} of itag ${format.itag} not delivered")
    }

    private fun take(format: SabrFormat, i: Int, offset: Long): ByteArray? = synchronized(lock) {
        val seq = byteStarts[format.key]?.get(offset) ?: (i + 1)
        val data = segments[format.key]?.remove(seq) ?: return@synchronized null
        cacheOrder.remove(format.key to seq)
        cachedBytes -= data.size
        data
    }

    // ---- The request --------------------------------------------------------------------

    private fun formatId(w: ProtoWriter, field: Int, f: SabrFormat) = w.message(field) {
        int(1, f.itag)
        int(2, f.lastModified)
        string(3, f.xtags?.takeIf { it.isNotEmpty() })
    }

    private fun buildRequest(format: SabrFormat, playerTimeMs: Long, isInit: Boolean): ByteArray {
        val other = if (format.isVideo) activeAudio else activeVideo
        val video = if (format.isVideo) format else activeVideo
        val audio = if (format.isVideo) activeAudio else format
        val (ctxSend, ctxUnsent) = synchronized(lock) {
            contexts.filterKeys { it in activeContextTypes }.toList() to activeContextTypes.filter { it !in contexts }
        }
        return ProtoWriter().apply {
            message(1) { // ClientAbrState
                if (format.isVideo) { int(16, format.height); int(21, format.height) }
                int(18, 1920); int(19, 1080)
                bool(22, false)
                int(23, format.bitrate.toLong().coerceAtLeast(1_000_000))
                int(28, playerTimeMs)
                float(35, 1f)
                int(40, if (format.isVideo) 2 else 1) // only this track's media
                bool(46, format.isDrc)
                int(68, 0)
                if (!format.isVideo) string(69, format.audioTrackId)
            }
            // Formats we already have the header of, and the other track's, so the server doesn't resend them.
            if (!isInit) formatId(this, 2, format)
            if (other != null) formatId(this, 2, other)
            if (other != null) message(3) { // BufferedRange: the other track counts as fully buffered
                formatId(this, 1, other)
                int(2, 0L); int(3, MAX_INT32); int(4, Int.MAX_VALUE); int(5, Int.MAX_VALUE)
                message(6) { int(1, 0L); int(2, MAX_INT32); int(3, 1000) }
            }
            bytes(5, ustreamerConfig)
            audio?.let { formatId(this, 16, it) }
            video?.let { formatId(this, 17, it) }
            message(19) { // StreamerContext
                message(1) {
                    string(1, "en")
                    int(16, clientName)
                    string(17, clientVersion)
                    string(18, osName)
                    string(19, osVersion)
                }
                bytes(2, poToken)
                bytes(3, playbackCookie)
                for ((type, value) in ctxSend) message(5) { int(1, type); bytes(2, value) }
                for (type in ctxUnsent) int(6, type)
            }
        }.bytes()
    }

    /**
     * One request and its answer, stored in the cache. Returns how many media segments came.
     * Follows redirects and context updates that come without media.
     */
    private fun fetch(format: SabrFormat, playerTimeMs: Long, isInit: Boolean): Int {
        var media = 0
        for (round in 0 until 4) {
            val wait = backoffUntil - System.currentTimeMillis()
            if (wait > 0) Thread.sleep(wait.coerceAtMost(10_000))
            val body = buildRequest(format, playerTimeMs, isInit)
            val rn = requestNumber++
            val requestUrl = url + (if (url.contains('?')) "&" else "?") + "rn=$rn"
            val request = Request.Builder().url(requestUrl)
                .post(body.toRequestBody(PROTOBUF))
                .header("Accept", "application/vnd.yt-ump")
                .header("Accept-Encoding", "identity")
                .apply { userAgent?.let { header("User-Agent", it) } }
                .build()
            val started = System.currentTimeMillis()
            val bytes = http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("SABR: HTTP ${response.code}")
                response.body?.bytes() ?: ByteArray(0)
            }
            val result = handleResponse(bytes)
            media += result.media
            Log.i(TAG, "rn=$rn itag=${format.itag} ${if (isInit) "init" else "t=$playerTimeMs"} -> ${bytes.size} B, " +
                "${result.media} segs${result.note} in ${System.currentTimeMillis() - started} ms")
            if (result.reload) throw SabrReloadException()
            result.error?.let { throw IOException("SABR error: $it") }
            if (result.media > 0 || !result.retry) break
        }
        return media
    }

    private class Result(var media: Int = 0, var retry: Boolean = false, var reload: Boolean = false, var error: String? = null, var note: String = "")

    private class Pending(val formatKey: String, val isInit: Boolean, val seq: Int, val byteStart: Long?) {
        val out = java.io.ByteArrayOutputStream()
    }

    private fun handleResponse(data: ByteArray): Result {
        val result = Result()
        val pending = HashMap<Long, Pending>()
        for (part in Ump.parts(data)) {
            when (part.type) {
                Ump.MEDIA_HEADER -> {
                    val h = ProtoReader.parse(part.payload())
                    val fid = h.message(13)
                    val itag = h.int(3) ?: fid?.int(1) ?: continue
                    val xtags = h.string(5) ?: fid?.string(3)
                    pending[h.long(1) ?: 0L] = Pending("$itag:${xtags.orEmpty()}", h.bool(8) == true, h.int(9) ?: -1, h.long(6))
                }
                Ump.MEDIA -> {
                    val (id, start) = Ump.readVarint(part.data, part.offset, part.offset + part.size) ?: continue
                    pending[id]?.out?.write(part.data, start, part.offset + part.size - start)
                }
                Ump.MEDIA_END -> {
                    val (id, _) = Ump.readVarint(part.data, part.offset, part.offset + part.size) ?: continue
                    val p = pending.remove(id) ?: continue
                    store(p)
                    if (!p.isInit) result.media++
                }
                Ump.NEXT_REQUEST_POLICY -> {
                    val policy = ProtoReader.parse(part.payload())
                    policy.bytes(7)?.let { playbackCookie = it }
                    val backoff = policy.int(4) ?: 0
                    if (backoff > 0) { backoffUntil = System.currentTimeMillis() + backoff; result.note += " backoff=$backoff" }
                }
                Ump.SABR_REDIRECT -> {
                    ProtoReader.parse(part.payload()).string(1)?.let { url = it; result.retry = true; result.note += " redirect" }
                }
                Ump.SABR_ERROR -> {
                    val e = ProtoReader.parse(part.payload())
                    result.error = "${e.string(1)} ${e.int(2)}"
                }
                Ump.SABR_CONTEXT_UPDATE -> {
                    val u = ProtoReader.parse(part.payload())
                    val type = u.int(1)
                    val value = u.bytes(3)
                    if (type != null && value != null && value.isNotEmpty()) {
                        synchronized(lock) {
                            if (!contexts.containsKey(type) || u.int(5) == 1) contexts[type] = value
                            if (u.bool(4) == true) activeContextTypes.add(type)
                        }
                        result.retry = true
                        result.note += " ctx=$type"
                    }
                }
                Ump.SABR_CONTEXT_SENDING_POLICY -> {
                    val p = ProtoReader.parse(part.payload())
                    synchronized(lock) {
                        activeContextTypes.addAll(p.longs(1).map { it.toInt() })
                        activeContextTypes.removeAll(p.longs(2).map { it.toInt() }.toSet())
                        p.longs(3).forEach { contexts.remove(it.toInt()) }
                    }
                }
                Ump.STREAM_PROTECTION_STATUS -> {
                    val status = ProtoReader.parse(part.payload()).int(1)
                    result.note += " protection=$status"
                    if (status == 3) result.error = "stream protection (attestation required)"
                }
                Ump.RELOAD_PLAYER_RESPONSE -> result.reload = true
            }
        }
        return result
    }

    private fun store(p: Pending) {
        val bytes = p.out.toByteArray()
        synchronized(lock) {
            if (p.isInit) {
                headers[p.formatKey] = bytes
                return
            }
            if (p.seq < 0) return
            val map = segments.getOrPut(p.formatKey) { java.util.TreeMap() }
            map.put(p.seq, bytes)?.let { cachedBytes -= it.size }
            p.byteStart?.let { byteStarts.getOrPut(p.formatKey) { HashMap() }[it] = p.seq }
            cacheOrder.remove(p.formatKey to p.seq)
            cacheOrder[p.formatKey to p.seq] = bytes.size
            cachedBytes += bytes.size
            // Oldest first, past the limit.
            val it = cacheOrder.entries.iterator()
            while (cachedBytes > CACHE_LIMIT_BYTES && it.hasNext()) {
                val (k, _) = it.next()
                if (k.first == p.formatKey && k.second == p.seq) continue
                segments[k.first]?.remove(k.second)?.let { cachedBytes -= it.size }
                it.remove()
            }
        }
    }
}
