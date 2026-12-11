package com.parctube.app.ui.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import androidx.tv.material3.FilterChip
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.parctube.app.data.Settings
import com.parctube.app.data.Shelf
import com.parctube.app.data.Video
import com.parctube.app.data.YouTubeRepository
import com.parctube.app.ui.components.EmptyState
import com.parctube.app.ui.components.RequestInitialFocus
import com.parctube.app.ui.components.ShelfRow
import com.parctube.app.ui.components.VideoGrid
import com.parctube.app.ui.home.cleaned
import com.parctube.app.ui.theme.Parc
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

@Composable
fun ScreenTitle(text: String, sub: String? = null) {
    Row(Modifier.padding(start = 32.dp, top = 24.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(text, style = MaterialTheme.typography.headlineSmall)
        if (sub != null) Text(sub, style = MaterialTheme.typography.bodyMedium, color = Parc.TextMuted, modifier = Modifier.padding(top = 6.dp))
    }
}

/** Loads one shelf, with "load more" paging. Reloads when the account changes. */
@Composable
private fun rememberPagedShelf(key: Any?, load: suspend () -> Shelf?): Triple<Shelf?, String?, () -> Unit> {
    val account by YouTubeRepository.accountVersion.collectAsState()
    var shelf by remember(key, account) { mutableStateOf<Shelf?>(null) }
    var error by remember(key, account) { mutableStateOf<String?>(null) }
    var loadingMore by remember(key, account) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(key, account) {
        runCatching { load() }
            .onSuccess { shelf = it; if (it == null) error = "Nothing here (are you signed in?)" }
            .onFailure { error = it.message ?: it.javaClass.simpleName }
    }
    val loadMore = {
        val current = shelf
        if (current != null && !loadingMore) {
            loadingMore = true
            scope.launch {
                runCatching { YouTubeRepository.more(current) }.getOrNull()?.let { next ->
                    val merged = (current.videos + next.videos).distinctBy { it.kind.name + it.id }
                    shelf = Shelf(current.title, merged).also { it.source = next.source }
                }
                loadingMore = false
            }
        }
    }
    return Triple(shelf, error, loadMore)
}

private enum class SubsFilter(val label: String) { Unwatched("Unwatched"), NoShorts("Hide Shorts"), NoLive("Hide Live") }

@Composable
fun SubscriptionsScreen(onOpen: (Video) -> Unit) {
    val (shelf, error, loadMore) = rememberPagedShelf("subs") { YouTubeRepository.subscriptions() }
    var filters by remember { mutableStateOf(if (Settings.current.hideShorts) setOf(SubsFilter.NoShorts) else emptySet()) }
    val first = remember { FocusRequester() }
    val videos = shelf?.videos.orEmpty().filter { v ->
        (SubsFilter.Unwatched !in filters || v.percentWatched == 0) &&
            (SubsFilter.NoShorts !in filters || !v.isShort) &&
            (SubsFilter.NoLive !in filters || !v.isLive)
    }
    Column(Modifier.fillMaxSize().background(Parc.Background)) {
        ScreenTitle("Subscriptions", shelf?.let { "${videos.size} videos" })
        Row(Modifier.padding(start = 32.dp, top = 16.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SubsFilter.entries.forEach { f ->
                FilterChip(selected = f in filters, onClick = { filters = if (f in filters) filters - f else filters + f }) { Text(f.label) }
            }
        }
        when {
            error != null -> EmptyState(error, "Retry", { YouTubeRepository.notifyAccountChanged() }, first).also { RequestInitialFocus(first, true) }
            shelf == null -> EmptyState("Loading…")
            else -> {
                VideoGrid(videos, onOpen, focusRequester = first, onNearEnd = loadMore)
                RequestInitialFocus(first, videos.isNotEmpty())
            }
        }
    }
}

@Composable
fun PlaylistScreen(item: Video, onOpen: (Video) -> Unit) {
    val (shelf, error, loadMore) = rememberPagedShelf(item.id) { YouTubeRepository.open(item) }
    val first = remember { FocusRequester() }
    Column(Modifier.fillMaxSize().background(Parc.Background)) {
        ScreenTitle(item.title, shelf?.let { "${it.videos.size} videos" })
        when {
            error != null -> EmptyState(error)
            shelf == null -> EmptyState("Loading…")
            else -> {
                VideoGrid(shelf.videos, onOpen, focusRequester = first, onNearEnd = loadMore)
                RequestInitialFocus(first, true)
            }
        }
    }
}

/** Shelves loaded progressively (channel page, search results). */
@Composable
private fun ShelfList(shelves: List<Shelf>, onOpen: (Video) -> Unit, first: FocusRequester, header: @Composable () -> Unit = {}) {
    LazyColumn(
        contentPadding = PaddingValues(top = 8.dp, bottom = 48.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        item { header() }
        itemsIndexed(shelves.mapNotNull { it.cleaned() }, key = { i, s -> "$i-${s.title}" }) { index, shelf ->
            ShelfRow(shelf, onOpen, focusRequester = if (index == 0) first else null)
        }
    }
}

@Composable
fun ChannelScreen(channelId: String, name: String, onOpen: (Video) -> Unit) {
    var shelves by remember(channelId) { mutableStateOf<List<Shelf>?>(null) }
    var error by remember(channelId) { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    LaunchedEffect(channelId) {
        YouTubeRepository.channel(channelId)
            .catch { error = it.message ?: it.javaClass.simpleName }
            .collect { shelves = it }
    }
    Column(Modifier.fillMaxSize().background(Parc.Background)) {
        ScreenTitle(name)
        when {
            error != null && shelves.isNullOrEmpty() -> EmptyState(error!!)
            shelves == null -> EmptyState("Loading…")
            shelves!!.isEmpty() -> EmptyState("This channel has no videos")
            else -> {
                ShelfList(shelves!!, onOpen, first)
                RequestInitialFocus(first, true)
            }
        }
    }
}

@Composable
fun LibraryScreen(onOpen: (Video) -> Unit) {
    val account by YouTubeRepository.accountVersion.collectAsState()
    var shelves by remember(account) { mutableStateOf<List<Shelf>?>(null) }
    val first = remember { FocusRequester() }
    LaunchedEffect(account) {
        val history = runCatching { YouTubeRepository.history() }.getOrNull()
        val later = runCatching { YouTubeRepository.watchLater() }.getOrNull()
        val playlists = runCatching { YouTubeRepository.playlists() }.getOrNull()
        shelves = listOfNotNull(history, later, playlists)
    }
    Column(Modifier.fillMaxSize().background(Parc.Background)) {
        ScreenTitle("Library")
        when {
            shelves == null -> EmptyState("Loading…")
            shelves!!.isEmpty() -> EmptyState("Your library is empty (are you signed in?)")
            else -> {
                ShelfList(shelves!!, onOpen, first)
                RequestInitialFocus(first, true)
            }
        }
    }
}

/** YouTube's notifications: new uploads from channels whose bell is on. */
@Composable
fun NotificationsScreen(onOpen: (Video) -> Unit) {
    val (shelf, error, loadMore) = rememberPagedShelf("notifications") { YouTubeRepository.notifications() }
    val first = remember { FocusRequester() }
    Column(Modifier.fillMaxSize().background(Parc.Background)) {
        ScreenTitle("Notifications", "New uploads from channels whose bell is on")
        when {
            error != null -> EmptyState(
                if (error.startsWith("Nothing")) "No notifications. Turn on a channel's bell from the player's options (More ▸ Channel notifications)." else error,
                "Retry", { YouTubeRepository.notifyAccountChanged() }, first,
            ).also { RequestInitialFocus(first, true) }
            shelf == null -> EmptyState("Loading…")
            else -> {
                VideoGrid(shelf.videos, onOpen, focusRequester = first, onNearEnd = loadMore)
                RequestInitialFocus(first, true)
            }
        }
    }
}
