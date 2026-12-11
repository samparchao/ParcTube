package com.parctube.app.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.liskovsoft.googlecommon.common.helpers.DefaultHeaders
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemStoryboard
import com.liskovsoft.sharedutils.okhttp.OkHttpManager
import com.parctube.app.data.Chapter
import com.parctube.app.data.PlaybackQueue
import com.parctube.app.data.Segment
import com.parctube.app.data.Settings
import com.parctube.app.data.Video
import com.parctube.app.data.YouTubeRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class TrackOption(val label: String, val selected: Boolean, val select: () -> Unit)

data class PlayerUi(
    val video: Video? = null,
    val loading: Boolean = true,
    val error: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0,
    val bufferedMs: Long = 0,
    val durationMs: Long = 0,
    val speed: Float = 1f,
    val chapters: List<Chapter> = emptyList(),
    val segments: List<Segment> = emptyList(),
    val storyboard: MediaItemStoryboard? = null,
    val upNext: List<Video> = emptyList(),
    val viewCount: String? = null,
    val skipEnabled: Boolean = true,
    /** Epoch ms when the sleep timer pauses playback, or null. */
    val sleepAtMs: Long? = null,
    val sleepAfterVideo: Boolean = false,
    /** Short message shown briefly on screen (e.g. "Skipped sponsor"). */
    val toast: String? = null,
    val finished: Boolean = false,
) {
    val currentChapter: Chapter? get() = chapters.lastOrNull { it.startMs <= positionMs }
}

/**
 * Owns the ExoPlayer and everything around a playing video: stream loading through
 * MediaServiceCore, SponsorBlock skipping, history sync, autoplay/queue, sleep timer.
 */
class PlayerController(context: Context, private val scope: CoroutineScope) {
    private val repo = YouTubeRepository
    private val trackSelector = DefaultTrackSelector(context)

    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setTrackSelector(trackSelector)
        // The JVC TV has ~0.5 GB free RAM: keep the forward buffer modest.
        .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(15_000, 40_000, 1_500, 3_000).build())
        .setSeekBackIncrementMs(10_000)
        .setSeekForwardIncrementMs(10_000)
        .build()

    private val dataSource = OkHttpDataSource.Factory(OkHttpManager.instance().client)
        .setUserAgent(DefaultHeaders.APP_USER_AGENT)

    private val _ui = MutableStateFlow(PlayerUi())
    val ui: StateFlow<PlayerUi> = _ui.asStateFlow()

    private var loadJob: Job? = null
    private var lastSavedMs = 0L
    private var skippedSegment: Segment? = null

    init {
        applySettings()
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) = _ui.update { it.copy(isPlaying = isPlaying) }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) _ui.update { it.copy(loading = false, durationMs = player.duration.coerceAtLeast(0)) }
                if (state == Player.STATE_BUFFERING) _ui.update { it.copy(loading = true) }
                if (state == Player.STATE_ENDED) onEnded()
            }

            override fun onPlayerError(error: PlaybackException) {
                _ui.update { it.copy(loading = false, error = "Playback error: ${error.errorCodeName}\n${error.message ?: ""}") }
            }
        })
        scope.launch { tick() }
    }

    private fun applySettings() {
        val s = Settings.current
        trackSelector.parameters = trackSelector.buildUponParameters()
            .setMaxVideoSize(s.maxQuality * 16 / 9 + 64, s.maxQuality)
            .setPreferredTextLanguage(s.captionLanguage.ifBlank { null })
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, s.captionLanguage.isBlank())
            .build()
    }

    fun play(video: Video) {
        saveProgress()
        loadJob?.cancel()
        skippedSegment = null
        lastSavedMs = 0
        _ui.value = PlayerUi(
            video = video,
            speed = Settings.speedFor(video.channelId),
            skipEnabled = _ui.value.skipEnabled,
            sleepAtMs = _ui.value.sleepAtMs,
        )
        player.stop()
        loadJob = scope.launch {
            val info = runCatching { repo.formatInfo(video.id) }.getOrElse {
                _ui.update { s -> s.copy(loading = false, error = "Couldn't load video: ${it.message}") }
                return@launch
            }
            if (info == null || info.isUnplayable || !info.containsMedia()) {
                _ui.update { it.copy(loading = false, error = info?.playabilityReason ?: "This video can't be played") }
                return@launch
            }
            android.util.Log.i("PTFMT", "video=${video.id} dash=${info.containsDashFormats()} sabr=${info.containsSabrFormats()} " +
                "url=${info.containsUrlFormats()} hls=${info.containsHlsUrl()} dashUrl=${info.containsDashUrl()} live=${info.isLive} " +
                "adaptive=${info.adaptiveFormats?.size} " + info.adaptiveFormats.orEmpty().take(40).joinToString { "${it.iTag}:${it.qualityLabel}:${it.mimeType?.substringBefore(';')}:${it.formatType}" })
            val source = runCatching { withContext(Dispatchers.IO) { buildSource(video.id, info) } }.getOrElse {
                _ui.update { s -> s.copy(loading = false, error = "Couldn't build the stream: ${it.message}") }
                return@launch
            }
            val duration = info.mediaDurationMs.takeIf { it > 0 } ?: video.durationMs
            val resumeMs = if (video.percentWatched in 1..95 && duration > 0) duration * video.percentWatched / 100 else 0L
            player.setMediaSource(source, resumeMs)
            player.setPlaybackSpeed(_ui.value.speed)
            if (Settings.current.normalizeLoudness && info.volumeLevel > 0f) player.volume = info.volumeLevel.coerceIn(0.05f, 1f)
            else player.volume = 1f
            player.prepare()
            player.play()
            _ui.update {
                it.copy(
                    video = video.copy(
                        title = video.title.ifBlank { info.title.orEmpty() },
                        channel = video.channel.ifBlank { info.author.orEmpty() },
                        channelId = video.channelId ?: info.channelId,
                    ),
                    viewCount = info.viewCount,
                    storyboard = runCatching { info.createStoryboard() }.getOrNull(),
                )
            }
            launch { loadExtras(video.id) }
        }
    }

    private suspend fun loadExtras(videoId: String) {
        val all = Settings.CATEGORIES.map { it.first }.toSet()
        val segments = runCatching { repo.segments(videoId, all) }.getOrDefault(emptyList())
        _ui.update { it.copy(segments = segments) }
        val meta = runCatching { repo.metadata(videoId) }.getOrNull()
        val next = repo.nextVideo(meta)
        val upNext = listOfNotNull(next) + repo.suggestions(meta).filter { it.id != next?.id }
        _ui.update { s ->
            s.copy(
                chapters = repo.chapters(meta),
                upNext = upNext.filter { it.id != videoId }.take(20),
                video = s.video?.copy(channelId = s.video.channelId ?: meta?.channelId),
            )
        }
        if (_ui.value.storyboard == null) {
            runCatching { repo.storyboard(videoId) }.getOrNull()?.let { sb -> _ui.update { it.copy(storyboard = sb) } }
        }
    }

    private fun buildSource(videoId: String, info: MediaItemFormatInfo): MediaSource {
        val watchUri = Uri.parse("https://www.youtube.com/watch?v=$videoId")
        return when {
            info.containsDashFormats() && !info.isLive -> {
                val manifest = DashManifestParser().parse(watchUri, info.createMpdStream())
                DashMediaSource.Factory(dataSource).createMediaSource(
                    manifest,
                    MediaItem.Builder().setUri(watchUri).setMediaId(videoId).setMimeType(MimeTypes.APPLICATION_MPD).build(),
                )
            }
            info.isLive && info.containsHlsUrl() ->
                HlsMediaSource.Factory(dataSource).createMediaSource(MediaItem.fromUri(info.hlsManifestUrl))
            info.containsDashUrl() ->
                DashMediaSource.Factory(dataSource).createMediaSource(MediaItem.fromUri(info.dashManifestUrl))
            info.containsHlsUrl() ->
                HlsMediaSource.Factory(dataSource).createMediaSource(MediaItem.fromUri(info.hlsManifestUrl))
            info.containsUrlFormats() ->
                ProgressiveMediaSource.Factory(dataSource).createMediaSource(MediaItem.fromUri(info.createUrlList().first()))
            else -> error("No playable stream (format not supported yet)")
        }
    }

    // ---- Periodic work: position, SponsorBlock, history, sleep timer ------------------------

    private suspend fun tick() {
        while (scope.isActive) {
            delay(400)
            val pos = player.currentPosition
            _ui.update { it.copy(positionMs = pos, bufferedMs = player.bufferedPosition) }
            val s = _ui.value
            if (s.video == null || s.loading) continue

            if (s.skipEnabled && player.isPlaying) {
                val seg = s.segments.firstOrNull {
                    it.category in Settings.current.skipCategories && pos >= it.startMs && pos < it.endMs - 500
                }
                if (seg != null && seg != skippedSegment) {
                    skippedSegment = seg
                    player.seekTo(seg.endMs)
                    val label = Settings.CATEGORIES.firstOrNull { it.first == seg.category }?.second ?: seg.category
                    showToast("Skipped: $label")
                }
            }
            s.sleepAtMs?.let { at ->
                if (System.currentTimeMillis() >= at) {
                    player.pause()
                    _ui.update { it.copy(sleepAtMs = null) }
                    showToast("Sleep timer: paused")
                }
            }
            if (player.isPlaying && kotlin.math.abs(pos - lastSavedMs) > 30_000) saveProgress()
        }
    }

    private fun showToast(text: String) {
        _ui.update { it.copy(toast = text) }
        scope.launch {
            delay(2500)
            _ui.update { if (it.toast == text) it.copy(toast = null) else it }
        }
    }

    private fun saveProgress() {
        val id = _ui.value.video?.id ?: return
        val pos = player.currentPosition
        if (pos <= 0) return
        lastSavedMs = pos
        scope.launch(NonCancellable) { runCatching { repo.saveProgress(id, pos) } }
    }

    private fun onEnded() {
        saveProgress()
        if (_ui.value.sleepAfterVideo) {
            _ui.update { it.copy(sleepAfterVideo = false) }
            showToast("Sleep timer: stopped after this video")
            return
        }
        val next = PlaybackQueue.pop() ?: if (Settings.current.autoplay) _ui.value.upNext.firstOrNull() else null
        if (next != null) play(next) else _ui.update { it.copy(finished = true) }
    }

    // ---- Controls ---------------------------------------------------------------------------

    fun togglePlay() = if (player.isPlaying) player.pause() else player.play()

    fun seekTo(ms: Long) {
        skippedSegment = null
        player.seekTo(ms.coerceIn(0, player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE))
    }

    fun seekBy(deltaMs: Long) = seekTo(player.currentPosition + deltaMs)

    fun playNext() {
        val next = PlaybackQueue.pop() ?: _ui.value.upNext.firstOrNull() ?: return
        play(next)
    }

    fun retry() { _ui.value.video?.let(::play) }

    fun setSpeed(speed: Float) {
        player.setPlaybackSpeed(speed)
        _ui.update { it.copy(speed = speed) }
        Settings.rememberSpeed(_ui.value.video?.channelId, speed)
    }

    fun setSkipEnabled(enabled: Boolean) = _ui.update { it.copy(skipEnabled = enabled) }

    fun setSleep(minutes: Int?, afterVideo: Boolean = false) = _ui.update {
        it.copy(sleepAtMs = minutes?.let { m -> System.currentTimeMillis() + m * 60_000L }, sleepAfterVideo = afterVideo)
    }

    fun qualityOptions(): List<TrackOption> {
        val groups = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
        val overridden = player.trackSelectionParameters.overrides.keys.any { o -> groups.any { it.mediaTrackGroup == o } }
        val heights = groups.flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) }.map { g.getTrackFormat(it).height } }
            .filter { it > 0 }.distinct().sortedDescending()
        val playing = groups.firstNotNullOfOrNull { g -> (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it) } }
        val auto = TrackOption("Auto (up to ${Settings.current.maxQuality}p)", !overridden) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO).build()
        }
        return listOf(auto) + heights.map { h ->
            val fps = playing?.takeIf { it.height == h }?.frameRate?.takeIf { it > 0 }?.let { " · ${it.toInt()} fps" } ?: ""
            TrackOption("${h}p$fps", overridden && playing?.height == h) { selectHeight(groups, h) }
        }
    }

    private fun selectHeight(groups: List<Tracks.Group>, height: Int) {
        val group = groups.firstOrNull { g -> (0 until g.length).any { g.getTrackFormat(it).height == height } } ?: return
        val indices = (0 until group.length).filter { group.getTrackFormat(it).height == height && group.isTrackSupported(it) }
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, indices))
            .build()
    }

    fun captionOptions(): List<TrackOption> {
        val groups = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        val disabled = C.TRACK_TYPE_TEXT in player.trackSelectionParameters.disabledTrackTypes
        val off = TrackOption("Off", disabled || groups.none { it.isSelected }) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        }
        return listOf(off) + groups.flatMap { g ->
            (0 until g.length).map { i ->
                val f = g.getTrackFormat(i)
                val label = f.label ?: f.language ?: "Track ${i + 1}"
                TrackOption(label, !disabled && g.isTrackSelected(i)) {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i))
                        .build()
                }
            }
        }
    }

    fun release() {
        saveProgress()
        player.release()
    }
}
