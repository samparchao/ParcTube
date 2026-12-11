package com.parctube.app.player

import android.app.Activity
import android.os.Build
import android.util.Log
import android.view.Display
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Auto frame rate, like SmartTube's: switches the TV's refresh rate to a multiple of the video's
 * frame rate (24 fps on 24/48 Hz, 25 on 50 Hz, 30 on 60 Hz) so motion doesn't judder, and puts
 * the original mode back when the player closes. Uses the window's preferred display mode, which
 * Fire TV and Android TV honour when the TV supports the mode.
 */
class AutoFrameRate(private val activity: Activity) {
    private var originalModeId: Int? = null
    private var appliedFor = 0f

    /** @return true when the display is switching (playback may pause briefly while the TV re-syncs) */
    fun apply(fps: Float): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || fps <= 0f || abs(fps - appliedFor) < 0.01f) return false
        val display = activity.window.decorView.display ?: return false
        val current = display.mode
        val target = pick(display.supportedModes.toList(), current, fps) ?: return false
        appliedFor = fps
        if (target.modeId == current.modeId) return false
        if (originalModeId == null) originalModeId = current.modeId
        Log.i("PTPLAY", "auto frame rate: ${fps}fps -> ${target.refreshRate}Hz (${target.physicalWidth}x${target.physicalHeight})")
        val attrs = activity.window.attributes
        attrs.preferredDisplayModeId = target.modeId
        activity.window.attributes = attrs
        return true
    }

    fun restore() {
        val id = originalModeId ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val attrs = activity.window.attributes
        attrs.preferredDisplayModeId = id
        activity.window.attributes = attrs
        originalModeId = null
        appliedFor = 0f
    }

    companion object {
        /** Same resolution, lowest refresh rate that is a whole multiple of the frame rate. */
        fun pick(modes: List<Display.Mode>, current: Display.Mode, fps: Float): Display.Mode? {
            val sameSize = modes.filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
            // 29.97/59.94 and 23.976 count as their NTSC rates.
            fun multiple(rate: Float): Int? {
                val m = (rate / fps).roundToInt()
                return if (m >= 1 && abs(rate - fps * m) < 0.06f * m) m else null
            }
            return sameSize.mapNotNull { mode -> multiple(mode.refreshRate)?.let { mode to it } }
                .minWithOrNull(compareBy<Pair<Display.Mode, Int>> { it.second }.thenBy { abs(it.first.refreshRate - fps * it.second) })
                ?.first
        }
    }
}
