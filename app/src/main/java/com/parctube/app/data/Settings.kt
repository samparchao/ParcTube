package com.parctube.app.data

import android.content.Context
import android.content.SharedPreferences
import com.liskovsoft.mediaserviceinterfaces.data.SponsorSegment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/** App settings in SharedPreferences, exposed as a StateFlow so screens recompose on change. */
object Settings {
    data class Values(
        /** Preferred video height. The player picks the best format at or below it. */
        val maxQuality: Int = 1080,
        /** "auto" (best hardware codec), "av1", "vp9" or "avc". */
        val videoCodec: String = "auto",
        /** false: one fixed format, like SmartTube (sharp from the first frame). true: adaptive bitrate. */
        val adaptiveQuality: Boolean = false,
        /** Fetch a video's streams while its card is focused, so it starts faster. */
        val preloadOnFocus: Boolean = true,
        /** Play YouTube's SABR streams directly instead of hunting for a client that still gives DASH. */
        val sabrStreaming: Boolean = true,
        val autoplay: Boolean = true,
        val hideShorts: Boolean = true,
        val skipCategories: Set<String> = DEFAULT_SKIP,
        val normalizeLoudness: Boolean = true,
        val captionLanguage: String = "",
        val rememberChannelSpeed: Boolean = true,
        val checkUpdates: Boolean = true,
        val channelSpeeds: Map<String, Float> = emptyMap(),
    )

    val DEFAULT_SKIP = setOf(
        SponsorSegment.CATEGORY_SPONSOR,
        SponsorSegment.CATEGORY_SELF_PROMO,
        SponsorSegment.CATEGORY_INTERACTION,
    )

    /** SponsorBlock categories shown in Settings, with labels. */
    val CATEGORIES = listOf(
        SponsorSegment.CATEGORY_SPONSOR to "Sponsor",
        SponsorSegment.CATEGORY_SELF_PROMO to "Self-promotion",
        SponsorSegment.CATEGORY_INTERACTION to "Subscribe reminders",
        SponsorSegment.CATEGORY_INTRO to "Intro",
        SponsorSegment.CATEGORY_OUTRO to "Outro / credits",
        SponsorSegment.CATEGORY_PREVIEW_RECAP to "Preview / recap",
        SponsorSegment.CATEGORY_MUSIC_OFF_TOPIC to "Non-music in music videos",
        SponsorSegment.CATEGORY_FILLER to "Filler",
    )

    private lateinit var prefs: SharedPreferences
    private val _values = MutableStateFlow(Values())
    val values: StateFlow<Values> = _values.asStateFlow()
    val current get() = _values.value

    fun init(context: Context) {
        prefs = context.getSharedPreferences("parctube_settings", Context.MODE_PRIVATE)
        _values.value = Values(
            // "quality" replaced "maxQuality" (default 2160, adaptive) in 0.3.
            maxQuality = prefs.getInt("quality", 1080),
            videoCodec = prefs.getString("videoCodec", "auto")!!,
            adaptiveQuality = prefs.getBoolean("adaptiveQuality", false),
            preloadOnFocus = prefs.getBoolean("preloadOnFocus", true),
            sabrStreaming = prefs.getBoolean("sabrStreaming", true),
            autoplay = prefs.getBoolean("autoplay", true),
            hideShorts = prefs.getBoolean("hideShorts", true),
            skipCategories = prefs.getStringSet("skipCategories", DEFAULT_SKIP)!!.toSet(),
            normalizeLoudness = prefs.getBoolean("normalizeLoudness", true),
            captionLanguage = prefs.getString("captionLanguage", "")!!,
            rememberChannelSpeed = prefs.getBoolean("rememberChannelSpeed", true),
            checkUpdates = prefs.getBoolean("checkUpdates", true),
            channelSpeeds = runCatching {
                val json = JSONObject(prefs.getString("channelSpeeds", "{}")!!)
                json.keys().asSequence().associateWith { json.getDouble(it).toFloat() }
            }.getOrDefault(emptyMap()),
        )
    }

    fun update(transform: (Values) -> Values) {
        val v = transform(_values.value)
        _values.value = v
        prefs.edit()
            .putInt("quality", v.maxQuality)
            .putString("videoCodec", v.videoCodec)
            .putBoolean("adaptiveQuality", v.adaptiveQuality)
            .putBoolean("preloadOnFocus", v.preloadOnFocus)
            .putBoolean("sabrStreaming", v.sabrStreaming)
            .putBoolean("autoplay", v.autoplay)
            .putBoolean("hideShorts", v.hideShorts)
            .putStringSet("skipCategories", v.skipCategories)
            .putBoolean("normalizeLoudness", v.normalizeLoudness)
            .putString("captionLanguage", v.captionLanguage)
            .putBoolean("rememberChannelSpeed", v.rememberChannelSpeed)
            .putBoolean("checkUpdates", v.checkUpdates)
            .putString("channelSpeeds", JSONObject(v.channelSpeeds.mapValues { it.value.toDouble() }).toString())
            .apply()
    }

    fun speedFor(channelId: String?): Float =
        if (channelId != null && current.rememberChannelSpeed) current.channelSpeeds[channelId] ?: 1f else 1f

    fun rememberSpeed(channelId: String?, speed: Float) {
        if (channelId == null || !current.rememberChannelSpeed) return
        update { v ->
            v.copy(channelSpeeds = if (speed == 1f) v.channelSpeeds - channelId else v.channelSpeeds + (channelId to speed))
        }
    }
}
