package com.parctube.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.parctube.app.data.Settings
import com.parctube.app.data.Shelf
import com.parctube.app.data.YouTubeRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeUiState(
    val loading: Boolean = true,
    val signedIn: Boolean = true,
    val pinned: List<Shelf> = emptyList(),
    /** One row per channel group the user made. */
    val groups: List<Shelf> = emptyList(),
    val recommended: List<Shelf> = emptyList(),
    val errors: List<String> = emptyList(),
) {
    val shelves get() = pinned + groups + recommended
}

/** Drops Shorts (and shelves that are only Shorts) when the setting is on, and empty shelves. */
fun Shelf.cleaned(hideShorts: Boolean = Settings.current.hideShorts): Shelf? {
    if (hideShorts && title.contains("shorts", ignoreCase = true)) return null
    val kept = if (hideShorts) videos.filter { !it.isShort } else videos
    if (kept.isEmpty()) return null
    return copy(videos = kept).also { it.source = source }
}

class HomeViewModel : ViewModel() {
    private val repo = YouTubeRepository
    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()
    private var job: Job? = null

    init {
        refresh()
        // Reload after signing in or switching account (the first load happens before sign-in).
        viewModelScope.launch { repo.accountVersion.drop(1).collect { refresh() } }
        // Rebuild the group rows when groups change.
        viewModelScope.launch {
            Settings.values.collect { v -> if (v.channelGroups.map { it.name to it.channels.size } != lastGroups) loadGroups() }
        }
    }

    private var lastGroups: List<Pair<String, Int>>? = null

    private fun loadGroups() {
        val groups = Settings.current.channelGroups
        lastGroups = groups.map { it.name to it.channels.size }
        viewModelScope.launch {
            val rows = groups.mapNotNull { g ->
                runCatching { repo.channelsFeed(g.name, g.channels.map { it.id }) }.getOrNull()?.cleaned()
            }
            _state.update { it.copy(groups = rows) }
        }
    }

    fun refresh() {
        job?.cancel()
        _state.value = HomeUiState()
        loadGroups()
        job = viewModelScope.launch {
            val signedIn = runCatching { repo.isSignedIn() }.getOrDefault(false)
            _state.update { it.copy(signedIn = signedIn) }

            // Personal shelves load in parallel (upstream SmartTube loads sections one by one).
            val personal = if (signedIn) launch { loadPersonal() } else null

            val homeError = collectShelves(repo.home())
            if (_state.value.recommended.isEmpty()) {
                // Signed out (or YouTube returned nothing): show what works without an account.
                val fallbackError = collectShelves(repo.browseFallback())
                if (_state.value.recommended.isEmpty() && (homeError ?: fallbackError) != null) {
                    addError("Home: ${homeError ?: fallbackError}")
                }
            }
            personal?.join()
            _state.update { it.copy(loading = false) }
        }
    }

    /** Collects a progressive feed into [HomeUiState.recommended]; returns the error, if any. */
    private suspend fun collectShelves(feed: Flow<List<Shelf>>): String? {
        var error: String? = null
        feed.catch { e -> error = e.message ?: e.javaClass.simpleName }
            .collect { shelves ->
                val clean = shelves.mapNotNull { it.cleaned() }.distinctBy { it.title }
                _state.update { it.copy(recommended = clean, loading = it.pinned.isEmpty() && clean.isEmpty()) }
            }
        return error
    }

    private suspend fun loadPersonal() = kotlinx.coroutines.coroutineScope {
        suspend fun load(name: String, block: suspend () -> Shelf?): Shelf? =
            runCatching { block() }.onFailure { addError("$name: ${it.message ?: it.javaClass.simpleName}") }.getOrNull()

        val history = async { load("History") { repo.history() } }
        val subs = async { load("Subscriptions") { repo.subscriptions() } }
        val later = async { load("Watch later") { repo.watchLater() } }
        val continueWatching = history.await()?.let { h ->
            Shelf("Continue watching", h.videos.filter { it.percentWatched in 1..95 })
        }
        val pinned = listOfNotNull(continueWatching?.cleaned(), subs.await()?.cleaned(), later.await()?.cleaned())
        _state.update { it.copy(pinned = pinned) }
    }

    private fun addError(e: String) = _state.update { it.copy(errors = it.errors + e) }
}
