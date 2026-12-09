package com.parctube.app.data

/** UI-facing video model, decoupled from MediaServiceCore's interfaces. */
data class Video(
    val id: String,
    val title: String,
    val channel: String,
    val subtitle: String,
    val thumbnailUrl: String?,
    val durationMs: Long,
    val badge: String?,
    val percentWatched: Int,
    val isLive: Boolean,
    val isShort: Boolean,
)

data class Shelf(val title: String, val videos: List<Video>)

sealed interface SignInState {
    data object Unknown : SignInState
    data object SignedOut : SignInState
    data class AwaitingCode(val code: String, val url: String) : SignInState
    data class SignedIn(val name: String?, val avatarUrl: String?) : SignInState
    data class Failed(val message: String) : SignInState
}
