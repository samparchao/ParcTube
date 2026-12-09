package com.parctube.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.parctube.app.data.Shelf
import com.parctube.app.data.YouTubeRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeUiState(
    val loading: Boolean = true,
    val pinned: List<Shelf> = emptyList(),
    val recommended: List<Shelf> = emptyList(),
    val error: String? = null,
) {
    val shelves get() = pinned + recommended
}

class HomeViewModel(private val repo: YouTubeRepository = YouTubeRepository()) : ViewModel() {
    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    init { refresh() }

    fun refresh() {
        _state.value = HomeUiState()
        // Fetch the personal shelves in parallel (upstream SmartTube loads sections one by one).
        viewModelScope.launch {
            val history = async { runCatching { repo.history() }.getOrNull() }
            val subs = async { runCatching { repo.subscriptions() }.getOrNull() }
            val later = async { runCatching { repo.watchLater() }.getOrNull() }
            val pinned = listOfNotNull(
                history.await()?.let { it.copy(videos = it.videos.filter { v -> v.percentWatched in 1..95 }) }
                    ?.takeIf { it.videos.isNotEmpty() },
                subs.await(),
                later.await(),
            )
            _state.update { it.copy(loading = false, pinned = pinned) }
        }
        viewModelScope.launch {
            repo.home()
                .catch { e -> _state.update { it.copy(loading = false, error = e.message) } }
                .collect { shelves -> _state.update { it.copy(loading = false, recommended = shelves) } }
        }
    }
}
