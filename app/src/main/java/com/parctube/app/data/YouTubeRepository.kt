package com.parctube.app.data

import com.liskovsoft.mediaserviceinterfaces.ServiceManager
import com.liskovsoft.mediaserviceinterfaces.data.ChapterItem
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemMetadata
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemStoryboard
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager
import com.liskovsoft.youtubeapi.service.data.YouTubeMediaItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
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

    /**
     * Stream info that Media3 can play in high quality. YouTube now answers some clients with
     * SABR-only streams (no per-format URLs), which only SmartTube's own player fork can play; for
     * those the only other option was the 360p progressive file. Like SmartTube's error fixer, ask
     * the next YouTube client instead (a few tries); the library remembers the client that worked,
     * so later videos start on it directly.
     */
    /**
     * @param allowSabr accept a SABR-only answer (played by the app's SABR client). False after
     * SABR playback failed: then, like before, try other YouTube clients for DASH or HLS.
     */
    suspend fun playableFormatInfo(videoId: String, allowSabr: Boolean = Settings.current.sabrStreaming): MediaItemFormatInfo? = io {
        var info = items.getFormatInfoObserve(videoId).awaitFirstOrNull()
        var tries = 0
        while (info != null && !info.isLive && !info.isUnplayable && !info.containsDashFormats() && !info.containsDashUrl() &&
            !info.containsHlsUrl() && !(allowSabr && com.parctube.app.player.sabr.SabrSource.canPlay(info)) && tries < 4
        ) {
            tries++
            android.util.Log.i("PTFMT", "no DASH/HLS for $videoId (sabr=${info.containsSabrFormats()}), trying the next client ($tries)")
            runCatching { service.switchNextClientNow() }
            val next = withTimeoutOrNull(10_000) { items.getFormatInfoObserve(videoId).awaitFirstOrNull() } ?: break
            info = next
        }
        info
    }

    /** Loads the player's YouTube data (player script, deciphering) ahead of the first video. */
    fun warmUp() {
        runCatching { service.warmUpCacheIfNeeded() }
    }

    private val prefetchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var prefetchJob: Job? = null

    /**
     * Called when a video card gains focus: if it stays focused, fetch its streams so pressing OK
     * starts playback without that round trip. The library caches the last fetched video.
     */
    fun prefetch(videoId: String) {
        prefetchJob?.cancel()
        prefetchJob = prefetchScope.launch {
            delay(1_200)
            runCatching { playableFormatInfo(videoId) }
        }
    }

    fun cancelPrefetch() {
        prefetchJob?.cancel()
    }

    suspend fun setLike(video: com.parctube.app.data.Video, like: Boolean) {
        val item = video.source ?: YouTubeMediaItem().apply { setVideoId(video.id) }
        io { (if (like) items.setLikeObserve(item) else items.removeLikeObserve(item)).awaitFirstOrNull() }
    }

    suspend fun setSubscribed(channelId: String, subscribe: Boolean) {
        io { (if (subscribe) items.subscribeObserve(channelId) else items.unsubscribeObserve(channelId)).awaitFirstOrNull() }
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

    // ---- Comments, live chat, dislikes ------------------------------------------------------

    data class Comment(
        val author: String, val avatarUrl: String?, val text: String, val published: String?,
        val likes: String?, val replies: String?, val repliesKey: String?,
    )
    data class CommentPage(val comments: List<Comment>, val nextKey: String?)

    suspend fun comments(key: String): CommentPage? = io {
        val group = service.commentsService.getCommentsObserve(key).awaitFirstOrNull() ?: return@io null
        CommentPage(
            group.comments.orEmpty().filter { !it.isEmpty }.map { c ->
                Comment(c.authorName.orEmpty(), c.authorPhoto, c.message.orEmpty(), c.publishedDate, c.likeCount, c.replyCount, c.nestedCommentsKey)
            },
            group.nextCommentsKey,
        )
    }

    data class ChatMessage(val id: String?, val author: String, val avatarUrl: String?, val text: String)

    /** Live chat messages as they arrive (read-only). */
    fun liveChat(key: String): Flow<ChatMessage> = service.liveChatService.openLiveChatObserve(key).asFlow()
        .map { ChatMessage(it.id, it.authorName.orEmpty(), it.authorPhoto, it.message.orEmpty()) }
        .flowOn(Dispatchers.IO)

    /** Like and dislike counts from Return YouTube Dislike. */
    suspend fun dislikes(videoId: String): Pair<String?, String?>? = io {
        withTimeoutOrNull(8_000) { items.getDislikeDataObserve(videoId).awaitFirstOrNull() }?.let { it.likeCount to it.dislikeCount }
    }

    // ---- Playlists ---------------------------------------------------------------------------

    data class PlaylistChoice(val id: String, val title: String, val contains: Boolean, val size: Int)

    suspend fun playlistsFor(videoId: String): List<PlaylistChoice> = io {
        items.getPlaylistsInfoObserve(videoId).awaitFirstOrNull().orEmpty()
            .map { PlaylistChoice(it.playlistId, it.title.orEmpty(), it.isSelected, it.size) }
    }

    suspend fun setInPlaylist(playlistId: String, videoId: String, add: Boolean) {
        io {
            if (add) items.addToPlaylistObserve(playlistId, videoId).awaitFirstOrNull()
            else items.removeFromPlaylistObserve(playlistId, videoId).awaitFirstOrNull()
        }
    }

    suspend fun createPlaylist(name: String, videoId: String) {
        io { items.createPlaylistObserve(name, videoId).awaitFirstOrNull() }
    }

    // ---- Channel notifications (bell) and the notifications feed ----------------------------

    data class BellOption(val title: String, val selected: Boolean, val state: com.liskovsoft.mediaserviceinterfaces.data.NotificationState)

    fun bellOptions(metadata: MediaItemMetadata?): List<BellOption> =
        metadata?.notificationStates.orEmpty().map { BellOption(it.title.orEmpty(), it.isSelected, it) }

    suspend fun setBell(option: BellOption) {
        io { service.notificationsService.setNotificationStateObserve(option.state).awaitFirstOrNull() }
    }

    suspend fun notifications(): Shelf? = io {
        service.notificationsService.notificationItemsObserve.awaitFirstOrNull()?.toShelf("Notifications")
    }

    // ---- Recommendation feedback --------------------------------------------------------------

    /** "Not interested": YouTube stops recommending it. False when the card has no feedback token. */
    suspend fun notInterested(video: Video): Boolean = io {
        val token = video.source?.feedbackToken ?: video.source?.feedbackToken2 ?: return@io false
        items.markAsNotInterestedObserve(token).awaitFirstOrNull()
        true
    }

    /** Marks a video watched by saving its position at the end. */
    suspend fun markWatched(video: Video) {
        val end = video.durationMs.takeIf { it > 0 } ?: return
        saveProgress(video.id, end)
    }

    // ---- Accounts -----------------------------------------------------------------------------

    data class AccountInfo(val name: String, val email: String?, val avatarUrl: String?, val selected: Boolean, val source: com.liskovsoft.mediaserviceinterfaces.oauth.Account)

    suspend fun accounts(): List<AccountInfo> = io {
        signIn.accounts.orEmpty().filter { !it.isEmpty }.map { AccountInfo(it.name.orEmpty(), it.email, it.avatarImageUrl, it.isSelected, it) }
    }

    suspend fun selectAccount(account: AccountInfo) {
        io { signIn.selectAccount(account.source) }
        notifyAccountChanged()
    }

    suspend fun removeAccount(account: AccountInfo) {
        io { signIn.removeAccount(account.source) }
        notifyAccountChanged()
    }

    /** Signed out but keeping the saved accounts: browse as a guest. */
    suspend fun useNoAccount() {
        io { signIn.selectAccount(null) }
        notifyAccountChanged()
    }

    // ---- Channel groups -----------------------------------------------------------------------

    /** Newest videos from a group of channels, via their RSS feeds. */
    suspend fun channelsFeed(title: String, channelIds: List<String>): Shelf? = io {
        if (channelIds.isEmpty()) return@io null
        content.getRssFeedObserve(*channelIds.toTypedArray()).awaitFirstOrNull()?.toShelf(title)
    }

    // ---- Mapping ----------------------------------------------------------------------------

    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }

    private fun MediaGroup.toShelf(fallbackTitle: String): Shelf? {
        // YouTube sometimes lists the same video twice in a shelf.
        val videos = mediaItems.orEmpty().mapNotNull { it.toVideo() }.distinctBy { it.kind to it.id }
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
