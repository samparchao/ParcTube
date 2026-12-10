package com.parctube.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.parctube.app.data.Settings
import com.parctube.app.data.Shelf
import com.parctube.app.data.YouTubeRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeUiState(
    val loading: Boolean = true,
    val pinned: List<Shelf> = emptyList(),
    val recommended: List<Shelf> = emptyList(),
    val errors: List<String> = emptyList(),
) {
    val shelves get() = pinned + recommended
}

class HomeViewModel : ViewModel() {
    private val repo = YouTubeRepository
    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()
    private var jobs = listOf<Job>()

    init {
        refresh()
        // Reload after signing in or switching account (the first load happens before sign-in).
        viewModelScope.launch { repo.accountVersion.drop(1).collect { refresh() } }
    }

    fun refresh() {
        jobs.forEach { it.cancel() }
        _state.value = HomeUiState()
        val hideShorts = Settings.current.hideShorts
        fun Shelf.clean() = copy(videos = videos.filter { !hideShorts || !it.isShort }).also { it.source = source }
            .takeIf { it.videos.isNotEmpty() }

        // Personal shelves load in parallel (upstream SmartTube loads sections one by one).
        val personal = viewModelScope.launch {
            val errors = mutableListOf<String>()
            suspend fun load(name: String, block: suspend () -> Shelf?): Shelf? =
                runCatching { block() }.onFailure { errors += "$name: ${it.message ?: it.javaClass.simpleName}" }.getOrNull()

            val history = async { load("History") { repo.history() } }
            val subs = async { load("Subscriptions") { repo.subscriptions() } }
            val later = async { load("Watch later") { repo.watchLater() } }
            val continueWatching = history.await()?.let { h ->
                Shelf("Continue watching", h.videos.filter { it.percentWatched in 1..95 })
            }
            val pinned = listOfNotNull(continueWatching?.clean(), subs.await()?.clean(), later.await()?.clean())
            _state.update { it.copy(loading = false, pinned = pinned, errors = it.errors + errors) }
        }
        val home = viewModelScope.launch {
            repo.home()
                .catch { e -> _state.update { it.copy(loading = false, errors = it.errors + "Home: ${e.message}") } }
                .collect { shelves -> _state.update { it.copy(loading = false, recommended = shelves.mapNotNull { s -> s.clean() }) } }
        }
        jobs = listOf(personal, home)
    }
}
