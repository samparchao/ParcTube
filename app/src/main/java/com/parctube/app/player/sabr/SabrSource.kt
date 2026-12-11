package com.parctube.app.player.sabr

import android.util.Log
import com.liskovsoft.mediaserviceinterfaces.data.MediaFormat
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo
import okhttp3.OkHttpClient

/**
 * Turns a SABR-only player response into a [SabrSession] and a DASH manifest whose
 * representations point at it (`sabr://f/<n>`), so Media3's DASH player can play it.
 */
object SabrSource {
    private const val TAG = "PTSABR"

    private fun range(text: String?): LongArray? {
        val parts = text?.split('-') ?: return null
        if (parts.size != 2) return null
        val a = parts[0].trim().toLongOrNull() ?: return null
        val b = parts[1].trim().toLongOrNull() ?: return null
        return if (b > a || (a == 0L && b > 0)) longArrayOf(a, b) else null
    }

    private fun toFormat(f: MediaFormat): SabrFormat? {
        val mime = f.mimeType ?: return null
        val init = range(f.init) ?: return null
        val index = range(f.index) ?: return null
        if (f.isOtf) return null
        val itag = f.iTag?.toIntOrNull() ?: return null
        val isVideo = mime.startsWith("video/")
        if (!isVideo && !mime.startsWith("audio/")) return null
        val codecs = Regex("codecs=\"([^\"]+)\"").find(mime)?.groupValues?.get(1) ?: return null
        return SabrFormat(
            itag = itag,
            lastModified = f.lmt?.toLongOrNull() ?: 0L,
            xtags = f.xtags?.takeIf { it.isNotBlank() },
            mimeType = mime.substringBefore(';').trim(),
            codecs = codecs,
            isVideo = isVideo,
            width = f.width,
            height = f.height,
            fps = f.fps?.toIntOrNull() ?: 30,
            bitrate = f.bitrate?.toIntOrNull() ?: 0,
            initEnd = init[1],
            indexStart = index[0],
            indexEnd = index[1],
            contentLength = f.clen?.toLongOrNull() ?: 0L,
            language = f.language,
            audioTrackId = f.audioTrackId,
            audioSampleRate = f.audioSamplingRate?.toIntOrNull() ?: 48_000,
            isDrc = f.isDrc,
        )
    }

    /** True when this answer can be played over SABR here: a SABR URL, its config and indexed formats. */
    fun canPlay(info: MediaItemFormatInfo): Boolean =
        !info.isLive && !info.serverAbrStreamingUrl.isNullOrEmpty() && !info.videoPlaybackUstreamerConfig.isNullOrEmpty() &&
            info.adaptiveFormats.orEmpty().mapNotNull(::toFormat).let { fs -> fs.any { it.isVideo } && fs.any { !it.isVideo } }

    class Built(val session: SabrSession, val manifestXml: String)

    fun build(info: MediaItemFormatInfo, http: OkHttpClient): Built {
        // The player can only play VP9/AVC/AV1/Opus/AAC; skip voice-boost copies.
        val formats = info.adaptiveFormats.orEmpty().filter { !it.isVb }.mapNotNull(::toFormat)
            .distinctBy { it.key + it.isDrc + it.audioTrackId }
        val client = info.clientInfo
        val session = SabrSession(
            url = info.serverAbrStreamingUrl,
            ustreamerConfig = SabrSession.decodeBase64(info.videoPlaybackUstreamerConfig) ?: error("bad ustreamer config"),
            poToken = SabrSession.decodeBase64(info.poToken),
            clientName = SabrSession.CLIENT_IDS[client?.clientName] ?: 7,
            clientVersion = client?.clientVersion,
            osName = client?.osName,
            osVersion = client?.osVersion,
            userAgent = client?.userAgent,
            formats = formats,
            http = http,
        )
        Log.i(TAG, "SABR session: client=${client?.clientName} ${client?.clientVersion} formats=" +
            formats.joinToString { "${it.itag}${if (it.isVideo) "/${it.height}p" else ""}" } + " poToken=${info.poToken != null}")
        val durationMs = info.mediaDurationMs.takeIf { it > 0 } ?: ((info.lengthSeconds?.toLongOrNull() ?: 0L) * 1000)
        return Built(session, manifest(formats, durationMs, info.subtitles.orEmpty()))
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun manifest(formats: List<SabrFormat>, durationMs: Long, subtitles: List<com.liskovsoft.mediaserviceinterfaces.data.MediaSubtitle>): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\" profiles=\"urn:mpeg:dash:profile:isoff-on-demand:2011\" type=\"static\" ")
        sb.append("minBufferTime=\"PT1.5S\" mediaPresentationDuration=\"PT${durationMs / 1000.0}S\">\n<Period>\n")
        var setId = 0
        val groups = formats.withIndex().groupBy { (_, f) -> Triple(f.isVideo, f.mimeType, if (f.isVideo) null else (f.audioTrackId ?: f.language)) }
        for ((key, members) in groups) {
            val (isVideo, mime, track) = key
            val lang = members.first().value.language
            sb.append("<AdaptationSet id=\"${setId++}\" mimeType=\"$mime\" subsegmentAlignment=\"true\"")
            if (!isVideo && lang != null) sb.append(" lang=\"${esc(lang)}\"")
            sb.append(">\n")
            if (!isVideo) {
                val isDefault = track == null || members.any { it.value.audioTrackId?.contains("original") == true } ||
                    groups.keys.count { !it.first } == 1
                sb.append("<Role schemeIdUri=\"urn:mpeg:dash:role:2011\" value=\"${if (isDefault) "main" else "alternate"}\"/>\n")
            }
            for ((i, f) in members) {
                sb.append("<Representation id=\"${f.itag}${if (f.isDrc) "-drc" else ""}${if (!f.isVideo && f.audioTrackId != null) "-" + esc(f.audioTrackId) else ""}\" ")
                sb.append("codecs=\"${esc(f.codecs)}\" bandwidth=\"${f.bitrate}\" startWithSAP=\"1\"")
                if (f.isVideo) sb.append(" width=\"${f.width}\" height=\"${f.height}\" frameRate=\"${f.fps}\"")
                else sb.append(" audioSamplingRate=\"${f.audioSampleRate}\"")
                sb.append(">\n<BaseURL>sabr://f/$i</BaseURL>\n")
                sb.append("<SegmentBase indexRange=\"${f.indexStart}-${f.indexEnd}\" indexRangeExact=\"true\">")
                sb.append("<Initialization range=\"0-${f.initEnd}\"/></SegmentBase>\n</Representation>\n")
            }
            sb.append("</AdaptationSet>\n")
        }
        // Captions are plain files: the normal HTTP data source fetches them.
        for (sub in subtitles) {
            val url = sub.baseUrl ?: continue
            val mime = sub.mimeType ?: "text/vtt"
            sb.append("<AdaptationSet id=\"${setId++}\" mimeType=\"${esc(mime)}\" lang=\"${esc(sub.languageCode ?: "und")}\">\n")
            sb.append("<Role schemeIdUri=\"urn:mpeg:dash:role:2011\" value=\"subtitle\"/>\n")
            sb.append("<Label>${esc(sub.name ?: sub.languageCode ?: "Captions")}</Label>\n")
            sb.append("<Representation id=\"sub$setId\" bandwidth=\"268\"${sub.codecs?.let { " codecs=\"${esc(it)}\"" } ?: ""}>\n")
            sb.append("<BaseURL>${esc(url)}</BaseURL>\n</Representation>\n</AdaptationSet>\n")
        }
        sb.append("</Period>\n</MPD>\n")
        return sb.toString()
    }

    /**
     * Test mode (`sabrtest:<server>`): formats described by ci/fake_sabr_server.py, which answers
     * like YouTube's SABR endpoint from local files. Lets the emulator tests play through this
     * client, since YouTube refuses CI machines.
     */
    fun buildTest(server: String, http: OkHttpClient, webm: Boolean): Built {
        val json = http.newCall(okhttp3.Request.Builder().url("$server/info.json").build()).execute().use { it.body!!.string() }
        val arr = org.json.JSONArray(json)
        val formats = (0 until arr.length()).map { arr.getJSONObject(it) }.filter { it.getString("mime").contains("webm") == webm }.map { o ->
            val init = range(o.getString("init"))!!
            val index = range(o.getString("index"))!!
            SabrFormat(o.getInt("itag"), o.getLong("lmt"), null, o.getString("mime"), o.getString("codecs"), o.getBoolean("video"),
                320, 180, 25, if (o.getBoolean("video")) 400_000 else 64_000, init[1], index[0], index[1], o.getLong("clen"),
                null, null, 48_000, false)
        }
        val session = SabrSession("$server/sabr", byteArrayOf(8, 1), null, 7, "7.20251201", "Android", "9", null, formats, http)
        val duration = (0 until arr.length()).maxOf { arr.getJSONObject(it).getLong("durationMs") }
        return Built(session, manifest(formats, duration, emptyList()))
    }
}
