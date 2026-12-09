package com.parctube.app.ui.deviceinfo

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.view.Display
import android.view.WindowManager
import java.io.File

/**
 * Reads the hardware facts the plan needs (chipset, RAM, decoders, HDR) straight from the TV,
 * so codec and quality defaults can be chosen without ADB.
 */
object DeviceInfo {
    data class Section(val title: String, val rows: List<Pair<String, String>>)

    fun collect(context: Context): List<Section> = listOf(device(context), display(context), codecs())

    private fun device(context: Context): Section {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val cpuHardware = runCatching {
            File("/proc/cpuinfo").readLines().firstOrNull { it.startsWith("Hardware") }?.substringAfter(":")?.trim()
        }.getOrNull()
        return Section(
            "Device",
            listOf(
                "Model" to "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})",
                "Android / API" to "${Build.VERSION.RELEASE} / ${Build.VERSION.SDK_INT}",
                "Build" to Build.DISPLAY,
                "Board / hardware" to "${Build.BOARD} / ${Build.HARDWARE}",
                "CPU" to (cpuHardware ?: "?") + " · ${Runtime.getRuntime().availableProcessors()} cores · ${Build.SUPPORTED_ABIS.joinToString()}",
                "RAM total" to "%.2f GB".format(mem.totalMem / 1e9),
                "RAM available" to "%.2f GB".format(mem.availMem / 1e9),
                "Low-RAM device" to am.isLowRamDevice.toString(),
                "App heap (normal / large)" to "${am.memoryClass} MB / ${am.largeMemoryClass} MB",
            ),
        )
    }

    @Suppress("DEPRECATION")
    private fun display(context: Context): Section {
        val display = (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay
        val modes = display.supportedModes.joinToString { "${it.physicalWidth}x${it.physicalHeight}@${"%.0f".format(it.refreshRate)}" }
        val hdr = display.hdrCapabilities?.supportedHdrTypes?.joinToString {
            when (it) {
                Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "Dolby Vision"
                Display.HdrCapabilities.HDR_TYPE_HDR10 -> "HDR10"
                Display.HdrCapabilities.HDR_TYPE_HLG -> "HLG"
                else -> "type $it"
            }
        }.orEmpty().ifBlank { "none reported" }
        return Section(
            "Display",
            listOf(
                "Current mode" to display.mode.let { "${it.physicalWidth}x${it.physicalHeight}@${"%.2f".format(it.refreshRate)}" },
                "Supported modes" to modes,
                "HDR" to hdr,
            ),
        )
    }

    private val codecTypes = listOf(
        "video/avc" to "H.264",
        "video/hevc" to "HEVC",
        "video/x-vnd.on2.vp9" to "VP9",
        "video/av01" to "AV1",
        "audio/opus" to "Opus",
        "audio/mp4a-latm" to "AAC",
        "audio/eac3" to "E-AC3",
    )

    private fun codecs(): Section {
        val decoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder }
        val rows = codecTypes.map { (mime, label) ->
            val matching = decoders.filter { info -> info.supportedTypes.any { it.equals(mime, true) } }
            label to if (matching.isEmpty()) "not supported" else matching.joinToString("\n") { describe(it, mime) }
        }
        return Section("Decoders", rows)
    }

    private fun describe(info: MediaCodecInfo, mime: String): String {
        // isHardwareAccelerated is API 29+; on Fire OS 7 (API 28) infer from the codec name.
        val software = info.name.startsWith("OMX.google.") || info.name.startsWith("c2.android.")
        val kind = if (software) "SW" else "HW"
        val caps = runCatching { info.getCapabilitiesForType(mime) }.getOrNull()
        val video = caps?.videoCapabilities ?: return "${info.name} [$kind]"
        fun ok(w: Int, h: Int, fps: Double) = runCatching { video.areSizeAndRateSupported(w, h, fps) }.getOrDefault(false)
        val best = when {
            ok(3840, 2160, 60.0) -> "4K60"
            ok(3840, 2160, 30.0) -> "4K30"
            ok(1920, 1080, 60.0) -> "1080p60"
            ok(1920, 1080, 30.0) -> "1080p30"
            else -> "max ${video.supportedWidths.upper}x${video.supportedHeights.upper}"
        }
        val hdr = caps.profileLevels.any {
            it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10 ||
                it.profile == MediaCodecInfo.CodecProfileLevel.VP9Profile2HDR ||
                it.profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10
        }
        return "${info.name} [$kind] $best${if (hdr) " HDR" else ""}"
    }
}
