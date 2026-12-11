package com.parctube.app.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Format
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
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
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager
import com.parctube.app.data.Chapter
import com.parctube.app.data.PlaybackQueue
import com.parctube.app.data.Segment
import com.parctube.app.data.Settings
import com.parctube.app.data.Video
import com.parctube.app.data.YouTubeRepository
import com.parctube.app.player.sabr.SabrDataSource
import com.parctube.app.player.sabr.SabrSource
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
    /** What is playing, e.g. "1080p60 · vp9", for the OSD. */
    val formatLabel: String? = null,
    /** How the stream was delivered: "DASH", "HLS", or "Low quality (360p) fallback". */
    val streamType: String? = null,
    val likeStatus: Int = 0,
    val subscribed: Boolean? = null,
    val publishedDate: String? = null,
    val commentsKey: String? = null,
    val liveChatKey: String? = null,
    val isLive: Boolean = false,
    /** From Return YouTube Dislike, when enabled. */
    val likeCount: String? = null,
    val dislikeCount: String? = null,
    /** The channel's notification (bell) choices, when signed in. */
    val bell: List<YouTubeRepository.BellOption> = emptyList(),
    val videoFps: Float = 0f,
    /** True when stopped at the end because the repeat mode says "pause after each video". */
    val endedPaused: Boolean = false,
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
        .setBandwidthMeter(bandwidthMeter)
        // The JVC TV has ~0.5 GB free RAM: keep the forward buffer modest. Start after 1.5 s of media.
        .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(15_000, 40_000, 1_500, 3_000).build())
        .setSeekBackIncrementMs(10_000)
        .setSeekForwardIncrementMs(10_000)
        .build()

    private val dataSource = OkHttpDataSource.Factory(OkHttpManager.instance().client)
        .setUserAgent(DefaultHeaders.APP_USER_AGENT)
        .setTransferListener(bandwidthMeter)

    companion object {
        /**
         * One meter for the app's lifetime, so each video starts from the bandwidth measured on the
         * last one instead of a cautious default (which is what made adaptive streams start at 360p).
         */
        private val bandwidthMeter by lazy {
            DefaultBandwidthMeter.Builder(com.parctube.app.ParcTubeApp.instance).setInitialBitrateEstimate(12_000_000).build()
        }
    }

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
                android.util.Log.w("PTPLAY", "error ${error.errorCodeName}", error)
                // Expired or refused stream URLs (HTTP 403/410): like SmartTube, try the next YouTube
                // client once and resume where we were.
                val http = error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE
                val video = _ui.value.video
                val reload = generateSequence(error as Throwable) { it.cause }.any { it is com.parctube.app.player.sabr.SabrReloadException }
                if (video != null && _ui.value.streamType == "SABR" && reload && sabrReloadedFor != video.id) {
                    // The server wants fresh stream URLs (they expire): fetch the video again and carry on.
                    sabrReloadedFor = video.id
                    runCatching { YouTubeServiceManager.instance().invalidateFormatCache() }
                    play(video, startAtMs = player.currentPosition, isRetry = true)
                    return
                }
                if (video != null && _ui.value.streamType == "SABR" && sabrFailedFor != video.id) {
                    // Our SABR client failed for this video: fall back to hunting for a client with DASH/HLS.
                    android.util.Log.w("PTSABR", "SABR playback failed for ${video.id}, falling back", error)
                    sabrFailedFor = video.id
                    val at = player.currentPosition
                    play(video, startAtMs = at, isRetry = true)
                    return
                }
                if (http && video != null && !retriedAfterError) {
                    retriedAfterError = true
                    val at = player.currentPosition
                    runCatching { YouTubeServiceManager.instance().switchNextClientNow() }
                    play(video, startAtMs = at, isRetry = true)
                    return
                }
                _ui.update { it.copy(loading = false, error = "Playback error: ${error.errorCodeName}\n${error.message ?: ""}") }
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) = applyVolumeBoost()
            override fun onTracksChanged(tracks: Tracks) = updateFormatLabel()
            override fun onVideoSizeChanged(videoSize: VideoSize) = updateFormatLabel()

            override fun onRenderedFirstFrame() {
                if (startedAt > 0) {
                    android.util.Log.i("PTPLAY", "first frame after ${System.currentTimeMillis() - startedAt} ms, format=${_ui.value.formatLabel}")
                    startedAt = 0
                }
            }
        })
        scope.launch { tick() }
    }

    private var retriedAfterError = false
    /** The video whose SABR playback failed; it is replayed without SABR. */
    private var sabrFailedFor: String? = null
    private var sabrReloadedFor: String? = null
    private var sabrSession: com.parctube.app.player.sabr.SabrSession? = null
    private var startedAt = 0L

    /** Track selection from the settings: preferred height, codec order, fixed or adaptive. */
    private fun applySettings() {
        val s = Settings.current
        trackSelector.parameters = trackSelector.buildUponParameters()
            .clearOverrides()
            .setMaxVideoSize(s.maxQuality * 16 / 9 + 64, s.maxQuality)
            .setPreferredVideoMimeTypes(*VideoFormats.preferredMimeTypes(s.videoCodec).toTypedArray())
            // Fixed format (SmartTube's default): the best track within the limits from the first
            // segment, instead of starting low and climbing.
            .setForceHighestSupportedBitrate(!s.adaptiveQuality)
            .setPreferredTextLanguage(s.captionTranslate.ifBlank { s.captionLanguage }.ifBlank { null })
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, s.captionLanguage.isBlank() && s.captionTranslate.isBlank())
            .build()
        player.repeatMode = if (s.repeatMode == "one") Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        applyVolumeBoost()
    }

    private var enhancer: android.media.audiofx.LoudnessEnhancer? = null
    private var enhancerSession = C.AUDIO_SESSION_ID_UNSET

    /** Volume boost above 100% with Android's loudness enhancer on the player's audio session. */
    fun applyVolumeBoost() {
        val pct = Settings.current.volumeBoost
        val session = player.audioSessionId
        runCatching {
            if (pct <= 100 || session == C.AUDIO_SESSION_ID_UNSET) { enhancer?.enabled = false; return }
            if (enhancer == null || enhancerSession != session) {
                enhancer?.release()
                enhancer = android.media.audiofx.LoudnessEnhancer(session)
                enhancerSession = session
            }
            enhancer?.setTargetGain((2000 * kotlin.math.log10(pct / 100.0)).toInt())
            enhancer?.enabled = true
        }.onFailure { android.util.Log.w("PTPLAY", "volume boost unavailable", it) }
    }

    fun setVolumeBoost(pct: Int) {
        Settings.update { it.copy(volumeBoost = pct) }
        applyVolumeBoost()
        showToast(if (pct <= 100) "Volume boost off" else "Volume boost $pct%")
    }

    fun setRepeat(mode: String) {
        Settings.update { it.copy(repeatMode = mode) }
        player.repeatMode = if (mode == "one") Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    fun setShuffle(on: Boolean) = Settings.update { it.copy(shuffle = on) }

    private fun updateFormatLabel() {
        val f = player.videoFormat ?: selectedVideoFormat()
        _ui.update { it.copy(formatLabel = f?.let(VideoFormats::shortLabel), videoFps = f?.frameRate?.takeIf { r -> r > 0 } ?: 0f) }
    }

    private fun selectedVideoFormat(): Format? = player.currentTracks.groups
        .filter { it.type == C.TRACK_TYPE_VIDEO }
        .firstNotNullOfOrNull { g -> (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it) } }

    /** Videos played before this one in this player session, for the Previous button. */
    private val history = ArrayDeque<Video>()

    fun play(video: Video, startAtMs: Long? = null, isRetry: Boolean = false, fromHistory: Boolean = false) {
        _ui.value.video?.takeIf { it.id != video.id && !isRetry && !fromHistory }?.let { history.addLast(it) }
        saveProgress()
        loadJob?.cancel()
        skippedSegment = null
        lastSavedMs = 0
        if (!isRetry) retriedAfterError = false
        startedAt = System.currentTimeMillis()
        val previous = _ui.value
        _ui.value = PlayerUi(
            video = video,
            speed = Settings.speedFor(video.channelId),
            skipEnabled = previous.skipEnabled,
            sleepAtMs = previous.sleepAtMs,
            sleepAfterVideo = previous.sleepAfterVideo,
        )
        player.stop()
        sabrSession?.release()
        sabrSession = null
        applySettings()
        if (video.id.startsWith("test:")) return playTestStream(video)
        if (video.id.startsWith("sabrtest:")) return playSabrTest(video)
        loadJob = scope.launch {
            val allowSabr = Settings.current.sabrStreaming && sabrFailedFor != video.id
            val info = runCatching { repo.playableFormatInfo(video.id, allowSabr) }.getOrElse {
                _ui.update { s -> s.copy(loading = false, error = "Couldn't load video: ${it.message}") }
                return@launch
            }
            if (info == null || info.isUnplayable || !info.containsMedia()) {
                _ui.update { it.copy(loading = false, error = info?.playabilityReason ?: "This video can't be played") }
                return@launch
            }
            android.util.Log.i("PTFMT", "video=${video.id} dash=${info.containsDashFormats()} sabr=${info.containsSabrFormats()} " +
                "url=${info.containsUrlFormats()} hls=${info.containsHlsUrl()} dashUrl=${info.containsDashUrl()} live=${info.isLive} " +
                "fetched in ${System.currentTimeMillis() - startedAt} ms, adaptive=${info.adaptiveFormats?.size} " +
                info.adaptiveFormats.orEmpty().take(40).joinToString { "${it.iTag}:${it.qualityLabel}:${it.mimeType?.substringBefore(';')}:${it.formatType}" })
            val (source, type) = runCatching { withContext(Dispatchers.IO) { buildSource(video.id, info, allowSabr) } }.getOrElse {
                _ui.update { s -> s.copy(loading = false, error = "Couldn't build the stream: ${it.message}") }
                return@launch
            }
            currentSubtitles = info.subtitles.orEmpty()
            baseSource = source
            val duration = info.mediaDurationMs.takeIf { it > 0 } ?: video.durationMs
            val resumeMs = startAtMs ?: if (video.percentWatched in 1..95 && duration > 0) duration * video.percentWatched / 100 else 0L
            player.setMediaSource(withTranslation(source), resumeMs)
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
                    streamType = type,
                )
            }
            if (type.startsWith("Low")) showToast("Only a low-quality stream was available for this video")
            launch { loadExtras(video.id) }
        }
    }

    private var currentSubtitles: List<com.liskovsoft.mediaserviceinterfaces.data.MediaSubtitle> = emptyList()
    private var baseSource: MediaSource? = null

    /** Languages offered for auto-translated captions. */
    val translateLanguages = listOf(
        "en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German", "it" to "Italian", "pt" to "Portuguese",
        "nl" to "Dutch", "pl" to "Polish", "ru" to "Russian", "uk" to "Ukrainian", "tr" to "Turkish", "ar" to "Arabic",
        "hi" to "Hindi", "ja" to "Japanese", "ko" to "Korean", "zh-Hans" to "Chinese",
    )

    /** Adds YouTube's machine translation of the video's captions as an extra caption track. */
    private fun withTranslation(source: MediaSource): MediaSource {
        val lang = Settings.current.captionTranslate.ifBlank { return source }
        val sub = currentSubtitles.firstOrNull { it.isTranslatable && it.languageCode?.startsWith(lang.substringBefore('-')) != true }
            ?: return source
        val url = Uri.parse(sub.baseUrl ?: return source).let { u ->
            val b = u.buildUpon().clearQuery()
            u.queryParameterNames.filter { it != "tlang" && it != "fmt" }.forEach { k -> u.getQueryParameters(k).forEach { b.appendQueryParameter(k, it) } }
            b.appendQueryParameter("tlang", lang).appendQueryParameter("fmt", "vtt").build()
        }
        val label = "${translateLanguages.firstOrNull { it.first == lang }?.second ?: lang} (auto-translated)"
        val config = MediaItem.SubtitleConfiguration.Builder(url)
            .setMimeType(MimeTypes.TEXT_VTT).setLanguage(lang).setLabel(label).setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()
        val subSource = androidx.media3.exoplayer.source.SingleSampleMediaSource.Factory(dataSource).createMediaSource(config, C.TIME_UNSET)
        return androidx.media3.exoplayer.source.MergingMediaSource(source, subSource)
    }

    /** Turns auto-translation on (a language code) or off (""), keeping the playback position. */
    fun setTranslation(lang: String) {
        Settings.update { it.copy(captionTranslate = lang) }
        val base = baseSource ?: return
        val pos = player.currentPosition
        val playing = player.playWhenReady
        applySettings()
        player.setMediaSource(withTranslation(base), pos)
        player.prepare()
        player.playWhenReady = playing
        showToast(if (lang.isBlank()) "Auto-translate off" else "Captions auto-translated")
    }

    /**
     * `test:<DASH manifest URL>` plays a public test stream through the same player UI. The
     * emulator tests use it, since YouTube refuses CI machines ("confirm you're not a bot").
     */
    private fun playTestStream(video: Video) {
        val url = video.id.removePrefix("test:")
        player.setMediaSource(DashMediaSource.Factory(dataSource).createMediaSource(MediaItem.fromUri(url)))
        player.prepare()
        player.play()
        _ui.update {
            it.copy(
                video = video.copy(title = video.title.ifBlank { "Test stream" }, channel = "ParcTube test"),
                streamType = "DASH (test)",
                chapters = listOf(Chapter("Opening", 0), Chapter("Middle", 120_000), Chapter("Ending", 400_000)),
                upNext = (1..6).map { n -> Video(id = video.id, title = "Test stream $n", channel = "ParcTube test", durationMs = 734_000) },
            )
        }
    }

    /** `sabrtest:<server>[#webm]`: plays the fake SABR server's files through the SABR client (emulator tests). */
    private fun playSabrTest(video: Video) {
        val spec = video.id.removePrefix("sabrtest:")
        loadJob = scope.launch {
            val built = runCatching {
                withContext(Dispatchers.IO) { SabrSource.buildTest(spec.substringBefore('#'), OkHttpManager.instance().client, spec.endsWith("#webm")) }
            }.getOrElse {
                _ui.update { s -> s.copy(loading = false, error = "SABR test: ${it.message}") }
                return@launch
            }
            sabrSession = built.session
            val uri = Uri.parse("https://www.youtube.com/watch?v=sabrtest")
            val manifest = DashManifestParser().parse(uri, built.manifestXml.byteInputStream())
            player.setMediaSource(DashMediaSource.Factory(SabrDataSource.Factory(built.session, dataSource, null))
                .createMediaSource(manifest, MediaItem.Builder().setUri(uri).setMediaId("sabrtest").setMimeType(MimeTypes.APPLICATION_MPD).build()))
            player.prepare()
            player.play()
            _ui.update {
                it.copy(video = video.copy(title = "SABR test stream", channel = "ParcTube test"), streamType = "SABR")
            }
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
                likeStatus = meta?.likeStatus ?: 0,
                subscribed = meta?.let { m -> m.isSubscribed },
                publishedDate = meta?.publishedDate,
                commentsKey = meta?.commentsKey,
                liveChatKey = meta?.liveChatKey,
                isLive = meta?.isLive == true || s.video?.isLive == true,
                bell = repo.bellOptions(meta),
                upNext = upNext.filter { it.id != videoId }.take(20),
                video = s.video?.copy(channelId = s.video.channelId ?: meta?.channelId),
            )
        }
        if (Settings.current.showDislikes) {
            repo.dislikes(videoId)?.let { (likes, dislikes) -> _ui.update { it.copy(likeCount = likes, dislikeCount = dislikes) } }
        }
        if (_ui.value.storyboard == null) {
            runCatching { repo.storyboard(videoId) }.getOrNull()?.let { sb -> _ui.update { it.copy(storyboard = sb) } }
        }
    }

    private fun buildSource(videoId: String, info: MediaItemFormatInfo, allowSabr: Boolean): Pair<MediaSource, String> {
        val watchUri = Uri.parse("https://www.youtube.com/watch?v=$videoId")
        return when {
            !info.containsDashFormats() && allowSabr && SabrSource.canPlay(info) -> {
                val built = SabrSource.build(info, OkHttpManager.instance().client)
                sabrSession = built.session
                val manifest = DashManifestParser().parse(watchUri, built.manifestXml.byteInputStream())
                DashMediaSource.Factory(SabrDataSource.Factory(built.session, dataSource, null)).createMediaSource(
                    manifest,
                    MediaItem.Builder().setUri(watchUri).setMediaId(videoId).setMimeType(MimeTypes.APPLICATION_MPD).build(),
                ) to "SABR"
            }
            info.containsDashFormats() && !info.isLive -> {
                val manifest = DashManifestParser().parse(watchUri, info.createMpdStream())
                DashMediaSource.Factory(dataSource).createMediaSource(
                    manifest,
                    MediaItem.Builder().setUri(watchUri).setMediaId(videoId).setMimeType(MimeTypes.APPLICATION_MPD).build(),
                ) to "DASH"
            }
            info.isLive && info.containsHlsUrl() ->
                HlsMediaSource.Factory(dataSource).createMediaSource(MediaItem.fromUri(info.hlsManifestUrl)) to "HLS (live)"
            info.containsDashUrl() ->
                DashMediaSource.Factory(dataSource).createMediaSource(MediaItem.fromUri(info.dashManifestUrl)) to "DASH"
            info.containsHlsUrl() ->
                HlsMediaSource.Factory(dataSource).createMediaSource(MediaItem.fromUri(info.hlsManifestUrl)) to "HLS"
            info.containsUrlFormats() ->
                ProgressiveMediaSource.Factory(dataSource).createMediaSource(MediaItem.fromUri(info.createUrlList().first())) to
                    "Low quality (360p) fallback"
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

    fun toast(text: String) = showToast(text)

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
        val s = Settings.current
        if (s.repeatMode == "pause") {
            _ui.update { it.copy(endedPaused = true) }
            showToast("Stopped after this video (repeat mode)")
            return
        }
        val next = nextVideo(autoplay = s.autoplay || s.repeatMode == "all")
            ?: if (s.repeatMode == "all") (history.firstOrNull() ?: _ui.value.video) else null
        if (next != null) {
            if (s.repeatMode == "all" && next == history.firstOrNull()) history.clear()
            play(next)
        } else {
            _ui.update { it.copy(finished = true) }
        }
    }

    /** The queue first, then Up next; shuffled when shuffle is on. */
    private fun nextVideo(autoplay: Boolean = true): Video? {
        val queue = PlaybackQueue.items.value
        if (Settings.current.shuffle) {
            if (queue.isNotEmpty()) return queue.random().also { PlaybackQueue.remove(it) }
            return if (autoplay) _ui.value.upNext.randomOrNull() else null
        }
        return PlaybackQueue.pop() ?: if (autoplay) _ui.value.upNext.firstOrNull() else null
    }

    // ---- Playlists, bell, comments --------------------------------------------------------------

    suspend fun playlists(): List<YouTubeRepository.PlaylistChoice> =
        _ui.value.video?.id?.let { id -> runCatching { repo.playlistsFor(id) }.getOrDefault(emptyList()) }.orEmpty()

    fun setInPlaylist(choice: YouTubeRepository.PlaylistChoice, add: Boolean) {
        val id = _ui.value.video?.id ?: return
        scope.launch {
            runCatching { repo.setInPlaylist(choice.id, id, add) }
                .onSuccess { showToast(if (add) "Saved to ${choice.title}" else "Removed from ${choice.title}") }
                .onFailure { showToast("Couldn't change the playlist (sign in first)") }
        }
    }

    fun createPlaylist(name: String) {
        val id = _ui.value.video?.id ?: return
        scope.launch {
            runCatching { repo.createPlaylist(name, id) }
                .onSuccess { showToast("Created playlist \"$name\"") }
                .onFailure { showToast("Couldn't create the playlist (sign in first)") }
        }
    }

    fun setBell(option: YouTubeRepository.BellOption) {
        scope.launch {
            runCatching { repo.setBell(option) }
                .onSuccess {
                    _ui.update { s -> s.copy(bell = s.bell.map { it.copy(selected = it.title == option.title) }) }
                    showToast("Notifications: ${option.title}")
                }
                .onFailure { showToast("Couldn't change notifications") }
        }
    }

    fun markWatchedAndNext() {
        _ui.value.video?.let { v -> scope.launch { runCatching { repo.saveProgress(v.id, player.duration.coerceAtLeast(1)) } } }
        playNext()
    }

    // ---- Controls ---------------------------------------------------------------------------

    fun togglePlay() = if (player.isPlaying) player.pause() else player.play()

    fun seekTo(ms: Long) {
        skippedSegment = null
        player.seekTo(ms.coerceIn(0, player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE))
    }

    fun seekBy(deltaMs: Long) = seekTo(player.currentPosition + deltaMs)

    fun playNext() {
        val next = nextVideo() ?: return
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

    /**
     * Every video format of the current stream, like SmartTube's "Video formats" list, with
     * "Auto" on top. Picking one also makes its height and codec the default for later videos.
     */
    fun formatOptions(): List<TrackOption> {
        val groups = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
        val overridden = player.trackSelectionParameters.overrides.keys.any { o -> groups.any { it.mediaTrackGroup == o } }
        val s = Settings.current
        val autoLabel = if (s.adaptiveQuality) "Auto (adaptive, up to ${s.maxQuality}p)" else "Auto (best up to ${s.maxQuality}p)"
        val auto = TrackOption(autoLabel, !overridden) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO).build()
        }
        data class Entry(val group: Tracks.Group, val index: Int, val format: Format)
        val entries = groups.flatMap { g ->
            (0 until g.length).filter { g.isTrackSupported(it) }.map { Entry(g, it, g.getTrackFormat(it)) }
        }.sortedWith(
            compareByDescending<Entry> { VideoFormats.qualityOf(it.format) }
                .thenByDescending { it.format.frameRate }
                .thenByDescending { it.format.bitrate },
        )
        return listOf(auto) + entries.map { e ->
            TrackOption(VideoFormats.label(e.format), overridden && e.group.isTrackSelected(e.index)) {
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setOverrideForType(TrackSelectionOverride(e.group.mediaTrackGroup, e.index))
                    .build()
                val height = VideoFormats.qualityOf(e.format)
                Settings.update { it.copy(maxQuality = height, videoCodec = VideoFormats.codecSetting(e.format)) }
            }
        }
    }

    /** Audio tracks (languages / qualities) when the stream has more than one. */
    fun audioOptions(): List<TrackOption> {
        val groups = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        return groups.flatMap { g ->
            (0 until g.length).filter { g.isTrackSupported(it) }.map { i ->
                val f = g.getTrackFormat(i)
                val kbps = listOf(f.averageBitrate, f.bitrate).firstOrNull { it > 0 }?.let { " · ${it / 1000} kbps" } ?: ""
                val codec = f.codecs?.substringBefore('.') ?: f.sampleMimeType?.substringAfter('/') ?: ""
                val name = f.label ?: f.language?.let { java.util.Locale.forLanguageTag(it).displayName } ?: "Audio"
                TrackOption("$name · $codec$kbps", g.isTrackSelected(i)) {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i))
                        .build()
                }
            }
        }
    }

    fun toggleLike() {
        val v = _ui.value.video ?: return
        val liked = _ui.value.likeStatus == 1
        _ui.update { it.copy(likeStatus = if (liked) 0 else 1) }
        scope.launch {
            runCatching { repo.setLike(v, !liked) }.onFailure {
                _ui.update { s -> s.copy(likeStatus = if (liked) 1 else 0) }
                showToast("Couldn't update the like (sign in first)")
            }
        }
    }

    fun toggleSubscribe() {
        val id = _ui.value.video?.channelId ?: return
        val subscribed = _ui.value.subscribed == true
        _ui.update { it.copy(subscribed = !subscribed) }
        scope.launch {
            runCatching { repo.setSubscribed(id, !subscribed) }
                .onSuccess { showToast(if (subscribed) "Unsubscribed" else "Subscribed") }
                .onFailure {
                    _ui.update { s -> s.copy(subscribed = subscribed) }
                    showToast("Couldn't change the subscription (sign in first)")
                }
        }
    }

    /** Restart, or the previous video when already near the start (like a media remote). */
    fun restartOrPrevious() {
        if (player.currentPosition > 5_000 || history.isEmpty()) seekTo(0) else play(history.removeLast(), fromHistory = true)
    }

    fun captionOptions(): List<TrackOption> {
        val groups = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        val disabled = C.TRACK_TYPE_TEXT in player.trackSelectionParameters.disabledTrackTypes
        val off = TrackOption("Off", disabled || groups.none { it.isSelected }) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        }
        val translate = Settings.current.captionTranslate
        val translations = if (currentSubtitles.any { it.isTranslatable }) {
            listOf(TrackOption("Auto-translate: off", translate.isBlank()) { if (translate.isNotBlank()) setTranslation("") }) +
                translateLanguages.map { (code, name) ->
                    TrackOption("Auto-translate to $name", translate == code) { setTranslation(code) }
                }
        } else emptyList()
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
        } + translations
    }

    fun release() {
        saveProgress()
        runCatching { enhancer?.release() }
        player.release()
        sabrSession?.release()
    }
}
