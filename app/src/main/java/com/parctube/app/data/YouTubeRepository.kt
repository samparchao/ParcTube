package com.parctube.app.data

import com.liskovsoft.mediaserviceinterfaces.ServiceManager
import com.liskovsoft.mediaserviceinterfaces.data.ChapterItem
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemMetadata
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemStoryboard
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.rx2.asFlow
import kotlinx.coroutines.rx2.awaitFirstOrNull
import kotlinx.coroutines.withContext

/**
 * Coroutine facade over SmartTube's MediaServiceCore (RxJava 2).
 * Everything runs on Dispatchers.IO: several upstream observables block in subscribe().
 */
object YouTubeRepository {
    private val service: ServiceManager by lazy { YouTubeServiceManager.instance() }
    private val content get() = service.contentService
    private val items get() = service.mediaItemService
    private val signIn get() = service.signInService

    const val ACTIVATE_URL = "youtube.com/activate"

    /** Bumped whenever the signed-in account changes, so screens can reload their feeds. */
    private val _accountVersion = MutableStateFlow(0)
    val accountVersion: StateFlow<Int> = _accountVersion.asStateFlow()

    fun notifyAccountChanged() {
        runCatching { service.invalidateCache() }
        _accountVersion.value++
    }

    // ---- Account ----------------------------------------------------------------------------

    suspend fun signInState(): SignInState = withContext(Dispatchers.IO) {
        if (signIn.isSigned) {
            val account = signIn.selectedAccount
            SignInState.SignedIn(account?.name, account?.avatarImageUrl)
        } else {
            SignInState.SignedOut
        }
    }

    /** Emits the device code to show, then SignedIn once the user approves it on their phone. */
    fun signIn(): Flow<SignInState> = flow {
        signIn.signInObserve().asFlow().collect { code ->
            emit(SignInState.AwaitingCode(code, ACTIVATE_URL))
        }
        val account = signIn.selectedAccount
        emit(SignInState.SignedIn(account?.name, account?.avatarImageUrl))
    }.flowOn(Dispatchers.IO)

    // ---- Feeds ------------------------------------------------------------------------------

    suspend fun subscriptions(): Shelf? = io {
        content.subscriptionsObserve.awaitFirstOrNull()?.toShelf("New from subscriptions")
    }

    suspend fun history(): Shelf? = io { content.historyObserve.awaitFirstOrNull()?.toShelf("History") }

    suspend fun playlists(): Shelf? = io { content.playlistsObserve.awaitFirstOrNull()?.toShelf("Playlists") }

    suspend fun watchLater(): Shelf? = io {
        // Watch Later is one of the playlist rows.
        content.playlistRowsObserve.awaitFirstOrNull()
            ?.firstOrNull { it.title?.contains("later", ignoreCase = true) == true }
            ?.toShelf("Watch later")
    }

    suspend fun subscribedChannels(): List<Channel> = io {
        content.subscribedChannelsByNewContentObserve.awaitFirstOrNull()?.mediaItems.orEmpty().mapNotNull { item ->
            val id = item.channelId ?: return@mapNotNull null
            Channel(id, item.title.orEmpty(), item.cardImageUrl, hasNew = item.hasNewContent())
        }
    }

    /** Home shelves arrive progressively; each emission is the full list so far. */
    fun home(): Flow<List<Shelf>> = progressive { content.homeObserve.asFlow() }

    /** Feeds that work without an account; used when Home comes back empty (signed out). */
    fun browseFallback(): Flow<List<Shelf>> = progressive {
        // One failing section shouldn't take the others down.
        merge(
            content.trendingObserve.asFlow().catch { },
            content.musicObserve.asFlow().catch { },
            content.gamingObserve.asFlow().catch { },
            content.newsObserve.asFlow().catch { },
        )
    }

    suspend fun isSignedIn(): Boolean = io { signIn.isSigned }

    fun channel(channelId: String): Flow<List<Shelf>> = progressive { content.getChannelObserve(channelId).asFlow() }

    fun search(query: String): Flow<List<Shelf>> = progressive { content.getSearchObserve(query).asFlow() }

    suspend fun searchSuggestions(query: String): List<String> = io {
        content.getSearchTagsObserve(query).awaitFirstOrNull().orEmpty()
    }

    /** Opens a playlist (or any item that is a group) as one shelf. */
    suspend fun open(item: Video): Shelf? = io {
        val source = item.source ?: return@io null
        content.getGroupObserve(source).awaitFirstOrNull()?.toShelf(item.title)
    }

    /** Next page of a shelf, or null at the end. */
    suspend fun more(shelf: Shelf): Shelf? = io {
        val group = shelf.source ?: return@io null
        content.continueGroupObserve(group).awaitFirstOrNull()?.toShelf(shelf.title)
    }

    private fun progressive(source: () -> Flow<List<MediaGroup>>): Flow<List<Shelf>> = flow {
        val acc = mutableListOf<Shelf>()
        source().collect { groups ->
            groups.mapNotNullTo(acc) { it.toShelf(it.title ?: "") }
            emit(acc.toList())
        }
    }.flowOn(Dispatchers.IO)

    // ---- Playback ---------------------------------------------------------------------------

    suspend fun formatInfo(videoId: String): MediaItemFormatInfo? = io {
        items.getFormatInfoObserve(videoId).awaitFirstOrNull()
    }

    suspend fun metadata(videoId: String): MediaItemMetadata? = io {
        items.getMetadataObserve(videoId).awaitFirstOrNull()
    }

    suspend fun storyboard(videoId: String): MediaItemStoryboard? = io {
        items.getStoryboardObserve(videoId).awaitFirstOrNull()
    }

    suspend fun segments(videoId: String, categories: Set<String>): List<Segment> = io {
        items.getSponsorSegmentsObserve(videoId, categories).awaitFirstOrNull().orEmpty()
            .map { Segment(it.startMs, it.endMs, it.category) }
    }

    suspend fun saveProgress(videoId: String, positionMs: Long) {
        io { items.updateHistoryPositionObserve(videoId, positionMs / 1000f).awaitFirstOrNull() }
    }

    fun chapters(metadata: MediaItemMetadata?): List<Chapter> =
        metadata?.chapters.orEmpty().map { c: ChapterItem -> Chapter(c.title.orEmpty(), c.startTimeMs) }

    fun suggestions(metadata: MediaItemMetadata?): List<Video> =
        metadata?.suggestions.orEmpty().flatMap { it.mediaItems.orEmpty() }.mapNotNull { it.toVideo() }
            .filter { it.kind == ItemKind.Video }

    fun nextVideo(metadata: MediaItemMetadata?): Video? = metadata?.nextVideo?.toVideo()

    // ---- Mapping ----------------------------------------------------------------------------

    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }

    private fun MediaGroup.toShelf(fallbackTitle: String): Shelf? {
        val videos = mediaItems.orEmpty().mapNotNull { it.toVideo() }
        if (videos.isEmpty()) return null
        return Shelf(title?.takeIf { it.isNotBlank() } ?: fallbackTitle, videos).also { it.source = this }
    }

    fun MediaItem.toVideo(): Video? {
        val kind = when {
            videoId != null -> ItemKind.Video
            type == MediaItem.TYPE_CHANNEL && channelId != null -> ItemKind.Channel
            type == MediaItem.TYPE_PLAYLIST || playlistId != null -> ItemKind.Playlist
            channelId != null -> ItemKind.Channel
            else -> return null
        }
        val id = when (kind) {
            ItemKind.Video -> videoId
            ItemKind.Channel -> channelId
            ItemKind.Playlist -> playlistId ?: reloadPageKey ?: title
        } ?: return null
        return Video(
            id = id,
            kind = kind,
            title = title.orEmpty(),
            channel = author.orEmpty(),
            channelId = channelId,
            subtitle = secondTitle?.toString().orEmpty(),
            thumbnailUrl = cardImageUrl,
            durationMs = durationMs,
            badge = badgeText,
            percentWatched = percentWatched,
            isLive = isLive,
            isShort = isShorts,
        ).also { it.source = this }
    }
}
