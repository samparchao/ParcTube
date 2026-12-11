package com.parctube.app.data

import android.content.Context
import android.content.SharedPreferences
import com.liskovsoft.mediaserviceinterfaces.data.SponsorSegment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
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
        /** Switch the TV's refresh rate to match the video (24/25/30/50/60 fps). */
        val autoFrameRate: Boolean = false,
        /** Volume boost in percent: 100 is off. */
        val volumeBoost: Int = 100,
        /** "fit", "zoom" (fill the screen, cropping) or "stretch". */
        val videoZoom: String = "fit",
        /** "off" (autoplay decides), "one" (repeat this video), "all" (loop the queue/list), "pause" (stop after each video). */
        val repeatMode: String = "off",
        val shuffle: Boolean = false,
        /** Caption text scale: 1.0 is normal. */
        val captionScale: Float = 1f,
        /** "white" or "yellow". */
        val captionColor: String = "white",
        /** "none", "shadow", "dim" or "black". */
        val captionBackground: String = "dim",
        /** Auto-translate captions to this language code ("" = off). */
        val captionTranslate: String = "",
        /** Remote button (see [Keys]) to action (see [KeyAction]). */
        val keyMap: Map<String, String> = DEFAULT_KEYS,
        /** Show like/dislike counts from Return YouTube Dislike in the player. */
        val showDislikes: Boolean = true,
        /** Your own groups of channels, shown as Home rows. */
        val channelGroups: List<ChannelGroup> = emptyList(),
        /** Let phones on the same account send videos to this TV ("Link with TV code"). */
        val remoteControl: Boolean = true,
    )

    data class ChannelGroup(val name: String, val channels: List<Channel>)

    /** Remote buttons that can be given an action in the player. */
    val KEYS = listOf(
        "menu" to "Menu (☰)", "ok_long" to "Hold OK", "red" to "Red", "green" to "Green", "yellow" to "Yellow", "blue" to "Blue",
        "channel_up" to "Channel up", "channel_down" to "Channel down", "info" to "Info",
    )

    /** What a remapped button can do. */
    val KEY_ACTIONS = listOf(
        "none" to "Nothing", "options" to "Player options", "format" to "Video format", "speed" to "Speed",
        "captions" to "Captions", "comments" to "Comments", "chat" to "Live chat", "like" to "Like", "subscribe" to "Subscribe",
        "playlist" to "Save to playlist", "up_next" to "Up next", "zoom" to "Video zoom", "next" to "Next video",
        "previous" to "Previous video", "skip_30" to "Forward 30 s", "back_30" to "Back 30 s", "repeat" to "Repeat mode",
    )

    val DEFAULT_KEYS = mapOf(
        "menu" to "options", "ok_long" to "up_next", "red" to "like", "green" to "playlist", "yellow" to "comments",
        "blue" to "captions", "channel_up" to "next", "channel_down" to "previous", "info" to "format",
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
            autoFrameRate = prefs.getBoolean("autoFrameRate", false),
            volumeBoost = prefs.getInt("volumeBoost", 100),
            videoZoom = prefs.getString("videoZoom", "fit")!!,
            repeatMode = prefs.getString("repeatMode", "off")!!,
            shuffle = prefs.getBoolean("shuffle", false),
            captionScale = prefs.getFloat("captionScale", 1f),
            captionColor = prefs.getString("captionColor", "white")!!,
            captionBackground = prefs.getString("captionBackground", "dim")!!,
            captionTranslate = prefs.getString("captionTranslate", "")!!,
            keyMap = runCatching {
                val json = JSONObject(prefs.getString("keyMap", "{}")!!)
                DEFAULT_KEYS + json.keys().asSequence().associateWith { json.getString(it) }
            }.getOrDefault(DEFAULT_KEYS),
            showDislikes = prefs.getBoolean("showDislikes", true),
            channelGroups = runCatching { parseGroups(prefs.getString("channelGroups", "[]")!!) }.getOrDefault(emptyList()),
            remoteControl = prefs.getBoolean("remoteControl", true),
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
            .putBoolean("autoFrameRate", v.autoFrameRate)
            .putInt("volumeBoost", v.volumeBoost)
            .putString("videoZoom", v.videoZoom)
            .putString("repeatMode", v.repeatMode)
            .putBoolean("shuffle", v.shuffle)
            .putFloat("captionScale", v.captionScale)
            .putString("captionColor", v.captionColor)
            .putString("captionBackground", v.captionBackground)
            .putString("captionTranslate", v.captionTranslate)
            .putString("keyMap", JSONObject(v.keyMap).toString())
            .putBoolean("showDislikes", v.showDislikes)
            .putString("channelGroups", groupsJson(v.channelGroups))
            .putBoolean("remoteControl", v.remoteControl)
            .apply()
    }

    private fun parseGroups(text: String): List<ChannelGroup> {
        val arr = JSONArray(text)
        return (0 until arr.length()).map { i ->
            val g = arr.getJSONObject(i)
            val chans = g.getJSONArray("channels")
            ChannelGroup(g.getString("name"), (0 until chans.length()).map { j ->
                val c = chans.getJSONObject(j)
                Channel(c.getString("id"), c.optString("name"), c.optString("avatar").ifBlank { null })
            })
        }
    }

    private fun groupsJson(groups: List<ChannelGroup>): String = JSONArray(groups.map { g ->
        JSONObject().put("name", g.name).put("channels", JSONArray(g.channels.map { c ->
            JSONObject().put("id", c.id).put("name", c.name).put("avatar", c.avatarUrl ?: "")
        }))
    }).toString()

    /** Adds a channel to a group (creating it), or removes it when already there. */
    fun toggleChannelInGroup(groupName: String, channel: Channel) = update { v ->
        val existing = v.channelGroups.firstOrNull { it.name == groupName }
        val groups = when {
            existing == null -> v.channelGroups + ChannelGroup(groupName, listOf(channel))
            existing.channels.any { it.id == channel.id } ->
                v.channelGroups.map { if (it.name == groupName) it.copy(channels = it.channels.filter { c -> c.id != channel.id }) else it }
            else -> v.channelGroups.map { if (it.name == groupName) it.copy(channels = it.channels + channel) else it }
        }
        v.copy(channelGroups = groups.filter { it.channels.isNotEmpty() })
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
