package com.parctube.app.remote

import android.util.Log
import com.liskovsoft.mediaserviceinterfaces.data.Command
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager
import com.parctube.app.data.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.rx2.asFlow
import kotlinx.coroutines.rx2.awaitFirstOrNull

/**
 * "Link with TV code", like SmartTube: the YouTube app on a phone links to this TV with a code
 * (or finds it on the same account) and can then send videos, play/pause, seek and skip. Runs
 * over YouTube's lounge protocol, which MediaServiceCore implements.
 */
object RemoteControl {
    private const val TAG = "PTREMOTE"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val service get() = YouTubeServiceManager.instance().remoteControlService
    private var listenJob: Job? = null

    data class OpenRequest(val videoId: String, val positionMs: Long?)

    private val _openRequests = MutableSharedFlow<OpenRequest>(extraBufferCapacity = 4)
    /** A phone asked to play a video. */
    val openRequests = _openRequests.asSharedFlow()

    private val _connected = MutableStateFlow<String?>(null)
    /** Name of the phone that is connected, or null. */
    val connected = _connected.asStateFlow()

    /** What the player exposes to remote commands. Set while a video is open. */
    interface Target {
        fun play()
        fun pause()
        fun seekTo(ms: Long)
        fun next()
        fun previous()
        fun stop()
        fun state(): Triple<Long, Long, Boolean> // position, duration, playing
    }

    @Volatile var target: Target? = null

    fun start() {
        if (!Settings.current.remoteControl || listenJob?.isActive == true) return
        listenJob = scope.launch {
            var backoff = 5_000L
            while (isActive && Settings.current.remoteControl) {
                runCatching {
                    service.commandObserve.asFlow().collect { handle(it); backoff = 5_000L }
                }.onFailure { Log.w(TAG, "listening stopped: ${it.message}") }
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(120_000L)
            }
        }
    }

    fun stop() {
        listenJob?.cancel()
        listenJob = null
        _connected.value = null
    }

    suspend fun pairingCode(): String? = runCatching { service.pairingCodeObserve.awaitFirstOrNull() }.getOrNull()

    private suspend fun handle(c: Command) {
        Log.i(TAG, "command ${c.type} video=${c.videoId} t=${c.currentTimeMs} from ${c.deviceName}")
        val t = target
        when (c.type) {
            Command.TYPE_OPEN_VIDEO -> c.videoId?.let { _openRequests.emit(OpenRequest(it, c.currentTimeMs.takeIf { ms -> ms > 0 })) }
            Command.TYPE_PLAY -> onMain { t?.play() }
            Command.TYPE_PAUSE -> onMain { t?.pause() }
            Command.TYPE_SEEK -> onMain { t?.seekTo(c.currentTimeMs) }
            Command.TYPE_NEXT -> onMain { t?.next() }
            Command.TYPE_PREVIOUS -> onMain { t?.previous() }
            Command.TYPE_STOP -> onMain { t?.stop() }
            Command.TYPE_CONNECTED -> _connected.value = c.deviceName ?: "Phone"
            Command.TYPE_DISCONNECTED -> _connected.value = null
            Command.TYPE_GET_STATE -> postState()
        }
    }

    private suspend fun onMain(block: () -> Unit) = kotlinx.coroutines.withContext(Dispatchers.Main) { block() }

    /** Tells the phone what is playing. */
    fun postStarted(videoId: String, positionMs: Long, durationMs: Long, playing: Boolean) {
        if (!Settings.current.remoteControl || _connected.value == null) return
        scope.launch {
            runCatching { service.postStartPlayingObserve(videoId, positionMs, durationMs, if (playing) 1 else 2).awaitFirstOrNull() }
        }
    }

    fun postState() {
        if (!Settings.current.remoteControl) return
        scope.launch {
            val s = kotlinx.coroutines.withContext(Dispatchers.Main) { target?.state() } ?: return@launch
            runCatching { service.postStateChangeObserve(s.first, s.second, if (s.third) 1 else 2).awaitFirstOrNull() }
        }
    }
}
