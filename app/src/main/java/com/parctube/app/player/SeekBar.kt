package com.parctube.app.player

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.imageLoader
import coil.request.ImageRequest
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemStoryboard
import com.liskovsoft.mediaserviceinterfaces.data.SponsorSegment
import com.parctube.app.data.Chapter
import com.parctube.app.data.Segment
import com.parctube.app.ui.theme.Parc

val SponsorColor = Color(0xFF3DDC97)
val PromoColor = Color(0xFFF5C542)
val OtherSegmentColor = Color(0xFF5B9DFF)

fun segmentColor(category: String) = when (category) {
    SponsorSegment.CATEGORY_SPONSOR -> SponsorColor
    SponsorSegment.CATEGORY_SELF_PROMO -> PromoColor
    else -> OtherSegmentColor
}

/**
 * Seek bar: played / buffered, chapter gaps, SponsorBlock segments, and the scrub position
 * ([seekMs]) when the user is seeking. Key handling lives in the player screen.
 */
@Composable
fun SeekBar(
    positionMs: Long,
    bufferedMs: Long,
    durationMs: Long,
    seekMs: Long?,
    chapters: List<Chapter>,
    segments: List<Segment>,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    Canvas(
        modifier
            .fillMaxWidth()
            .height(24.dp)
            .onFocusChanged { focused = it.isFocused }
            .focusable(),
    ) {
        if (durationMs <= 0) return@Canvas
        val barH = if (focused) 8.dp.toPx() else 5.dp.toPx()
        val top = (size.height - barH) / 2
        fun x(ms: Long) = (ms.toFloat() / durationMs).coerceIn(0f, 1f) * size.width
        val radius = CornerRadius(barH / 2)

        drawRoundRect(Color.White.copy(alpha = 0.25f), Offset(0f, top), Size(size.width, barH), radius)
        drawRect(Color.White.copy(alpha = 0.45f), Offset(0f, top), Size(x(bufferedMs), barH))
        drawRoundRect(accent, Offset(0f, top), Size(x(positionMs), barH), radius)
        seekMs?.let { s ->
            val a = minOf(x(positionMs), x(s))
            drawRect(Color.White.copy(alpha = 0.7f), Offset(a, top), Size(kotlin.math.abs(x(s) - x(positionMs)), barH))
        }
        segments.forEach { seg ->
            drawRect(segmentColor(seg.category), Offset(x(seg.startMs), top), Size((x(seg.endMs) - x(seg.startMs)).coerceAtLeast(2f), barH))
        }
        chapters.drop(1).forEach { ch ->
            drawRect(Color.Black, Offset(x(ch.startMs) - 1.5f, top - 1), Size(3f, barH + 2))
        }
        val thumbX = x(seekMs ?: positionMs)
        val r = if (focused) 11.dp.toPx() else 7.dp.toPx()
        drawCircle(Color.White, r, Offset(thumbX, size.height / 2))
    }
}

/** One frame of the storyboard sprite sheet for [positionMs]. */
@Composable
fun StoryboardThumb(storyboard: MediaItemStoryboard, positionMs: Long, width: Dp, modifier: Modifier = Modifier) {
    val groupDuration = storyboard.groupDurationMS
    val gs = storyboard.groupSize ?: return
    if (groupDuration <= 0 || gs.colCount <= 0 || gs.rowCount <= 0) return
    val group = (positionMs / groupDuration).toInt()
    val each = gs.durationEachMS.takeIf { it > 0 } ?: (groupDuration / (gs.rowCount * gs.colCount))
    val index = ((positionMs % groupDuration) / each).toInt().coerceIn(0, gs.rowCount * gs.colCount - 1)
    val url = remember(group) { storyboard.getGroupUrl(group) }
    val context = LocalContext.current
    val sheet by produceState<Bitmap?>(null, url) {
        value = runCatching {
            val result = context.imageLoader.execute(ImageRequest.Builder(context).data(url).allowHardware(false).build())
            (result.drawable as? BitmapDrawable)?.bitmap
        }.getOrNull()
    }
    val bmp = sheet
    val frameW = if (gs.width > 0) gs.width else (bmp?.width ?: 0) / gs.colCount
    val frameH = if (gs.height > 0) gs.height else (bmp?.height ?: 0) / gs.rowCount
    val height = if (frameW > 0) width * (frameH.toFloat() / frameW) else width * 9f / 16f
    Box(modifier.size(width, height)) {
        if (bmp != null && frameW > 0 && frameH > 0) {
            val image = remember(bmp) { bmp.asImageBitmap() }
            Canvas(Modifier.size(width, height)) {
                drawImage(
                    image,
                    srcOffset = IntOffset((index % gs.colCount) * frameW, (index / gs.colCount) * frameH),
                    srcSize = IntSize(frameW, frameH),
                    dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                )
            }
        } else {
            Canvas(Modifier.size(width, height)) { drawRect(Parc.Surface) }
        }
    }
}
