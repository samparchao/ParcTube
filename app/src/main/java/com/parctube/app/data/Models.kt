package com.parctube.app.data

import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem

enum class ItemKind { Video, Channel, Playlist }

/**
 * UI-facing item (video, channel or playlist), decoupled from MediaServiceCore's interfaces.
 * [source] keeps the library object for calls that need it (opening playlists, paging); it is
 * left out of equality so lists diff by content.
 */
data class Video(
    val id: String,
    val kind: ItemKind = ItemKind.Video,
    val title: String,
    val channel: String,
    val channelId: String? = null,
    val subtitle: String = "",
    val thumbnailUrl: String? = null,
    val durationMs: Long = 0,
    val badge: String? = null,
    val percentWatched: Int = 0,
    val isLive: Boolean = false,
    val isShort: Boolean = false,
) {
    @Transient var source: MediaItem? = null
}

data class Shelf(val title: String, val videos: List<Video>) {
    @Transient var source: MediaGroup? = null
}

data class Channel(val id: String, val name: String, val avatarUrl: String?, val hasNew: Boolean = false)

data class Chapter(val title: String, val startMs: Long)

data class Segment(val startMs: Long, val endMs: Long, val category: String)

sealed interface SignInState {
    data object Unknown : SignInState
    data object SignedOut : SignInState
    data class AwaitingCode(val code: String, val url: String) : SignInState
    data class SignedIn(val name: String?, val avatarUrl: String?) : SignInState
    data class Failed(val message: String) : SignInState
}
