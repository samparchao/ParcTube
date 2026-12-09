package com.parctube.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.parctube.app.data.Shelf
import com.parctube.app.data.Video
import com.parctube.app.ui.components.VideoCard
import com.parctube.app.ui.components.formatDuration
import com.parctube.app.ui.theme.Parc

@Composable
fun HomeScreen(onPlay: (Video) -> Unit, vm: HomeViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val shelves = state.shelves
    // The hero follows whichever card has focus; defaults to the first "continue watching" item.
    var hero by remember { mutableStateOf<Video?>(null) }
    val heroVideo = hero ?: shelves.firstOrNull()?.videos?.firstOrNull()

    Box(Modifier.fillMaxSize().background(Parc.Background)) {
        if (heroVideo != null) Hero(heroVideo)
        when {
            state.loading && shelves.isEmpty() -> Message("Loading…")
            shelves.isEmpty() -> Message(state.error ?: "Nothing here yet. Sign in from the sidebar to see your feed.")
            else -> LazyColumn(
                contentPadding = PaddingValues(top = 300.dp, bottom = 48.dp),
                verticalArrangement = Arrangement.spacedBy(28.dp),
            ) {
                items(shelves, key = { it.title }) { shelf ->
                    ShelfRow(shelf, onPlay = onPlay, onFocused = { hero = it })
                }
            }
        }
    }
}

@Composable
private fun Hero(video: Video) {
    Box(Modifier.fillMaxWidth().height(380.dp)) {
        AsyncImage(
            model = video.thumbnailUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.align(Alignment.TopEnd).fillMaxHeight().fillMaxWidth(0.62f),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(0.35f to Parc.Background, 0.6f to Parc.Background.copy(alpha = 0.55f), 1f to Color.Transparent),
            ),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(0.55f to Color.Transparent, 1f to Parc.Background),
            ),
        )
        Column(
            Modifier.padding(start = 48.dp, top = 44.dp).width(560.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val label = if (video.percentWatched in 1..95) "CONTINUE WATCHING" else "FEATURED"
            Text(label, style = MaterialTheme.typography.labelSmall, color = Parc.Accent)
            Text(
                video.title,
                style = MaterialTheme.typography.displaySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = buildString {
                append(video.channel)
                if (video.durationMs > 0) {
                    append(" · ")
                    if (video.percentWatched in 1..95) {
                        append(formatDuration(video.durationMs * (100 - video.percentWatched) / 100)).append(" left")
                    } else {
                        append(formatDuration(video.durationMs))
                    }
                }
            }
            Text(meta, style = MaterialTheme.typography.bodyMedium, color = Parc.TextSoft)
            if (video.percentWatched in 1..95) {
                Box(Modifier.width(320.dp).height(4.dp).background(Parc.SurfaceHigh, RoundedCornerShape(2.dp))) {
                    Box(
                        Modifier.fillMaxHeight().fillMaxWidth(video.percentWatched / 100f)
                            .background(Parc.Accent, RoundedCornerShape(2.dp)),
                    )
                }
            }
        }
    }
}

@Composable
private fun ShelfRow(shelf: Shelf, onPlay: (Video) -> Unit, onFocused: (Video) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.padding(start = 48.dp), verticalAlignment = Alignment.Bottom) {
            Text(shelf.title, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.width(12.dp))
            Text("${shelf.videos.size}", style = MaterialTheme.typography.bodySmall, color = Parc.TextMuted)
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            items(shelf.videos, key = { it.id }) { video ->
                VideoCard(video, onClick = { onPlay(video) }, onFocused = { onFocused(video) })
            }
        }
    }
}

@Composable
fun Message(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Parc.TextSoft)
    }
}
