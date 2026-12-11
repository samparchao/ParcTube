package com.parctube.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.parctube.app.data.ItemKind
import com.parctube.app.data.PlaybackQueue
import com.parctube.app.data.Shelf
import com.parctube.app.data.Settings
import com.parctube.app.data.Video
import com.parctube.app.data.YouTubeRepository
import com.parctube.app.ui.theme.Parc

private val CardShape = RoundedCornerShape(12.dp)

/**
 * Card for a video, channel or playlist. OK opens it; long-press OK opens its menu (queue, not
 * interested, mark as watched, channel groups).
 */
@Composable
fun VideoCard(
    video: Video,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 176.dp,
    onFocused: () -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    val queue by PlaybackQueue.items.collectAsState()
    val queued = video.kind == ItemKind.Video && queue.any { it.id == video.id }
    val hidden by CardMenu.hidden.collectAsState()
    val isChannel = video.kind == ItemKind.Channel
    val shape = if (isChannel) CircleShape else CardShape
    Column(if (width == Dp.Unspecified) modifier else modifier.width(width)) {
        Surface(
            onClick = onClick,
            onLongClick = { CardMenu.open(video) },
            modifier = Modifier
                .then(if (isChannel) Modifier.padding(horizontal = 32.dp) else Modifier)
                .fillMaxWidth()
                .aspectRatio(if (isChannel) 1f else 16f / 9f)
                .onFocusChanged {
                    focused = it.isFocused
                    if (it.isFocused) {
                        onFocused()
                        if (video.kind == ItemKind.Video && !video.isLive && Settings.current.preloadOnFocus) YouTubeRepository.prefetch(video.id)
                    }
                },
            shape = ClickableSurfaceDefaults.shape(shape),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
            colors = ClickableSurfaceDefaults.colors(containerColor = Parc.Surface, focusedContainerColor = Parc.Surface),
            border = ClickableSurfaceDefaults.border(
                focusedBorder = Border(BorderStroke(3.dp, Parc.Accent), inset = 0.dp, shape = shape),
            ),
        ) {
            Thumbnail(video, queued)
            if (video.id in hidden) {
                Box(Modifier.fillMaxSize().background(Color(0xCC000000)), contentAlignment = Alignment.Center) {
                    Text("Not interested", color = Color.White, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        Text(
            text = video.title,
            style = MaterialTheme.typography.titleSmall,
            color = if (focused) Color.White else Parc.TextSoft,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp),
        )
        val meta = when (video.kind) {
            ItemKind.Video -> video.subtitle.ifBlank { video.channel }
            ItemKind.Channel -> "Channel"
            ItemKind.Playlist -> video.subtitle.ifBlank { "Playlist" }
        }
        Text(
            text = meta,
            style = MaterialTheme.typography.bodySmall,
            color = Parc.TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun Thumbnail(video: Video, queued: Boolean) {
    val context = LocalContext.current
    Box(Modifier.fillMaxSize()) {
        AsyncImage(
            model = remember(video.thumbnailUrl) {
                ImageRequest.Builder(context).data(video.thumbnailUrl).crossfade(false).build()
            },
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        val label = when {
            video.kind == ItemKind.Playlist -> "PLAYLIST"
            video.kind == ItemKind.Channel -> null
            video.isLive -> "LIVE"
            video.badge != null -> video.badge
            video.durationMs > 0 -> formatDuration(video.durationMs)
            else -> null
        }
        if (label != null) {
            Badge(label, if (video.isLive) Color(0xFFD93025) else Color(0xCC000000), Modifier.align(Alignment.BottomEnd))
        }
        if (queued) Badge("QUEUED", Parc.Accent, Modifier.align(Alignment.TopStart))
        if (video.percentWatched in 1..100) {
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color(0x40FFFFFF))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(video.percentWatched / 100f).background(Parc.Accent))
            }
        }
    }
}

@Composable
private fun Badge(text: String, color: Color, modifier: Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = Color.White,
        modifier = modifier
            .padding(8.dp)
            .background(color, RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** A titled horizontal row of cards. [focusRequester] goes on the first card. */
@Composable
fun ShelfRow(
    shelf: Shelf,
    onOpen: (Video) -> Unit,
    modifier: Modifier = Modifier,
    onFocused: (Video) -> Unit = {},
    focusRequester: FocusRequester? = null,
    startPadding: Dp = 32.dp,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(shelf.title, style = MaterialTheme.typography.titleMedium, color = Parc.Text, modifier = Modifier.padding(start = startPadding))
        MinimalScroll(startPadding) {
            LazyRow(
                // Vertical room so the focused card's zoom and border aren't clipped.
                contentPadding = PaddingValues(horizontal = startPadding, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                itemsIndexed(shelf.videos, key = { i, v -> "$i:" + v.kind.name + v.id }) { index, video ->
                    VideoCard(
                        video,
                        onClick = { onOpen(video) },
                        onFocused = { onFocused(video) },
                        modifier = if (index == 0 && focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier,
                    )
                }
            }
        }
    }
}

/** Moves focus into the content once it exists, so the sidebar doesn't keep focus (and stay open). */
@Composable
fun RequestInitialFocus(requester: FocusRequester, key: Any?) {
    LaunchedEffect(key) {
        if (key != null && key != false) runCatching { requester.requestFocus() }
    }
}

fun formatDuration(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
