package com.parctube.app.data

import com.liskovsoft.mediaserviceinterfaces.ServiceManager
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.rx2.asFlow
import kotlinx.coroutines.rx2.awaitFirstOrNull
import kotlinx.coroutines.withContext

/**
 * Coroutine facade over SmartTube's MediaServiceCore (RxJava 2).
 * Everything runs on Dispatchers.IO: several upstream observables block in subscribe().
 */
class YouTubeRepository(
    private val service: ServiceManager = YouTubeServiceManager.instance(),
) {
    private val content get() = service.contentService
    private val signIn get() = service.signInService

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

    suspend fun subscriptions(): Shelf? = withContext(Dispatchers.IO) {
        content.subscriptionsObserve.awaitFirstOrNull()?.toShelf("New from subscriptions")
    }

    suspend fun history(): Shelf? = withContext(Dispatchers.IO) {
        content.historyObserve.awaitFirstOrNull()?.toShelf("Continue watching")
    }

    suspend fun watchLater(): Shelf? = withContext(Dispatchers.IO) {
        // Watch Later is exposed as one of the playlist rows.
        content.playlistRowsObserve.awaitFirstOrNull()
            ?.firstOrNull { it.title?.contains("later", ignoreCase = true) == true }
            ?.toShelf("Watch later")
    }

    /** Home shelves arrive progressively; each emission is the full list so far. */
    fun home(): Flow<List<Shelf>> = flow {
        val acc = mutableListOf<Shelf>()
        content.homeObserve.asFlow().collect { groups ->
            groups.mapNotNullTo(acc) { it.toShelf(it.title ?: "") }
            emit(acc.toList())
        }
    }.flowOn(Dispatchers.IO)

    private fun MediaGroup.toShelf(fallbackTitle: String): Shelf? {
        val items = mediaItems.orEmpty().mapNotNull { it.toVideo() }
        if (items.isEmpty()) return null
        return Shelf(title?.takeIf { it.isNotBlank() } ?: fallbackTitle, items)
    }

    private fun MediaItem.toVideo(): Video? {
        val id = videoId ?: return null
        return Video(
            id = id,
            title = title.orEmpty(),
            channel = author.orEmpty(),
            subtitle = secondTitle?.toString().orEmpty(),
            thumbnailUrl = cardImageUrl,
            durationMs = durationMs,
            badge = badgeText,
            percentWatched = percentWatched,
            isLive = isLive,
            isShort = isShorts,
        )
    }

    companion object {
        const val ACTIVATE_URL = "youtube.com/activate"
    }
}
