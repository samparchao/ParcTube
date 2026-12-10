package com.parctube.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.parctube.app.data.ItemKind
import com.parctube.app.data.Video
import com.parctube.app.ui.components.EmptyState
import com.parctube.app.ui.components.RequestInitialFocus
import com.parctube.app.ui.components.ShelfRow
import com.parctube.app.ui.components.formatDuration
import com.parctube.app.ui.theme.Parc
import com.parctube.app.update.Updater
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(onOpen: (Video) -> Unit, onSignIn: () -> Unit, vm: HomeViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val shelves = state.shelves
    var hero by remember { mutableStateOf<Video?>(null) }
    val heroVideo = hero ?: shelves.firstOrNull()?.videos?.firstOrNull()
    val firstCard = remember { FocusRequester() }
    val emptyAction = remember { FocusRequester() }
    val listState = rememberLazyListState()

    Box(Modifier.fillMaxSize().background(Parc.Background)) {
        if (heroVideo != null && heroVideo.kind == ItemKind.Video) Hero(heroVideo)
        when {
            state.loading && shelves.isEmpty() -> EmptyState("Loading your feed…")
            shelves.isEmpty() -> {
                val message = if (state.errors.isEmpty()) {
                    "Nothing here yet. Sign in to see your subscriptions and recommendations."
                } else {
                    "Couldn't load your feed:\n" + state.errors.joinToString("\n")
                }
                if (state.errors.isEmpty()) {
                    EmptyState(message, actionLabel = "Sign in", onAction = onSignIn, focusRequester = emptyAction)
                } else {
                    EmptyState(message, actionLabel = "Retry", onAction = vm::refresh, focusRequester = emptyAction)
                }
                RequestInitialFocus(emptyAction, true)
            }
            else -> {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(top = 210.dp, bottom = 40.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    item(key = "update") { UpdateBanner() }
                    itemsIndexed(shelves, key = { _, s -> s.title }) { index, shelf ->
                        ShelfRow(
                            shelf,
                            onOpen = onOpen,
                            onFocused = { hero = it },
                            focusRequester = if (index == 0) firstCard else null,
                        )
                    }
                }
                RequestInitialFocus(firstCard, shelves.isNotEmpty())
            }
        }
    }
}

/** Shown on Home when a newer build is published on GitHub. */
@Composable
fun UpdateBanner() {
    val state by Updater.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val release = (state as? Updater.State.Available)?.release ?: return
    Box(Modifier.padding(start = 32.dp)) {
        Button(onClick = { scope.launch { Updater.downloadAndInstall(context, release) } }) {
            Text("Update available: ${release.name}. Install now")
        }
    }
}

@Composable
private fun Hero(video: Video) {
    Box(Modifier.fillMaxWidth().height(270.dp)) {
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
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Parc.Background)))
        Column(
            Modifier.padding(start = 32.dp, top = 28.dp).width(440.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val resuming = video.percentWatched in 1..95
            Text(if (resuming) "CONTINUE WATCHING" else "FEATURED", style = MaterialTheme.typography.labelSmall, color = Parc.Accent)
            Text(video.title, style = MaterialTheme.typography.displaySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val meta = buildString {
                append(video.channel)
                if (video.durationMs > 0) {
                    append(" · ")
                    if (resuming) append(formatDuration(video.durationMs * (100 - video.percentWatched) / 100)).append(" left")
                    else append(formatDuration(video.durationMs))
                }
            }
            Text(meta, style = MaterialTheme.typography.bodyMedium, color = Parc.TextSoft)
            if (resuming) {
                Box(Modifier.width(240.dp).height(4.dp).background(Parc.SurfaceHigh, RoundedCornerShape(2.dp))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(video.percentWatched / 100f).background(Parc.Accent, RoundedCornerShape(2.dp)))
                }
            }
        }
    }
}
