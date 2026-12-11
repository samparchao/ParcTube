package com.parctube.app.player

import android.media.MediaCodecList
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import java.util.Locale

/**
 * Format choice, SmartTube-style: instead of letting adaptive bitrate start low and climb,
 * play one format picked up front: the best at or below the preferred height, in the
 * preferred codec. Users can still pick any exact format, or switch adaptive back on.
 */
object VideoFormats {
    private const val AV1 = MimeTypes.VIDEO_AV1
    private const val VP9 = MimeTypes.VIDEO_VP9
    private const val AVC = MimeTypes.VIDEO_H264

    /** Codecs this device decodes in hardware, best compression first. Computed once. */
    val hardwareCodecs: List<String> by lazy {
        val infos = runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.toList() }.getOrDefault(emptyList())
        listOf(AV1, VP9, AVC).filter { mime ->
            infos.any { info ->
                !info.isEncoder && info.supportedTypes.any { it.equals(mime, ignoreCase = true) } && !isSoftware(info.name)
            }
        }
    }

    private fun isSoftware(name: String): Boolean {
        val n = name.lowercase(Locale.ROOT)
        return n.startsWith("omx.google.") || n.startsWith("c2.android.") || n.contains(".sw.") ||
            n.startsWith("omx.ffmpeg") || n.contains("software")
    }

    /** MIME types in preference order for the codec setting ("auto", "av1", "vp9", "avc"). */
    fun preferredMimeTypes(setting: String): List<String> {
        val auto = hardwareCodecs.ifEmpty { listOf(VP9, AVC) }
        return when (setting) {
            "av1" -> listOf(AV1) + (auto - AV1)
            "vp9" -> listOf(VP9) + (auto - VP9)
            "avc" -> listOf(AVC) + (auto - AVC)
            else -> auto
        }.distinct()
    }

    fun codecName(format: Format): String {
        val codecs = format.codecs.orEmpty().lowercase(Locale.ROOT)
        val mime = format.sampleMimeType.orEmpty()
        return when {
            codecs.startsWith("av01") || mime == AV1 -> "av1"
            codecs.startsWith("vp9") || codecs.startsWith("vp09") || mime == VP9 -> "vp9"
            codecs.startsWith("avc") || mime == AVC -> "avc"
            codecs.startsWith("hev") || codecs.startsWith("hvc") || mime == MimeTypes.VIDEO_H265 -> "hevc"
            else -> codecs.substringBefore('.').ifBlank { mime.substringAfter('/') }
        }
    }

    fun codecSetting(format: Format): String = when (codecName(format)) {
        "av1" -> "av1"
        "vp9" -> "vp9"
        "avc" -> "avc"
        else -> "auto"
    }

    /**
     * The quality name YouTube would use: a 1920x800 film is "1080p", a 1080x1920 Short too.
     */
    fun qualityOf(format: Format): Int {
        val w = format.width
        val h = format.height
        if (w <= 0 || h <= 0) return maxOf(h, 0)
        val long = maxOf(w, h)
        val byLongSide = when {
            long >= 7680 -> 4320
            long >= 3840 -> 2160
            long >= 2560 -> 1440
            long >= 1920 -> 1080
            long >= 1280 -> 720
            long >= 854 -> 480
            long >= 640 -> 360
            long >= 426 -> 240
            else -> 144
        }
        return maxOf(minOf(w, h), byLongSide)
    }

    /** "(2K) 1440p, 25fps, 8.76Mbps, vp9", as in SmartTube's format list. */
    fun label(format: Format): String {
        val h = qualityOf(format)
        val tag = when {
            h >= 4320 -> "(8K) "
            h >= 2160 -> "(4K) "
            h >= 1440 -> "(2K) "
            else -> ""
        }
        val fps = format.frameRate.takeIf { it > 0 }?.let { ", ${Math.round(it)}fps" } ?: ""
        val bitrate = listOf(format.averageBitrate, format.bitrate, format.peakBitrate).firstOrNull { it > 0 }
            ?.let { ", %.2fMbps".format(Locale.US, it / 1_000_000f) } ?: ""
        val hdr = if (format.colorInfo?.colorTransfer?.let { it == 6 || it == 7 } == true) " HDR" else ""
        return "$tag${h}p$fps$bitrate, ${codecName(format)}$hdr"
    }

    /** Short form for the OSD, e.g. "1080p60 · vp9". */
    fun shortLabel(format: Format): String {
        val h = qualityOf(format)
        val fps = format.frameRate.takeIf { it > 30.5f }?.let { Math.round(it).toString() } ?: ""
        return "${h}p$fps · ${codecName(format)}"
    }
}
