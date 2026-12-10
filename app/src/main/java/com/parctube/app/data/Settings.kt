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
        val maxQuality: Int = 2160,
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
            maxQuality = prefs.getInt("maxQuality", 2160),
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
            .putInt("maxQuality", v.maxQuality)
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
