package com.parctube.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.tv.material3.FilterChip
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.parctube.app.data.Shelf
import com.parctube.app.data.Video
import com.parctube.app.data.YouTubeRepository
import com.parctube.app.ui.components.VideoCard
import com.parctube.app.ui.theme.Parc

private enum class SubsFilter(val label: String) { All("All"), Unwatched("Unwatched"), NoShorts("Hide Shorts"), NoLive("Hide Live") }

@Composable
fun SubscriptionsScreen(onPlay: (Video) -> Unit) {
    var shelf by remember { mutableStateOf<Shelf?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var filters by remember { mutableStateOf(setOf(SubsFilter.NoShorts)) }

    LaunchedEffect(Unit) {
        runCatching { YouTubeRepository().subscriptions() }
            .onSuccess { shelf = it; if (it == null) error = "No subscriptions (are you signed in?)" }
            .onFailure { error = it.message }
    }

    val videos = shelf?.videos.orEmpty().filter { v ->
        (SubsFilter.Unwatched !in filters || v.percentWatched == 0) &&
            (SubsFilter.NoShorts !in filters || !v.isShort) &&
            (SubsFilter.NoLive !in filters || !v.isLive)
    }

    Column(Modifier.fillMaxSize().background(Parc.Background).padding(top = 32.dp)) {
        Text("Subscriptions", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(start = 48.dp))
        Row(Modifier.padding(start = 48.dp, top = 16.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SubsFilter.entries.forEach { f ->
                val selected = if (f == SubsFilter.All) filters.isEmpty() else f in filters
                FilterChip(
                    selected = selected,
                    onClick = {
                        filters = when {
                            f == SubsFilter.All -> emptySet()
                            f in filters -> filters - f
                            else -> filters + f
                        }
                    },
                ) { Text(f.label) }
            }
        }
        when {
            shelf == null && error == null -> Message("Loading…")
            error != null -> Message(error!!)
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                contentPadding = PaddingValues(horizontal = 48.dp, vertical = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalArrangement = Arrangement.spacedBy(28.dp),
            ) {
                items(videos, key = { it.id }) { v ->
                    VideoCard(v, onClick = { onPlay(v) }, width = androidx.compose.ui.unit.Dp.Unspecified)
                }
            }
        }
    }
}
